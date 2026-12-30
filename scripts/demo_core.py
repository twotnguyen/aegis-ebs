#!/usr/bin/env python3
"""Helpers for the six demo scenes (SIMULATION/TRAINING ONLY). See docs/guides/DEMO-CORE.md.

  reset [DEVICE_CODE ...]  fresh database with only the demo devices enabled (old one is kept)
  wipe [--history-only]    clean wipe (live via TLS ADMIN_DB_RESET if server up, else offline)
  revoke                   disable an operator in the middle of an open session
  audit ALERT_ID           every audit line about one alert

AEGIS_DB selects another database file (default: aegis.db).
"""
import hashlib
import json
import os
import shutil
import socket
import sqlite3
import sys
import tempfile
import time
import uuid
from datetime import datetime, timezone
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
    tmp_dir = Path(tempfile.mkdtemp(prefix="aegis-demo-"))
    try:
        ebsp.ServerProc(DB, tmp_dir / "aegis-demo-reset.log").start().stop()
    finally:
        shutil.rmtree(tmp_dir, ignore_errors=True)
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


OPERATIONAL_TABLES_FK_ORDER = (
    "device_acks",
    "delivery_attempts",
    "deliveries",
    "alert_targets",
    "alert_revisions",
    "alert_approvals",
    "operation_receipts",
    "alert_operations",
    "incident_alerts",
    "incident_events",
    "metrics_samples",
    "network_fault_events",
    "network_fault_runs",
    "incidents",
    "alerts",
    "audit_events",
)


def _free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


def _clean_client_inboxes() -> int:
    cleaned = 0
    if DB.resolve().parent == Path(ebsp.REPO).resolve():
        for stale in Path(ebsp.REPO).glob("client-inbox-*.db*"):
            stale.unlink(missing_ok=True)
            cleaned += 1
    return cleaned


def _audit_entry_hash(prev_hash: str, seq_no: int, eid: str, occurred_at: str,
                      actor_id: str | None, action: str, scope: str | None,
                      outcome: str, correlation_id: str | None,
                      payload_json: str | None) -> str:
    def enc(val: str | None) -> str:
        return "null;" if val is None else f"{len(val)}:{val};"

    raw = (
        enc(prev_hash)
        + f"{seq_no};"
        + enc(eid)
        + enc(occurred_at)
        + enc(actor_id)
        + enc(action)
        + enc(scope)
        + enc(outcome)
        + enc(correlation_id)
        + enc(payload_json)
    )
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def _offline_history_wipe() -> dict:
    con = sqlite3.connect(str(DB), timeout=15, isolation_level=None)
    try:
        con.execute("PRAGMA foreign_keys=ON")
        con.execute("BEGIN IMMEDIATE")
        try:
            con.execute("DROP TRIGGER IF EXISTS audit_events_no_update")
            con.execute("DROP TRIGGER IF EXISTS audit_events_no_delete")
            for tbl in OPERATIONAL_TABLES_FK_ORDER:
                con.execute(f"DELETE FROM {tbl}")
            con.execute(
                "CREATE TRIGGER IF NOT EXISTS audit_events_no_update BEFORE UPDATE ON audit_events "
                "BEGIN SELECT RAISE(ABORT, 'audit_events is append-only'); END"
            )
            con.execute(
                "CREATE TRIGGER IF NOT EXISTS audit_events_no_delete BEFORE DELETE ON audit_events "
                "BEGIN SELECT RAISE(ABORT, 'audit_events is append-only'); END"
            )
            users_count = con.execute("SELECT COUNT(*) FROM users").fetchone()[0]
            devices_count = con.execute("SELECT COUNT(*) FROM devices").fetchone()[0]
            b_row = con.execute("SELECT id FROM buildings LIMIT 1").fetchone()
            building_id = b_row[0] if b_row else "AEGIS-BLD-A"
            a_row = con.execute("SELECT id FROM users WHERE username='admin' LIMIT 1").fetchone()
            actor_id = a_row[0] if a_row else None
            audit_id = str(uuid.uuid4())
            occurred_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%f000Z")
            payload_json = json.dumps(
                {
                    "mode": "HISTORY_ONLY",
                    "actor": "cli-offline",
                    "usersCount": users_count,
                    "devicesCount": devices_count,
                },
                ensure_ascii=True,
                separators=(",", ":"),
            )
            prev_hash = "0" * 64
            entry_hash = _audit_entry_hash(
                prev_hash, 1, audit_id, occurred_at, actor_id,
                "DB_RESET", building_id, "OK", None, payload_json
            )
            con.execute(
                "INSERT INTO audit_events(id,occurred_at,actor_id,action,scope,outcome,"
                "correlation_id,payload_json,seq_no,prev_hash,entry_hash) "
                "VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                (audit_id, occurred_at, actor_id, "DB_RESET", building_id, "OK",
                 None, payload_json, 1, prev_hash, entry_hash),
            )
            con.execute("COMMIT")
            return {
                "ok": True,
                "mode": "HISTORY_ONLY",
                "usersCount": users_count,
                "devicesCount": devices_count,
                "auditId": audit_id,
                "auditHeadHash": entry_hash,
            }
        except Exception:
            con.execute("ROLLBACK")
            raise
    finally:
        con.close()


def wipe(args):
    mode = "FACTORY"
    tls_port = int(os.environ.get("AEGIS_TLS_PORT", "9443"))
    username = os.environ.get("AEGIS_ADMIN_USER", "admin")
    password = os.environ.get("AEGIS_ADMIN_PASSWORD", "admin-demo-secret")
    i = 0
    while i < len(args):
        arg = args[i]
        if arg == "--history-only":
            mode = "HISTORY_ONLY"
            i += 1
        elif arg == "--port" and i + 1 < len(args):
            tls_port = int(args[i + 1])
            i += 2
        elif arg == "--username" and i + 1 < len(args):
            username = args[i + 1]
            i += 2
        elif arg == "--password" and i + 1 < len(args):
            password = args[i + 1]
            i += 2
        else:
            sys.exit(f"unknown wipe option: {arg}\nUsage: demo_core.py wipe [--history-only]")

    if ebsp._port_open(tls_port):
        op = ebsp.Operator(username, password, port=tls_port)
        try:
            res = op.command("ADMIN_DB_RESET", {"mode": mode, "confirm": "RESET"}, timeout=30)
        finally:
            op.close()
        if not res.get("ok"):
            sys.exit(f"ADMIN_DB_RESET failed: {res.get('code')} {res.get('message', '')}")
        cleaned = _clean_client_inboxes()
        if cleaned:
            print(f"removed {cleaned} stale JavaFX client-inbox file(s)")
        print(
            f"wiped (live {res.get('mode', mode)}): users={res.get('usersCount')} "
            f"devices={res.get('devicesCount')} activeAlerts=0 "
            f"auditHead={str(res.get('auditHeadHash', ''))[:12]}"
        )
        return

    if mode == "HISTORY_ONLY" and DB.exists():
        res = _offline_history_wipe()
        cleaned = _clean_client_inboxes()
        if cleaned:
            print(f"removed {cleaned} stale JavaFX client-inbox file(s)")
        print(
            f"wiped (offline HISTORY_ONLY): users={res['usersCount']} "
            f"devices={res['devicesCount']} activeAlerts=0 "
            f"auditHead={res['auditHeadHash'][:12]}"
        )
        return

    # Offline FACTORY wipe: recreate clean 26-table DB with ALL devices enabled & genesis DB_RESET audit row
    if DB.exists():
        try:
            execute("PRAGMA wal_checkpoint(TRUNCATE)")
        except Exception:
            pass
        DB.unlink(missing_ok=True)
        for suffix in ("-wal", "-shm"):
            Path(str(DB) + suffix).unlink(missing_ok=True)
    ebsp._init_db(DB)
    tmp_tls = _free_port()
    tmp_ws = _free_port()
    tmp_dir = Path(tempfile.mkdtemp(prefix="aegis-demo-"))
    srv = None
    try:
        srv = ebsp.ServerProc(
            DB, tmp_dir / "aegis-demo-wipe.log",
            tls_port=tmp_tls, ws_port=tmp_ws
        ).start()
        op = ebsp.Operator("admin", "admin-demo-secret", port=tmp_tls)
        try:
            res = op.command("ADMIN_DB_RESET", {"mode": "FACTORY", "confirm": "RESET"}, timeout=30)
        finally:
            op.close()
        if not res.get("ok"):
            sys.exit(f"offline FACTORY wipe failed: {res}")
    finally:
        if srv is not None:
            srv.stop()
        shutil.rmtree(tmp_dir, ignore_errors=True)
    cleaned = _clean_client_inboxes()
    if cleaned:
        print(f"removed {cleaned} stale JavaFX client-inbox file(s)")
    print(
        f"wiped (offline FACTORY): users={res.get('usersCount')} "
        f"devices={res.get('devicesCount')} activeAlerts=0 "
        f"auditHead={str(res.get('auditHeadHash', ''))[:12]}"
    )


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
    elif command == "wipe":
        wipe(args)
    elif command == "revoke":
        revoke()
    elif command == "audit" and len(args) == 1:
        audit(args[0])
    else:
        sys.exit(__doc__)
