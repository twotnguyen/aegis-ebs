#!/usr/bin/env python3
"""Regression tests for task 2: tracked ebsp module, safe initdb, unique fleet."""
import importlib.util
import shutil
import os
import sqlite3
import subprocess
import tempfile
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


if __name__ == "__main__":
    unittest.main(verbosity=2)
