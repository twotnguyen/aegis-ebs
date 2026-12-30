#!/usr/bin/env python3
"""Regression tests for task 2: tracked ebsp module, safe initdb, unique fleet."""
import importlib.util
import shutil
import os
import socket
import sqlite3
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
REPO = SCRIPTS.parent
BRIDGE = SCRIPTS / "web-operator-bridge.py"
EBSP = SCRIPTS / "ebsp.py"
INITDB = SCRIPTS / "initdb.sh"
BASH = ("C:/Program Files/Git/bin/bash.exe"
        if Path("C:/Program Files/Git/bin/bash.exe").is_file()
        else (shutil.which("bash") or "bash"))


def load_bridge():
    spec = importlib.util.spec_from_file_location("bridge_task2", BRIDGE)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _free_port():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def _touch(path, text="stub", ts=None):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")
    if ts is not None:
        os.utime(path, (ts, ts))
    return path


def make_client_launcher_fixture(root):
    """Temp repo copy of the JavaFX launchers with build outputs newer than src/POMs."""
    repo = root / "repo"
    (repo / "scripts").mkdir(parents=True)
    for name in ("demo-operator-ui.sh", "demo-zone-client.sh"):
        shutil.copy2(SCRIPTS / name, repo / "scripts" / name)
    old = time.time() - 3600
    now = time.time()
    _touch(repo / "pom.xml", "<project/>", old)
    for m in ("protocol", "core", "network-lab", "client"):
        _touch(repo / f"aegis-{m}" / "pom.xml", "<project/>", old)
        _touch(repo / f"aegis-{m}" / "src" / "main" / "java" / "X.java", "class X {}", old)
        (repo / f"aegis-{m}" / "target" / "classes").mkdir(parents=True, exist_ok=True)
    for cls in ("OperatorApp.class", "ClientApp.class"):
        _touch(repo / "aegis-client" / "target" / "classes" / "aegis" / "client" / cls, "cafebabe", now)
    jars = [_touch(root / "m2" / n) for n in ("jackson-stub.jar", "javafx-base-stub.jar", "javafx-controls-stub.jar")]
    _touch(repo / "aegis-client" / "cp.txt", ":".join(str(j) for j in jars) + "\n", now)
    return repo


def make_demo_web_fixture(root, reset=False):
    """Temp repo copy of demo-web.sh with server classes + cp.txt newer than src/POMs."""
    repo = root / "repo"
    if not reset:
        (repo / "scripts").mkdir(parents=True)
        shutil.copy2(SCRIPTS / "demo-web.sh", repo / "scripts" / "demo-web.sh")
    old = time.time() - 3600
    now = time.time()
    _touch(repo / "pom.xml", "<project/>", old)
    for m in ("protocol", "core", "persistence", "network-lab", "server"):
        _touch(repo / f"aegis-{m}" / "pom.xml", "<project/>", old)
        _touch(repo / f"aegis-{m}" / "src" / "main" / "java" / "X.java", "class X {}", old)
        (repo / f"aegis-{m}" / "target" / "classes").mkdir(parents=True, exist_ok=True)
    for stamp in (repo / "aegis-server" / "target").glob(".demo-web-build.stamp"):
        stamp.unlink()
    _touch(repo / "aegis-server" / "target" / "classes" / "aegis" / "server" / "ServerMain.class", "cafebabe", now)
    jar = _touch(root / "m2" / "dep-stub.jar")
    _touch(repo / "aegis-server" / "cp.txt", str(jar) + "\n", now)
    for rel in ("aegis.db", "certs/aegis-server.p12", "certs/aegis-server.crt", "certs/aegis-truststore.p12"):
        _touch(repo / rel)
    return repo


class Task2Tests(unittest.TestCase):
    def test_ebsp_module_is_tracked_and_importable(self):
        self.assertTrue(EBSP.is_file(), "scripts/ebsp.py must be present in the checkout")
        spec = importlib.util.spec_from_file_location("ebsp_task2", EBSP)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        for name in ("REPO", "Device", "Operator", "ServerProc", "seed_and_provision"):
            self.assertTrue(hasattr(module, name), name)

    def test_connection_close_does_not_wait_for_a_blocked_reader(self):
        # regression: close() left the reader blocked in recv, so every close waited the 2 s join
        import socket, threading, time
        spec = importlib.util.spec_from_file_location("ebsp_close", EBSP)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        with socket.create_server(("127.0.0.1", 0)) as listener:
            conn = module._Connection(listener.getsockname()[1], "127.0.0.1", lambda env: None)
            conn.sock = socket.create_connection(listener.getsockname())
            conn.sock.settimeout(30)  # as connect() does: recv then waits in poll(), which close() misses
            peer, _ = listener.accept()
            # like the real server: read until the client's FIN, then close its side
            threading.Thread(target=lambda: (peer.recv(1), peer.close()), daemon=True).start()
            try:
                conn._reader = threading.Thread(target=conn._read_loop, daemon=True)
                conn._reader.start()
                time.sleep(0.1)  # reader is now blocked in recv
                started = time.monotonic()
                conn.close()
                self.assertLess(time.monotonic() - started, 1.0)
                self.assertFalse(conn._reader.is_alive())
            finally:
                peer.close()

    def test_connection_never_reads_and_writes_the_socket_at_the_same_time(self):
        # regression: recv in the reader overlapped sendall on one SSLSocket, so a HELLO was
        # now and then lost ("no reply to HELLO"); Python's SSL socket is not thread safe
        import json, socket, struct, threading, time
        spec = importlib.util.spec_from_file_location("ebsp_io", EBSP)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)

        class Probe:
            def __init__(self, sock):
                self.sock, self.busy, self.overlap = sock, 0, False
                self.guard = threading.Lock()

            def _use(self, call, arg):
                with self.guard:
                    self.busy += 1
                    self.overlap = self.overlap or self.busy > 1
                try:
                    return call(arg)
                finally:
                    with self.guard:
                        self.busy -= 1

            def recv(self, count):
                return self._use(self.sock.recv, count)

            def send(self, data):
                return self._use(self.sock.send, data)

            def sendall(self, data):
                return self._use(self.sock.sendall, data)

            def __getattr__(self, name):
                return getattr(self.sock, name)

        def answer(peer):
            request = module._recv_frame(peer)
            body = json.dumps({"type": "PONG", "correlationId": request["messageId"]}).encode()
            frame = struct.pack(">I", len(body)) + body
            peer.sendall(frame[:3])  # a reply split across packets must still be reassembled
            time.sleep(0.05)
            peer.sendall(frame[3:])

        with socket.create_server(("127.0.0.1", 0)) as listener:
            conn = module._Connection(listener.getsockname()[1], "127.0.0.1", lambda env: None)
            conn.sock = probe = Probe(socket.create_connection(listener.getsockname()))
            peer, _ = listener.accept()
            try:
                conn._reader = threading.Thread(target=conn._read_loop, daemon=True)
                conn._reader.start()
                time.sleep(0.1)  # the reader is now waiting for data
                threading.Thread(target=answer, args=(peer,), daemon=True).start()
                self.assertEqual("PONG", conn.request("PING", {}, timeout=5)["type"])
                self.assertFalse(probe.overlap, "recv and send overlapped on one socket")
            finally:
                conn.close()
                peer.close()

    def test_install_signal_handlers_registers_sigterm(self):
        import signal
        spec = importlib.util.spec_from_file_location("ebsp_sig", EBSP)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        before = signal.getsignal(signal.SIGTERM), signal.getsignal(signal.SIGINT)
        try:
            module.install_signal_handlers()  # chaos-run.sh / bench-load.sh call this first
            self.assertNotEqual(before[0], signal.getsignal(signal.SIGTERM))
        finally:
            signal.signal(signal.SIGTERM, before[0])
            signal.signal(signal.SIGINT, before[1])

    def test_fleet_codes_unique_for_49_and_480(self):
        bridge = load_bridge()
        for count in (49, 480):
            codes = bridge.fleet_codes(count)
            self.assertEqual(count, len(codes))
            self.assertEqual(count, len(set(codes)), f"duplicate codes at count={count}")

    def test_run_meta_records_machine(self):
        spec = importlib.util.spec_from_file_location("ebsp_meta", EBSP)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        meta = module.run_meta()
        self.assertTrue(meta["machine"])
        self.assertTrue(meta["runId"])

    def test_default_fleet_covers_f05_publish_zone(self):
        codes = load_bridge().fleet_codes(20)
        self.assertTrue(any(code.startswith("DEV-A-F05-") for code in codes),
                        "default fleet must cover the documented F05 publish demo")

    def test_parse_sim_summary_reads_fault_counters(self):
        spec = importlib.util.spec_from_file_location("ebsp_summary", EBSP)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        text = ("agents started/finished : 100 / 100\n"
                "connects ok/failed      : 100 / 0   reconnects: 3\n"
                "alerts received         : 200   (duplicate pushes: 4, cancels: 2)\n"
                "ACK_RECEIVED sent       : 196   dropped: 15   delayed: 7   extra copies: 5\n"
                "fault disconnects       : 9   SYNC requests: 6   heartbeats answered: 100\n"
                "connection errors       : 0   auth rejections (permanent): 0\n")
        summary = module.parse_sim_summary(text)
        self.assertEqual(15, summary["acksDropped"])
        self.assertEqual(7, summary["acksDelayed"])
        self.assertEqual(9, summary["disconnects"])
        self.assertEqual(4, summary["duplicatePushes"])


    def test_seed_and_provision_registers_fleet_before_serving(self):
        spec = importlib.util.spec_from_file_location("ebsp_provision", EBSP)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        with tempfile.TemporaryDirectory() as tmp:
            db = Path(tmp) / "provision.db"
            server = None
            try:
                server, fleet = module.seed_and_provision(
                    db, Path(tmp) / "server.log", n_sim=1, n_real=1,
                    tls_port=19443, ws_port=19444)
                self.assertEqual(["SIM-DEV-0001", "REAL-DEV-0001"], [x["code"] for x in fleet])
                con = sqlite3.connect(str(db))
                try:
                    codes = {row[0] for row in con.execute("SELECT device_code FROM devices")}
                    enabled = {row[0] for row in con.execute("SELECT device_code FROM devices WHERE enabled=1")}
                finally:
                    con.close()
                self.assertTrue(all(x["code"] in codes for x in fleet))
                self.assertEqual({x["code"] for x in fleet}, enabled, "only the fleet is a publish target")
            finally:
                if server is not None:
                    server.stop()
    def test_initdb_preserves_existing_database_without_force(self):
        with tempfile.TemporaryDirectory() as tmp:
            db = Path(tmp) / "aegis.db"
            con = sqlite3.connect(str(db))
            con.execute("CREATE TABLE sentinel (id INTEGER PRIMARY KEY)")
            con.execute("INSERT INTO sentinel VALUES (7)")
            con.commit()
            con.close()
            proc = subprocess.run(
                [BASH, str(INITDB), db.as_posix()], cwd=REPO,
                capture_output=True, text=True, timeout=60, env=os.environ.copy())
            self.assertEqual(2, proc.returncode, proc.stderr)
            self.assertIn("already exists", proc.stderr)
            con = sqlite3.connect(str(db))
            rows = con.execute("SELECT id FROM sentinel").fetchall()
            con.close()
            self.assertEqual([(7,)], rows, "existing DB must survive a refused initdb")

    def test_run_cmd_sets_utf8_and_discovers_git_bash(self):
        cmd_text = (REPO / "run.cmd").read_text(encoding="utf-8")
        self.assertIn("chcp 65001 >nul", cmd_text)
        for needle in (
            r"%ProgramFiles%\Git\bin\bash.exe",
            r"%ProgramFiles%\Git\usr\bin\bash.exe",
            r"%ProgramFiles(x86)%\Git\bin\bash.exe",
            r"%LOCALAPPDATA%\Programs\Git\bin\bash.exe",
            "where bash",
        ):
            self.assertIn(needle, cmd_text)

    def test_launchers_strip_crlf_and_preserve_spaced_paths_with_no_build(self):
        for rel in ("run", "scripts/demo-operator-ui.sh", "scripts/demo-zone-client.sh", "scripts/demo-web.sh"):
            text = (REPO / rel).read_text(encoding="utf-8")
            self.assertIn("tr -d '\\r\\n'", text, f"{rel} must strip CR+LF when reading cp.txt")
            self.assertNotIn("tr -d '\\n'", text, f"{rel} should not use bare tr -d '\\n'")

        if os.name == "nt":
            return  # POSIX stub test runs on macOS/Linux

        # Self-contained: run copies of the launchers inside a temp fixture repo whose
        # classes/cp.txt are deliberately NEWER than src/main + POMs. Never depends on the
        # real checkout's mtimes (fresh `git checkout`/merge before `mvn verify` made the
        # auto-skip assertion flaky) and never touches tracked files.
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            repo = make_client_launcher_fixture(t)
            bin_dir = t / "bin"
            bin_dir.mkdir()
            java_stub = bin_dir / "java"
            java_stub.write_text("#!/usr/bin/env bash\nfor a in \"$@\"; do printf 'ARG:%s\\n' \"$a\"; done\n", encoding="utf-8")
            java_stub.chmod(0o755)
            mvn_stub = bin_dir / "mvn"
            mvn_stub.write_text("#!/usr/bin/env bash\necho 'mvn must not run' >&2; exit 99\n", encoding="utf-8")
            mvn_stub.chmod(0o755)

            spaced = t / "My Space Dir"
            spaced.mkdir()
            ts = spaced / "aegis truststore.p12"
            ts.write_bytes(b"stub")
            inbox = spaced / "my inbox.db"

            env = os.environ.copy()
            env["PATH"] = f"{bin_dir}:{env['PATH']}"
            env.pop("AEGIS_NO_BUILD", None)
            fx_scripts = repo / "scripts"

            p1 = subprocess.run(
                [BASH, str(fx_scripts / "demo-operator-ui.sh"), "--no-build", "auto", "9443", str(ts), "aegis-demo", "admin"],
                cwd=repo, capture_output=True, text=True, timeout=30, env=env,
            )
            self.assertEqual(0, p1.returncode, p1.stderr)
            args1 = [l[4:] for l in p1.stdout.splitlines() if l.startswith("ARG:")]
            self.assertEqual(str(ts), args1[args1.index("--truststore") + 1])
            self.assertIn("aegis.client.OperatorApp", args1)

            p2 = subprocess.run(
                [BASH, str(fx_scripts / "demo-zone-client.sh"), "--no-build", "DEV-A-F05-B-01", "auto", "9443", str(ts), "aegis-demo", str(inbox)],
                cwd=repo, capture_output=True, text=True, timeout=30, env=env,
            )
            self.assertEqual(0, p2.returncode, p2.stderr)
            args2 = [l[4:] for l in p2.stdout.splitlines() if l.startswith("ARG:")]
            self.assertEqual(str(ts), args2[args2.index("--truststore") + 1])
            self.assertEqual(str(inbox), args2[args2.index("--inbox") + 1])
            self.assertIn("aegis.client.ClientApp", args2)

            # Auto-skip without --no-build when classes + cp.txt are already up-to-date
            p3 = subprocess.run(
                [BASH, str(fx_scripts / "demo-operator-ui.sh"), "auto", "9443", str(ts), "aegis-demo", "admin"],
                cwd=repo, capture_output=True, text=True, timeout=30, env=env,
            )
            self.assertEqual(0, p3.returncode, p3.stderr)
            self.assertIn("skipping mvn install", p3.stdout)

            # Same for the zone client launcher
            p4 = subprocess.run(
                [BASH, str(fx_scripts / "demo-zone-client.sh"), "DEV-A-F05-B-01", "auto", "9443", str(ts), "aegis-demo", str(inbox)],
                cwd=repo, capture_output=True, text=True, timeout=30, env=env,
            )
            self.assertEqual(0, p4.returncode, p4.stderr)
            self.assertIn("aegis.client.ClientApp", p4.stdout)

    def _run_demo_web_fixture(self, repo, t, *extra_args, extra_env=None):
        bin_dir = t / "bin"
        bin_dir.mkdir(exist_ok=True)
        log = t / "calls.log"
        fake_jar = t / "m2" / "dep-stub.jar"
        mvn_stub = bin_dir / "mvn"
        mvn_stub.write_text(
            "#!/usr/bin/env bash\n"
            "printf 'MVN:%s\\n' \"$*\" >> \"$CALLS_LOG\"\n"
            "case \"$*\" in *build-classpath*) printf '%s\\n' \"$FAKE_JAR\" > \"$PWD/aegis-server/cp.txt\" ;; esac\n"
            "exit 0\n", encoding="utf-8")
        mvn_stub.chmod(0o755)
        java_stub = bin_dir / "java"
        # Fake server JVM: stays alive briefly, never opens a port, then exits so the
        # launcher aborts right after the build/classpath phase (dashboard never starts).
        java_stub.write_text(
            "#!/usr/bin/env bash\nprintf 'JAVA\\n' >> \"$CALLS_LOG\"\nsleep 2\nexit 3\n", encoding="utf-8")
        java_stub.chmod(0o755)
        if log.exists():
            log.unlink()
        env = os.environ.copy()
        env["PATH"] = f"{bin_dir}:{env['PATH']}"
        env["CALLS_LOG"] = str(log)
        env["FAKE_JAR"] = str(fake_jar)
        env["AEGIS_TLS_PORT"] = str(_free_port())
        env["WEB_BRIDGE_PORT"] = str(_free_port())
        env.pop("AEGIS_FORCE_BUILD", None)
        env.update(extra_env or {})
        proc = subprocess.run(
            [BASH, str(repo / "scripts" / "demo-web.sh"), *extra_args],
            cwd=repo, capture_output=True, text=True, timeout=60, env=env,
        )
        calls = log.read_text(encoding="utf-8").splitlines() if log.exists() else []
        return proc, [c for c in calls if c.startswith("MVN:")], calls

    def test_demo_web_skips_maven_rebuild_when_classes_and_cp_are_fresh(self):
        if os.name == "nt":
            return  # POSIX stub test runs on macOS/Linux
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            repo = make_demo_web_fixture(t)

            proc, mvn, calls = self._run_demo_web_fixture(repo, t)
            self.assertEqual([], mvn, proc.stdout + proc.stderr)
            self.assertIn("JAVA", calls, "launcher must still start the server JVM")
            self.assertIn("skipping mvn install", proc.stdout)

            # --build forces a full reactor install + classpath regeneration
            proc, mvn, _ = self._run_demo_web_fixture(repo, t, "--build")
            self.assertTrue(any("-DskipTests install" in c for c in mvn), mvn)
            self.assertTrue(any("dependency:build-classpath" in c for c in mvn), mvn)

            # AEGIS_FORCE_BUILD=1 env forces as well
            make_demo_web_fixture(t, reset=True)
            proc, mvn, _ = self._run_demo_web_fixture(repo, t, extra_env={"AEGIS_FORCE_BUILD": "1"})
            self.assertTrue(any("-DskipTests install" in c for c in mvn), mvn)

            # Missing aegis-server/cp.txt -> install + build-classpath
            make_demo_web_fixture(t, reset=True)
            (repo / "aegis-server" / "cp.txt").unlink()
            proc, mvn, _ = self._run_demo_web_fixture(repo, t)
            self.assertTrue(any("-DskipTests install" in c for c in mvn), mvn)
            self.assertTrue(any("dependency:build-classpath" in c for c in mvn), mvn)

            # Source edited after the last build -> rebuild (stale classes never demoed)
            make_demo_web_fixture(t, reset=True)
            now = time.time()
            for rel in ("aegis-server/target/classes/aegis/server/ServerMain.class", "aegis-server/cp.txt"):
                os.utime(repo / rel, (now - 60, now - 60))
            src = repo / "aegis-server" / "src" / "main" / "java" / "X.java"
            os.utime(src, (now - 30, now - 30))
            proc, mvn, _ = self._run_demo_web_fixture(repo, t)
            self.assertTrue(any("-DskipTests install" in c for c in mvn), mvn)

            # ...and the post-build stamp makes the very next restart skip Maven again
            proc, mvn, _ = self._run_demo_web_fixture(repo, t)
            self.assertEqual([], mvn, proc.stdout + proc.stderr)

    def test_demo_reset_enables_only_requested_devices(self):
        spec = importlib.util.spec_from_file_location("ebsp_reset_chk", EBSP)
        ebsp_mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(ebsp_mod)
        if ebsp_mod._port_open(9443):
            self.skipTest("port 9443 already in use by live server")
        with tempfile.TemporaryDirectory() as tmp:
            db = Path(tmp) / "demo-reset.db"
            env = os.environ.copy()
            env["AEGIS_DB"] = str(db)
            proc = subprocess.run(
                [sys.executable, str(SCRIPTS / "demo_core.py"), "reset", "DEV-A-F05-A-02", "DEV-A-F05-B-01"],
                cwd=REPO, capture_output=True, text=True, timeout=60, env=env,
            )
            self.assertEqual(0, proc.returncode, proc.stderr)
            con = sqlite3.connect(str(db))
            try:
                enabled = [r[0] for r in con.execute("SELECT device_code FROM devices WHERE enabled=1 ORDER BY device_code")]
            finally:
                con.close()
            self.assertEqual(["DEV-A-F05-A-02", "DEV-A-F05-B-01"], enabled)

    def test_ebsp_ws_collect_rejects_oversized_frame(self):
        import struct, threading
        spec = importlib.util.spec_from_file_location("ebsp_ws_cap", EBSP)
        ebsp_mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(ebsp_mod)

        def serve_oversized(listener):
            conn, _ = listener.accept()
            try:
                conn.recv(4096)
                conn.sendall(b"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n")
                # Unmasked text frame with 64-bit length = 2 MiB (> MAX_WS_FRAME 1 MiB)
                conn.sendall(bytes([0x81, 127]) + struct.pack(">Q", 2 * 1024 * 1024))
            finally:
                conn.close()

        with socket.create_server(("127.0.0.1", 0)) as listener:
            port = listener.getsockname()[1]
            t = threading.Thread(target=serve_oversized, args=(listener,), daemon=True)
            t.start()
            with self.assertRaises(ValueError):
                ebsp_mod.ws_collect(port=port, seconds=2.0)
            t.join(timeout=2)

    def test_ebsp_tls_server_hostname_uses_host_and_env_override(self):
        spec = importlib.util.spec_from_file_location("ebsp_sni", EBSP)
        ebsp_mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(ebsp_mod)
        seen_names = []

        class FakeCtx:
            def wrap_socket(self, sock, server_hostname=None):
                seen_names.append(server_hostname)
                raise OSError("stop after wrap check")

        orig_ctx = ebsp_mod._tls_context
        orig_conn = ebsp_mod.socket.create_connection
        orig_env = os.environ.get("AEGIS_TLS_SERVER_NAME")
        try:
            ebsp_mod._tls_context = lambda: FakeCtx()
            ebsp_mod.socket.create_connection = lambda addr, timeout=10: socket.socket()
            os.environ.pop("AEGIS_TLS_SERVER_NAME", None)
            with self.assertRaises(OSError):
                ebsp_mod._Connection(9443, "192.168.1.50", lambda e: None).connect()
            os.environ["AEGIS_TLS_SERVER_NAME"] = "AEGIS-BLD-A"
            with self.assertRaises(OSError):
                ebsp_mod._Connection(9443, "192.168.1.50", lambda e: None).connect()
            self.assertEqual(["192.168.1.50", "AEGIS-BLD-A"], seen_names)
        finally:
            ebsp_mod._tls_context = orig_ctx
            ebsp_mod.socket.create_connection = orig_conn
            if orig_env is None:
                os.environ.pop("AEGIS_TLS_SERVER_NAME", None)
            else:
                os.environ["AEGIS_TLS_SERVER_NAME"] = orig_env

    def test_gen_server_cert_permissions_san_validation_and_eku(self):
        if os.name == "nt":
            return
        import stat
        with tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp) / "certs"
            # Invalid SAN injection must fail closed with exit 2
            bad = subprocess.run(
                [BASH, str(SCRIPTS / "gen-server-cert.sh"), str(out_dir), "test-pass",
                 "--extra-san", "dns:ok.local,ip:1.2.3.4"],
                cwd=REPO, capture_output=True, text=True, timeout=30,
            )
            self.assertEqual(2, bad.returncode, bad.stderr)
            # Valid generation produces 0600 private keystores, 0644 public certs/truststore, serverAuth-only EKU
            ok = subprocess.run(
                [BASH, str(SCRIPTS / "gen-server-cert.sh"), str(out_dir), "test-pass",
                 "--extra-san", "dns:aegis.local"],
                cwd=REPO, capture_output=True, text=True, timeout=60,
            )
            self.assertEqual(0, ok.returncode, ok.stdout + ok.stderr)
            for priv in ("aegis-ca.p12", "aegis-server.p12"):
                self.assertEqual(0o600, stat.S_IMODE((out_dir / priv).stat().st_mode), priv)
            for pub in ("aegis-ca.crt", "aegis-server.crt", "aegis-truststore.p12"):
                self.assertEqual(0o644, stat.S_IMODE((out_dir / pub).stat().st_mode), pub)
            if shutil.which("openssl"):
                x509 = subprocess.check_output(
                    ["openssl", "x509", "-in", str(out_dir / "aegis-server.crt"),
                     "-noout", "-ext", "extendedKeyUsage,subjectAltName"],
                    text=True,
                )
                self.assertIn("TLS Web Server Authentication", x509)
                self.assertNotIn("TLS Web Client Authentication", x509)
                self.assertIn("DNS:aegis.local", x509)

    def test_publish_lan_update_ed25519_signing_and_tls_flag(self):
        if os.name == "nt" or not shutil.which("openssl"):
            return
        import base64, hashlib, json
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            out_dir = t / "updates"
            out_dir.mkdir()
            zip_bytes = b"PK\x03\x04dummy-release-zip"
            (out_dir / "AEGIS-EBS-Windows-x64.zip").write_bytes(zip_bytes)
            expected_sha = hashlib.sha256(zip_bytes).hexdigest()
            priv_key = t / "ed25519.pem"
            subprocess.run(["openssl", "genpkey", "-algorithm", "ED25519", "-out", str(priv_key)],
                           check=True, capture_output=True)
            proc = subprocess.run(
                [BASH, str(SCRIPTS / "publish-lan-update.sh"),
                 "--version", "2.4.0", "--build", "5", "--out-dir", str(out_dir),
                 "--skip-macos-zip", "--sign-key", str(priv_key), "--tls"],
                cwd=REPO, capture_output=True, text=True, timeout=30,
            )
            self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
            manifest = json.loads((out_dir / "latest.json").read_text(encoding="utf-8"))
            self.assertEqual("https", manifest["transportScheme"])
            self.assertEqual("Ed25519", manifest["signatureAlg"])
            self.assertIsInstance(manifest["signature"], str)
            sig_bytes = base64.b64decode(manifest["signature"])
            self.assertEqual(64, len(sig_bytes))

            # Verify exact AppUpdateService.buildManifestSigningPayload canonical bytes
            # (accounts for any locally built APK copied into out_dir as well as our test ZIP).
            self.assertEqual(expected_sha, manifest["platforms"]["windows"]["sha256"])
            parts = ["AEGIS_UPDATE_MANIFEST_V1", "2.4.0", "5"]
            for k in sorted(manifest["platforms"].keys()):
                entry = manifest["platforms"][k]
                if isinstance(entry, dict):
                    parts.append(f"{k}:{(entry.get('file') or '').strip()}:{(entry.get('sha256') or '').strip().lower()}")
            canonical = "|".join(parts)
            canon_file = t / "expected.canon"
            sig_file = t / "expected.sig"
            canon_file.write_bytes(canonical.encode("utf-8"))
            sig_file.write_bytes(sig_bytes)
            pub_key = out_dir / "release-signing.pub.pem"
            v_manifest = subprocess.run(
                ["openssl", "pkeyutl", "-verify", "-pubin", "-inkey", str(pub_key),
                 "-rawin", "-in", str(canon_file), "-sigfile", str(sig_file)],
                capture_output=True, text=True,
            )
            self.assertEqual(0, v_manifest.returncode, v_manifest.stderr)
            v_cksum = subprocess.run(
                ["openssl", "pkeyutl", "-verify", "-pubin", "-inkey", str(pub_key),
                 "-rawin", "-in", str(out_dir / "checksums-sha256.txt"),
                 "-sigfile", str(out_dir / "checksums-sha256.txt.sig")],
                capture_output=True, text=True,
            )
            self.assertEqual(0, v_cksum.returncode, v_cksum.stderr)


if __name__ == "__main__":
    unittest.main(verbosity=2)
