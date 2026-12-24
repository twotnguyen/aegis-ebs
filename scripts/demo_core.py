#!/usr/bin/env python3
"""Helpers for the six demo scenes (SIMULATION/TRAINING ONLY). See docs/guides/DEMO-CORE.md.

  reset [DEVICE_CODE ...]  fresh database with only the demo devices enabled (old one is kept)
  revoke                   disable an operator in the middle of an open session
  audit ALERT_ID           every audit line about one alert

AEGIS_DB selects another database file (default: aegis.db).
"""
import os
import sqlite3
import sys
import tempfile
import time
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ebsp

DB = Path(os.environ.get("AEGIS_DB") or Path(ebsp.REPO) / "aegis.db")
DEMO_DEVICES = ["DEV-A-F05-A-01", "DEV-A-F05-A-02", "DEV-A-F05-B-01"]


def execute(sql, *args):
    con = sqlite3.connect(DB, timeout=15)
    try:
        with con:
            return con.execute(sql, args).fetchall()
    finally:
        con.close()


def reset(devices):
    devices = devices or DEMO_DEVICES
    if ebsp._port_open(9443):
        sys.exit("stop the running server first (port 9443 is in use)")
    if DB.exists():
        execute("PRAGMA wal_checkpoint(TRUNCATE)")
        kept = DB.with_name(DB.name + time.strftime(".bak-%Y%m%d-%H%M%S"))
        DB.rename(kept)
        for suffix in ("-wal", "-shm"):
            Path(str(DB) + suffix).unlink(missing_ok=True)
        print("previous database kept as", kept)
    ebsp._init_db(DB)
    ebsp.ServerProc(DB, Path(tempfile.gettempdir()) / "aegis-demo-reset.log").start().stop()
    marks = ",".join("?" * len(devices))
    execute(f"UPDATE devices SET enabled = device_code IN ({marks})", *devices)
    found = [row[0] for row in execute("SELECT device_code FROM devices WHERE enabled=1")]
    missing = sorted(set(devices) - set(found))
    if missing:
        sys.exit("unknown device code(s): " + ", ".join(missing))
    cleaned_inboxes = 0
    if DB.resolve().parent == Path(ebsp.REPO).resolve():
        for stale in Path(ebsp.REPO).glob("client-inbox-*.db*"):
            stale.unlink(missing_ok=True)
            cleaned_inboxes += 1
    if cleaned_inboxes:
        print(f"removed {cleaned_inboxes} stale JavaFX client-inbox file(s)")
    print("ready. enabled devices:", ", ".join(sorted(found)))


def revoke():
    secops = ebsp.Operator("secops", "secops-demo-secret")
    drill = dict(priority="INFO", title="Revocation drill", instruction="SIMULATION.", floor=5, zone="A")
    first = secops.publish(**drill)
    print("secops publishes while enabled:  ", "OK" if first.get("ok") else first)
    execute("UPDATE users SET enabled=0 WHERE username='secops'")
    try:
        second = secops.publish(**drill)
        print("same session after disabling:    ", second.get("code", "OK"), second.get("message", ""))
    finally:
        execute("UPDATE users SET enabled=1 WHERE username='secops'")
        secops.close()
    if first.get("ok"):
        admin = ebsp.Operator("admin", "admin-demo-secret")
        admin.cancel(first["alertId"], "drill over")
        admin.close()


def audit(alert_id):
    rows = execute(
        "SELECT a.occurred_at, a.action, a.outcome, COALESCE(u.username, d.device_code, (SELECT device_code"
        " FROM devices WHERE id=json_extract(a.payload_json,'$.deviceId')), a.actor_id, '-')"
        " FROM audit_events a LEFT JOIN users u ON u.id=a.actor_id LEFT JOIN devices d ON d.id=a.actor_id"
        " WHERE a.scope=? OR instr(COALESCE(a.payload_json,''), ?) ORDER BY a.occurred_at, a.rowid",
        alert_id, alert_id)
    for at, action, outcome, who in rows:
        print(f"{at[11:23]}  {action:<20} {outcome:<9} {who}")
    print(len(rows), "audit line(s)")


if __name__ == "__main__":
    command, args = (sys.argv[1] if len(sys.argv) > 1 else ""), sys.argv[2:]
    if command == "reset":
        reset(args)
    elif command == "revoke":
        revoke()
    elif command == "audit" and len(args) == 1:
        audit(args[0])
    else:
        sys.exit(__doc__)
