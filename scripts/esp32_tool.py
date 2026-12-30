#!/usr/bin/env python3
"""Cross-platform ESP32-S3 USB Serial & secrets.h helper for AEGIS-EBS Desktop App.

Subcommands:
  ports                           List detected USB serial ports (JSON)
  reset --port PORT [--wait 2.5]  Hardware-reset ESP32-S3 via RTS/EN pulse (normal boot)
  cmd --port PORT --send CMD      Send one Serial CLI command (115200, no auto-reset) & capture output
  monitor --port PORT             Interactive 115200 Serial Monitor (stdin -> ESP32, ESP32 -> stdout)
  secrets-read --repo DIR         Parse firmware/zone-beacon/include/secrets.h (JSON)
  secrets-write --repo DIR --json-stdin   Write secrets.h atomically (0600 on POSIX) from stdin JSON
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import re
import secrets
import select
import shutil
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path
from typing import Any

# Auto-reexec into PlatformIO's bundled Python (which always includes pyserial)
# when system python3 lacks pyserial.
def _find_pio_python() -> str | None:
    candidates: list[str] = []
    pio = shutil.which("pio") or shutil.which("platformio")
    if not pio and sys.platform == "darwin":
        for p in ("/opt/homebrew/bin/pio", "/usr/local/bin/pio"):
            if os.path.isfile(p):
                pio = p
                break
    if pio and os.path.isfile(pio):
        try:
            with open(pio, "rb") as f:
                first = f.readline(256).decode("utf-8", errors="ignore").strip()
            if first.startswith("#!"):
                interp = first[2:].strip().split()[0]
                if interp and os.path.isfile(interp):
                    candidates.append(interp)
        except OSError:
            pass
        sibling_py = Path(pio).parent / ("python.exe" if os.name == "nt" else "python")
        if sibling_py.is_file():
            candidates.append(str(sibling_py))
    home = Path.home()
    candidates.extend([
        str(home / ".platformio" / "penv" / "bin" / "python"),
        str(home / ".platformio" / "penv" / "Scripts" / "python.exe"),
    ])
    for cand in candidates:
        if cand and os.path.isfile(cand) and os.path.realpath(cand) != os.path.realpath(sys.executable):
            return cand
    return None


def _ensure_pyserial_or_reexec() -> bool:
    try:
        import serial  # noqa: F401
        return True
    except ImportError:
        pass
    if os.environ.get("AEGIS_ESP32_TOOL_REEXEC") != "1":
        pio_py = _find_pio_python()
        if pio_py:
            env = dict(os.environ)
            env["AEGIS_ESP32_TOOL_REEXEC"] = "1"
            os.execve(pio_py, [pio_py, os.path.abspath(__file__), *sys.argv[1:]], env)
    return False


HAS_PYSERIAL = False


def _is_ignored_macos_port(path: str) -> bool:
    low = os.path.basename(path).lower()
    if low.startswith("cu.bluetooth") or "debug-console" in low or "wlan-debug" in low:
        return True
    # Only keep USB-serial style devices when scanning /dev/cu.* without pyserial VID/PID metadata
    return not any(
        tok in low
        for tok in ("usbmodem", "usbserial", "wchusbserial", "slab_usbtouart", "ftdi", "ch34")
    )


def _is_likely_esp32(port: str, desc: str = "", hwid: str = "") -> bool:
    blob = f"{port} {desc} {hwid}".lower()
    return any(
        tok in blob
        for tok in (
            "usbmodem",
            "wchusbserial",
            "ch343",
            "ch340",
            "ch9102",
            "cp210",
            "slab_usbtouart",
            "espressif",
            "esp32",
            "usb single serial",
            "1a86:",
            "303a:",
            "10c4:",
        )
    )


def list_serial_ports() -> list[dict[str, Any]]:
    found: list[dict[str, Any]] = []
    seen: set[str] = set()

    if HAS_PYSERIAL:
        from serial.tools import list_ports  # type: ignore

        for p in list_ports.comports():
            dev = p.device
            if sys.platform == "darwin" and _is_ignored_macos_port(dev) and not _is_likely_esp32(
                dev, p.description or "", p.hwid or ""
            ):
                continue
            if dev in seen:
                continue
            seen.add(dev)
            desc = (p.description or "").strip()
            hwid = (p.hwid or "").strip()
            likely = _is_likely_esp32(dev, desc, hwid)
            label = f"{dev} ({desc})" if desc and desc.lower() != "n/a" else dev
            found.append({
                "port": dev,
                "label": label,
                "description": desc,
                "hwid": hwid,
                "likelyEsp32": likely,
            })
    else:
        if sys.platform == "darwin":
            for dev in sorted(glob.glob("/dev/cu.*")):
                if _is_ignored_macos_port(dev):
                    continue
                found.append({
                    "port": dev,
                    "label": os.path.basename(dev),
                    "description": "macOS USB Serial",
                    "hwid": "",
                    "likelyEsp32": _is_likely_esp32(dev),
                })
        elif sys.platform.startswith("linux"):
            for pat in ("/dev/ttyACM*", "/dev/ttyUSB*"):
                for dev in sorted(glob.glob(pat)):
                    found.append({
                        "port": dev,
                        "label": os.path.basename(dev),
                        "description": "Linux USB Serial",
                        "hwid": "",
                        "likelyEsp32": True,
                    })
        elif os.name == "nt":
            try:
                out = subprocess.check_output(
                    [
                        "powershell",
                        "-NoProfile",
                        "-Command",
                        "Get-CimInstance Win32_SerialPort | Select-Object DeviceID,Name | ConvertTo-Json -Compress",
                    ],
                    text=True,
                    timeout=5,
                ).strip()
                if out:
                    parsed = json.loads(out)
                    if isinstance(parsed, dict):
                        parsed = [parsed]
                    for item in parsed:
                        dev = str(item.get("DeviceID") or "").strip()
                        name = str(item.get("Name") or dev).strip()
                        if dev:
                            found.append({
                                "port": dev,
                                "label": name,
                                "description": name,
                                "hwid": "",
                                "likelyEsp32": _is_likely_esp32(dev, name),
                            })
            except Exception:
                pass

    found.sort(key=lambda x: (not x["likelyEsp32"], x["port"]))
    return found


def _open_pyserial(port: str, baud: int = 115200):
    import serial  # type: ignore

    # Open with kernel default DTR/RTS asserted, then deassert RTS *before* DTR.
    # Deasserting DTR before RTS transiently enters (DTR=0, RTS=1) which pulls EN=LOW
    # on ESP32-S3 CH343/CP210x auto-reset circuits and causes an unwanted reboot.
    ser = serial.Serial(port, baud, timeout=0.08, write_timeout=1.0)
    ser.rts = False
    ser.dtr = False
    if os.name != "nt":
        try:
            import termios

            fd = ser.fileno()
            attrs = termios.tcgetattr(fd)
            attrs[2] &= ~termios.HUPCL
            termios.tcsetattr(fd, termios.TCSANOW, attrs)
        except Exception:
            pass
    return ser


def _posix_open_serial(port: str, baud: int = 115200) -> int:
    import termios

    fd = os.open(port, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK)
    attrs = termios.tcgetattr(fd)
    attrs[0] = 0
    attrs[1] = 0
    attrs[2] = termios.CS8 | termios.CREAD | termios.CLOCAL
    attrs[3] = 0
    attrs[4] = termios.B115200
    attrs[5] = termios.B115200
    termios.tcsetattr(fd, termios.TCSANOW, attrs)
    return fd


def _posix_set_modem(fd: int, dtr: bool, rts: bool) -> None:
    import array
    import fcntl
    import termios

    buf = array.array("i", [0])
    fcntl.ioctl(fd, termios.TIOCMGET, buf, True)
    bits = buf[0]
    bits = (bits | termios.TIOCM_DTR) if dtr else (bits & ~termios.TIOCM_DTR)
    bits = (bits | termios.TIOCM_RTS) if rts else (bits & ~termios.TIOCM_RTS)
    buf[0] = bits
    fcntl.ioctl(fd, termios.TIOCMSET, buf, True)


def _read_lines_pyserial(ser, max_wait: float, idle_stop: float, stop_marker: str | None = None) -> list[str]:
    lines: list[str] = []
    buf = b""
    start = time.monotonic()
    last_rx = start
    got_any = False
    while True:
        now = time.monotonic()
        if now - start >= max_wait:
            break
        if got_any and idle_stop > 0 and (now - last_rx) >= idle_stop:
            break
        chunk = ser.read(512)
        if chunk:
            buf += chunk
            last_rx = time.monotonic()
            got_any = True
            while b"\n" in buf:
                raw_line, buf = buf.split(b"\n", 1)
                text = raw_line.decode("utf-8", errors="replace").rstrip("\r")
                lines.append(text)
                if stop_marker and stop_marker in text:
                    return lines
    if buf.strip():
        lines.append(buf.decode("utf-8", errors="replace").rstrip("\r"))
    return lines


def _read_lines_posix(fd: int, max_wait: float, idle_stop: float) -> list[str]:
    lines: list[str] = []
    buf = b""
    start = time.monotonic()
    last_rx = start
    got_any = False
    while True:
        now = time.monotonic()
        rem = max_wait - (now - start)
        if rem <= 0:
            break
        if got_any and idle_stop > 0 and (now - last_rx) >= idle_stop:
            break
        rlist, _, _ = select.select([fd], [], [], min(0.08, rem))
        if rlist:
            try:
                chunk = os.read(fd, 512)
            except BlockingIOError:
                chunk = b""
            if chunk:
                buf += chunk
                last_rx = time.monotonic()
                got_any = True
                while b"\n" in buf:
                    raw_line, buf = buf.split(b"\n", 1)
                    lines.append(raw_line.decode("utf-8", errors="replace").rstrip("\r"))
    if buf.strip():
        lines.append(buf.decode("utf-8", errors="replace").rstrip("\r"))
    return lines


def cmd_ports() -> int:
    print(json.dumps({"ok": True, "ports": list_serial_ports()}, ensure_ascii=False))
    return 0


def cmd_reset(port: str, wait_sec: float, soft_only: bool) -> int:
    if not port:
        print(json.dumps({"ok": False, "error": "port is required"}))
        return 2
    try:
        if HAS_PYSERIAL:
            ser = _open_pyserial(port)
            try:
                if soft_only:
                    ser.reset_input_buffer()
                    ser.write(b"reboot\r\n")
                    ser.flush()
                    method = "serial_reboot"
                else:
                    # Standard ESP32-S3 CH343 auto-reset circuit:
                    # DTR=False, RTS=True pulls EN=LOW while IO0=HIGH; releasing RTS boots normal firmware.
                    ser.dtr = False
                    ser.rts = True
                    time.sleep(0.12)
                    ser.rts = False
                    method = "hardware_rts"
                boot_lines = _read_lines_pyserial(ser, max_wait=max(0.5, wait_sec), idle_stop=1.2)
            finally:
                ser.close()
        else:
            fd = _posix_open_serial(port)
            try:
                if soft_only:
                    os.write(fd, b"reboot\r\n")
                    method = "serial_reboot"
                else:
                    _posix_set_modem(fd, dtr=False, rts=True)
                    time.sleep(0.12)
                    _posix_set_modem(fd, dtr=False, rts=False)
                    method = "hardware_rts"
                boot_lines = _read_lines_posix(fd, max_wait=max(0.5, wait_sec), idle_stop=1.2)
            finally:
                os.close(fd)

        print(json.dumps({
            "ok": True,
            "port": port,
            "method": method,
            "bootLines": boot_lines,
        }, ensure_ascii=False))
        return 0
    except Exception as e:
        print(json.dumps({"ok": False, "port": port, "error": str(e)}, ensure_ascii=False))
        return 1


def cmd_send(port: str, command: str, wait_sec: float, idle_sec: float) -> int:
    if not port or not command.strip():
        print(json.dumps({"ok": False, "error": "port and command are required"}))
        return 2
    cmd_clean = command.strip()
    if "\r" in cmd_clean or "\n" in cmd_clean:
        print(json.dumps({"ok": False, "error": "command must be a single line (CR/LF rejected)"}))
        return 2
    lower = cmd_clean.lower()
    effective_wait = wait_sec
    effective_idle = idle_sec
    if lower in ("test all", "all"):
        effective_wait = max(wait_sec, 6.5)
        effective_idle = max(idle_sec, 2.0)
    elif lower.startswith("test "):
        effective_wait = max(wait_sec, 3.0)
        effective_idle = max(idle_sec, 1.0)

    try:
        if HAS_PYSERIAL:
            ser = _open_pyserial(port)
            try:
                # Drain any stale buffered bytes briefly before sending
                time.sleep(0.05)
                ser.reset_input_buffer()
                ser.write((cmd_clean + "\r\n").encode("utf-8"))
                ser.flush()
                lines = _read_lines_pyserial(ser, max_wait=effective_wait, idle_stop=effective_idle)
            finally:
                ser.close()
        else:
            fd = _posix_open_serial(port)
            try:
                time.sleep(0.05)
                os.write(fd, (cmd_clean + "\r\n").encode("utf-8"))
                lines = _read_lines_posix(fd, max_wait=effective_wait, idle_stop=effective_idle)
            finally:
                os.close(fd)

        print(json.dumps({
            "ok": True,
            "port": port,
            "command": cmd_clean,
            "lines": lines,
            "output": "\n".join(lines),
        }, ensure_ascii=False))
        return 0
    except Exception as e:
        print(json.dumps({"ok": False, "port": port, "command": cmd_clean, "error": str(e)}, ensure_ascii=False))
        return 1


def cmd_monitor(port: str) -> int:
    if not port:
        sys.stderr.write("error: --port is required\n")
        return 2

    stop_evt = threading.Event()

    def _on_sig(_signum, _frame):
        stop_evt.set()

    signal.signal(signal.SIGINT, _on_sig)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, _on_sig)

    try:
        if HAS_PYSERIAL:
            ser = _open_pyserial(port)
            print(f"[monitor] Connected to {port} @ 115200 baud (pyserial)", flush=True)

            def _stdin_pump():
                for line in sys.stdin:
                    if stop_evt.is_set():
                        break
                    text = line.rstrip("\r\n")
                    try:
                        ser.write((text + "\r\n").encode("utf-8"))
                        ser.flush()
                    except Exception:
                        break
                stop_evt.set()

            t = threading.Thread(target=_stdin_pump, daemon=True)
            t.start()
            buf = b""
            try:
                while not stop_evt.is_set():
                    chunk = ser.read(256)
                    if chunk:
                        buf += chunk
                        while b"\n" in buf:
                            raw_line, buf = buf.split(b"\n", 1)
                            print(raw_line.decode("utf-8", errors="replace").rstrip("\r"), flush=True)
            finally:
                ser.close()
        else:
            fd = _posix_open_serial(port)
            print(f"[monitor] Connected to {port} @ 115200 baud (posix)", flush=True)

            def _stdin_pump():
                for line in sys.stdin:
                    if stop_evt.is_set():
                        break
                    text = line.rstrip("\r\n")
                    try:
                        os.write(fd, (text + "\r\n").encode("utf-8"))
                    except Exception:
                        break
                stop_evt.set()

            t = threading.Thread(target=_stdin_pump, daemon=True)
            t.start()
            buf = b""
            try:
                while not stop_evt.is_set():
                    rlist, _, _ = select.select([fd], [], [], 0.1)
                    if rlist:
                        try:
                            chunk = os.read(fd, 256)
                        except BlockingIOError:
                            chunk = b""
                        if chunk:
                            buf += chunk
                            while b"\n" in buf:
                                raw_line, buf = buf.split(b"\n", 1)
                                print(raw_line.decode("utf-8", errors="replace").rstrip("\r"), flush=True)
            finally:
                os.close(fd)
        return 0
    except Exception as e:
        sys.stderr.write(f"[monitor] error: {e}\n")
        return 1


_DEFINE_STR_RE = re.compile(r'^\s*#define\s+([A-Z0-9_]+)\s+"((?:\\.|[^"\\])*)"')
_DEFINE_INT_RE = re.compile(r'^\s*#define\s+([A-Z0-9_]+)\s+([0-9]+)')


def _unescape_c_str(val: str) -> str:
    return val.replace('\\"', '"').replace("\\\\", "\\")


def _escape_c_str(val: str) -> str:
    return val.replace("\\", "\\\\").replace('"', '\\"').replace("\r", "").replace("\n", "")


def parse_secrets_header(text: str) -> dict[str, Any]:
    res: dict[str, Any] = {
        "wifiSsid": "",
        "wifiPass": "",
        "deviceCode": "DEV-A-F05-A-02",
        "deviceSecret": "device-demo-secret",
        "fallbackHost": "",
        "fallbackPort": 9443,
    }
    for line in text.splitlines():
        m_str = _DEFINE_STR_RE.match(line)
        if m_str:
            key, val = m_str.group(1), _unescape_c_str(m_str.group(2))
            if key == "WIFI_SSID":
                res["wifiSsid"] = val
            elif key == "WIFI_PASS":
                res["wifiPass"] = val
            elif key == "AEGIS_DEVICE_CODE":
                res["deviceCode"] = val
            elif key == "AEGIS_DEVICE_SECRET":
                res["deviceSecret"] = val
            elif key == "AEGIS_FALLBACK_HOST":
                res["fallbackHost"] = val
            continue
        m_int = _DEFINE_INT_RE.match(line)
        if m_int and m_int.group(1) == "AEGIS_FALLBACK_PORT":
            res["fallbackPort"] = int(m_int.group(2))
    return res


def render_secrets_header(cfg: dict[str, Any]) -> str:
    ssid = _escape_c_str(str(cfg.get("wifiSsid") or "").strip())
    wpass = _escape_c_str(str(cfg.get("wifiPass") or ""))
    dev_code = _escape_c_str(str(cfg.get("deviceCode") or "DEV-A-F05-A-02").strip())
    dev_secret = _escape_c_str(str(cfg.get("deviceSecret") or "device-demo-secret"))
    fb_host = _escape_c_str(str(cfg.get("fallbackHost") or "").strip())
    try:
        fb_port = int(cfg.get("fallbackPort") or 9443)
    except (TypeError, ValueError):
        fb_port = 9443
    if fb_port < 1 or fb_port > 65535:
        fb_port = 9443

    lines = [
        "// Auto-managed by AEGIS-EBS Desktop Control Center (gitignored; never commit).",
        "#pragma once",
        f'#define WIFI_SSID "{ssid}"',
        f'#define WIFI_PASS "{wpass}"',
        "",
        "// AEGIS device identity (must exist & be enabled in server DB).",
        f'#define AEGIS_DEVICE_CODE "{dev_code}"',
        f'#define AEGIS_DEVICE_SECRET "{dev_secret}"',
        "",
        "// Optional static server fallback when UDP discovery (:9999) is blocked on Wi-Fi.",
    ]
    if fb_host:
        lines.append(f'#define AEGIS_FALLBACK_HOST "{fb_host}"')
        lines.append(f"#define AEGIS_FALLBACK_PORT {fb_port}")
    else:
        lines.append('// #define AEGIS_FALLBACK_HOST "192.168.1.10"')
        lines.append(f"// #define AEGIS_FALLBACK_PORT {fb_port}")
    lines.append("")
    return "\n".join(lines)


def cmd_secrets_read(repo: str) -> int:
    inc_dir = Path(repo) / "firmware" / "zone-beacon" / "include"
    secrets_path = inc_dir / "secrets.h"
    example_path = inc_dir / "secrets.example.h"
    if secrets_path.is_file():
        data = parse_secrets_header(secrets_path.read_text(encoding="utf-8"))
        print(json.dumps({"ok": True, "exists": True, "path": str(secrets_path), **data}, ensure_ascii=False))
        return 0
    if example_path.is_file():
        data = parse_secrets_header(example_path.read_text(encoding="utf-8"))
        print(json.dumps({"ok": True, "exists": False, "path": str(secrets_path), **data}, ensure_ascii=False))
        return 0
    print(json.dumps({"ok": False, "error": f"secrets.h directory not found under {inc_dir}"}))
    return 1


def cmd_secrets_write(repo: str) -> int:
    inc_dir = Path(repo) / "firmware" / "zone-beacon" / "include"
    if not inc_dir.is_dir():
        print(json.dumps({"ok": False, "error": f"firmware include directory not found: {inc_dir}"}))
        return 1
    try:
        raw = sys.stdin.read()
        cfg = json.loads(raw)
        if not isinstance(cfg, dict):
            raise ValueError("JSON object expected on stdin")
        if not str(cfg.get("wifiSsid") or "").strip():
            raise ValueError("WIFI_SSID cannot be empty")
        if not str(cfg.get("deviceCode") or "").strip():
            raise ValueError("AEGIS_DEVICE_CODE cannot be empty")
        if not str(cfg.get("deviceSecret") or "").strip():
            raise ValueError("AEGIS_DEVICE_SECRET cannot be empty")
        target = inc_dir / "secrets.h"
        content = render_secrets_header(cfg).encode("utf-8")
        tmp = inc_dir / f".secrets.h.{secrets.token_hex(8)}.tmp"
        flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL
        if hasattr(os, "O_NOFOLLOW"):
            flags |= os.O_NOFOLLOW
        fd = os.open(str(tmp), flags, 0o600)
        try:
            with os.fdopen(fd, "wb") as fh:
                fh.write(content)
                fh.flush()
                os.fsync(fh.fileno())
            if os.name != "nt":
                os.chmod(tmp, 0o600)
            os.replace(tmp, target)
        except Exception:
            try:
                tmp.unlink(missing_ok=True)
            except OSError:
                pass
            raise
        print(json.dumps({"ok": True, "path": str(target)}, ensure_ascii=False))
        return 0
    except Exception as e:
        print(json.dumps({"ok": False, "error": str(e)}, ensure_ascii=False))
        return 1


def main() -> int:
    global HAS_PYSERIAL
    # Only re-exec for serial subcommands (secrets-read/write don't need pyserial)
    need_serial = len(sys.argv) > 1 and sys.argv[1] in ("ports", "reset", "cmd", "monitor")
    if need_serial:
        HAS_PYSERIAL = _ensure_pyserial_or_reexec()

    ap = argparse.ArgumentParser(description="AEGIS-EBS ESP32-S3 USB & secrets helper")
    sub = ap.add_subparsers(dest="subcmd", required=True)

    sub.add_parser("ports", help="List detected USB serial ports as JSON")

    p_rst = sub.add_parser("reset", help="Reset ESP32-S3 via RTS/EN hardware pulse or soft reboot")
    p_rst.add_argument("--port", required=True)
    p_rst.add_argument("--wait", type=float, default=2.5)
    p_rst.add_argument("--soft", action="store_true")

    p_cmd = sub.add_parser("cmd", help="Send one Serial CLI command without rebooting")
    p_cmd.add_argument("--port", required=True)
    p_cmd.add_argument("--send", required=True)
    p_cmd.add_argument("--wait", type=float, default=2.5)
    p_cmd.add_argument("--idle", type=float, default=0.6)

    p_mon = sub.add_parser("monitor", help="Stream interactive 115200 Serial Monitor")
    p_mon.add_argument("--port", required=True)

    p_sr = sub.add_parser("secrets-read", help="Read firmware/zone-beacon/include/secrets.h as JSON")
    p_sr.add_argument("--repo", required=True)

    p_sw = sub.add_parser("secrets-write", help="Write secrets.h from JSON on stdin")
    p_sw.add_argument("--repo", required=True)

    args = ap.parse_args()
    if args.subcmd == "ports":
        return cmd_ports()
    if args.subcmd == "reset":
        return cmd_reset(args.port, args.wait, args.soft)
    if args.subcmd == "cmd":
        return cmd_send(args.port, args.send, args.wait, args.idle)
    if args.subcmd == "monitor":
        return cmd_monitor(args.port)
    if args.subcmd == "secrets-read":
        return cmd_secrets_read(args.repo)
    if args.subcmd == "secrets-write":
        return cmd_secrets_write(args.repo)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
