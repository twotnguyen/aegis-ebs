#!/usr/bin/env python3
"""Unit tests for scripts/esp32_tool.py (no hardware required)."""
from __future__ import annotations

import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
TOOL = REPO / "scripts" / "esp32_tool.py"

sys.path.insert(0, str(REPO / "scripts"))
import esp32_tool  # noqa: E402


class Esp32ToolTest(unittest.TestCase):
    def test_parse_and_render_secrets_roundtrip_with_escaping(self):
        cfg = {
            "wifiSsid": 'Office "2.4G" \\ Main',
            "wifiPass": 'P@ss"word\\123',
            "deviceCode": "DEV-A-F05-A-02",
            "deviceSecret": "sec-demo-99",
            "fallbackHost": "192.168.1.45",
            "fallbackPort": 9443,
        }
        rendered = esp32_tool.render_secrets_header(cfg)
        parsed = esp32_tool.parse_secrets_header(rendered)
        self.assertEqual(parsed, cfg)

    def test_render_comments_out_blank_fallback_host(self):
        rendered = esp32_tool.render_secrets_header({
            "wifiSsid": "LabWifi",
            "wifiPass": "12345678",
            "deviceCode": "DEV-A-F05-A-02",
            "deviceSecret": "device-demo-secret",
            "fallbackHost": "",
            "fallbackPort": 9443,
        })
        self.assertIn('// #define AEGIS_FALLBACK_HOST', rendered)
        parsed = esp32_tool.parse_secrets_header(rendered)
        self.assertEqual(parsed["fallbackHost"], "")
        self.assertEqual(parsed["wifiSsid"], "LabWifi")

    def test_secrets_cli_read_and_write_permissions(self):
        with tempfile.TemporaryDirectory() as td:
            inc = Path(td) / "firmware" / "zone-beacon" / "include"
            inc.mkdir(parents=True)
            (inc / "secrets.example.h").write_text(
                '#pragma once\n#define WIFI_SSID "demo"\n#define WIFI_PASS "pw"\n'
                '#define AEGIS_DEVICE_CODE "DEV-A-F05-A-02"\n'
                '#define AEGIS_DEVICE_SECRET "device-demo-secret"\n',
                encoding="utf-8",
            )
            r1 = subprocess.run(
                [sys.executable, str(TOOL), "secrets-read", "--repo", td],
                capture_output=True, text=True, check=True,
            )
            d1 = json.loads(r1.stdout)
            self.assertTrue(d1["ok"])
            self.assertFalse(d1["exists"])
            self.assertEqual(d1["wifiSsid"], "demo")

            payload = json.dumps({
                "wifiSsid": "HUTECH-Lab",
                "wifiPass": "secret123",
                "deviceCode": "DEV-A-F05-A-02",
                "deviceSecret": "device-demo-secret",
                "fallbackHost": "192.168.1.45",
                "fallbackPort": 9443,
            })
            r2 = subprocess.run(
                [sys.executable, str(TOOL), "secrets-write", "--repo", td],
                input=payload, capture_output=True, text=True, check=True,
            )
            d2 = json.loads(r2.stdout)
            self.assertTrue(d2["ok"])
            secrets_file = inc / "secrets.h"
            self.assertTrue(secrets_file.is_file())
            if os.name != "nt":
                mode = stat.S_IMODE(secrets_file.stat().st_mode)
                self.assertEqual(mode, 0o600)

            r3 = subprocess.run(
                [sys.executable, str(TOOL), "secrets-read", "--repo", td],
                capture_output=True, text=True, check=True,
            )
            d3 = json.loads(r3.stdout)
            self.assertTrue(d3["ok"])
            self.assertTrue(d3["exists"])
            self.assertEqual(d3["wifiSsid"], "HUTECH-Lab")
            self.assertEqual(d3["fallbackHost"], "192.168.1.45")

    def test_macos_port_filter_and_esp32_classification(self):
        self.assertTrue(esp32_tool._is_ignored_macos_port("/dev/cu.Bluetooth-Incoming-Port"))
        self.assertTrue(esp32_tool._is_ignored_macos_port("/dev/cu.JBLCharge4"))
        self.assertTrue(esp32_tool._is_ignored_macos_port("/dev/cu.debug-console"))
        self.assertFalse(esp32_tool._is_ignored_macos_port("/dev/cu.usbmodem5D330671011"))
        self.assertFalse(esp32_tool._is_ignored_macos_port("/dev/cu.wchusbserial110"))
        self.assertTrue(esp32_tool._is_likely_esp32("/dev/cu.usbmodem5D330671011", "USB Single Serial"))
        self.assertTrue(esp32_tool._is_likely_esp32("COM4", "USB-Enhanced-SERIAL CH343"))
        self.assertFalse(esp32_tool._is_likely_esp32("COM1", "Communications Port"))

    def test_cmd_send_rejects_embedded_newlines(self):
        for bad_cmd in ("status\nsim fire", "status\r\nreboot", "help\rsim gas"):
            r = subprocess.run(
                [sys.executable, str(TOOL), "cmd", "--port", "/dev/null", "--send", bad_cmd],
                capture_output=True, text=True,
            )
            self.assertEqual(r.returncode, 2, bad_cmd)
            data = json.loads(r.stdout)
            self.assertFalse(data["ok"])
            self.assertIn("CR/LF", data["error"])

    def test_secrets_write_leaves_no_temp_files(self):
        with tempfile.TemporaryDirectory() as td:
            inc = Path(td) / "firmware" / "zone-beacon" / "include"
            inc.mkdir(parents=True)
            payload = json.dumps({
                "wifiSsid": "LabNet",
                "wifiPass": "s3cr3t!",
                "deviceCode": "DEV-A-F05-A-02",
                "deviceSecret": "dev-secret-xyz",
            })
            r = subprocess.run(
                [sys.executable, str(TOOL), "secrets-write", "--repo", td],
                input=payload, capture_output=True, text=True, check=True,
            )
            self.assertTrue(json.loads(r.stdout)["ok"])
            leftovers = [p.name for p in inc.iterdir() if p.name != "secrets.h"]
            self.assertEqual(leftovers, [])
            if os.name != "nt":
                mode = stat.S_IMODE((inc / "secrets.h").stat().st_mode)
                self.assertEqual(mode, 0o600)


if __name__ == "__main__":
    unittest.main()
