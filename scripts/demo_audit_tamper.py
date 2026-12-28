#!/usr/bin/env python3
"""Safe 1-Byte Audit Hash-Chain Tamper Detection Sandbox Demo (AEGIS-EBS).

Proves tamper-evident SHA-256 audit hash-chain verification WITHOUT ever touching
the live database file:
  1. Takes a read-only SQLite snapshot copy of `--db` (default: aegis.db, or creates
     a fresh temp DB seeded with chained audit rows if missing/empty) into a temporary
     sandbox directory.
  2. Runs Java `AuditVerifyMain` on the sandbox copy and confirms VALID (exit 0).
  3. Verifies the append-only SQLite trigger blocks direct UPDATE, then drops the
     trigger ON THE TEMP COPY ONLY (simulating an attacker with raw DB file access)
     and flips exactly 1 byte in `audit_events.outcome`.
  4. Runs Java `AuditVerifyMain` again and confirms exit 1 + BROKEN seq + SHA-256
     hash mismatch.
  5. Deletes the temporary sandbox copy completely and confirms the live DB remains
     untouched and VALID.

Usage:
  ./run demo tamper-check [--db <path>] [--json] [-h|--help]
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import uuid
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))
import ebsp  # noqa: E402

GENESIS_HASH = "0" * 64
SCHEMA_DIR = ebsp.REPO / "aegis-persistence" / "src" / "main" / "resources" / "db"


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def _append_field(parts: list[str], value: str | None) -> None:
    if value is None:
        parts.append("null;")
    else:
        parts.append(f"{len(value)}:{value};")


def compute_entry_hash(
    prev_hash: str,
    seq_no: int,
    row_id: str,
    occurred_at: str,
    actor_id: str | None,
    action: str,
    scope: str | None,
    outcome: str,
    correlation_id: str | None,
    payload_json: str | None,
) -> str:
    """Exact match to aegis.persistence.AuditRepo#computeEntryHash."""
    parts: list[str] = []
    _append_field(parts, prev_hash)
    parts.append(f"{seq_no};")
    _append_field(parts, row_id)
    _append_field(parts, occurred_at)
    _append_field(parts, actor_id)
    _append_field(parts, action)
    _append_field(parts, scope)
    _append_field(parts, outcome)
    _append_field(parts, correlation_id)
    _append_field(parts, payload_json)
    return hashlib.sha256("".join(parts).encode("utf-8")).hexdigest()


def server_classpath() -> str:
    cp = os.environ.get("AEGIS_SERVER_CP", "").strip()
    if cp:
        return cp
    return ebsp._classpath("aegis-server")


def run_audit_verify(db_path: Path, cp: str) -> tuple[int, dict[str, Any], str]:
    cmd = ["java", "-cp", cp, "aegis.server.AuditVerifyMain", "--db", str(db_path), "--json"]
    proc = subprocess.run(cmd, cwd=ebsp.REPO, capture_output=True, text=True, timeout=60)
    raw = proc.stdout.strip()
    parsed: dict[str, Any] = {}
    for line in reversed(raw.splitlines()):
        line = line.strip()
        if line.startswith("{") and line.endswith("}"):
            parsed = json.loads(line)
            break
    if not parsed:
        raise RuntimeError(
            f"AuditVerifyMain did not return JSON (exit={proc.returncode}): "
            f"stdout={proc.stdout!r} stderr={proc.stderr!r}"
        )
    return proc.returncode, parsed, proc.stderr.strip()


def snapshot_readonly(src_db: Path, dst_db: Path) -> int:
    """Takes a consistent read-only SQLite backup (WAL-safe) without writing to src_db."""
    uri = f"file:{src_db.resolve()}?mode=ro"
    src_con = sqlite3.connect(uri, uri=True, timeout=15)
    try:
        dst_con = sqlite3.connect(str(dst_db), timeout=15)
        try:
            src_con.backup(dst_con)
            dst_con.commit()
            cur = dst_con.execute(
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='audit_events'"
            )
            if cur.fetchone()[0] == 0:
                return 0
            cols = {row[1] for row in dst_con.execute("PRAGMA table_info(audit_events)").fetchall()}
            if "seq_no" not in cols:
                return 0
            return int(
                dst_con.execute("SELECT COUNT(*) FROM audit_events WHERE seq_no IS NOT NULL").fetchone()[0]
            )
        finally:
            dst_con.close()
    finally:
        src_con.close()


def create_fresh_sandbox_db(dst_db: Path) -> int:
    """Creates a fresh 26-table temp SQLite DB with 3 valid SHA-256 chained audit rows."""
    if dst_db.exists():
        dst_db.unlink()
    con = sqlite3.connect(str(dst_db), timeout=15)
    try:
        con.execute("PRAGMA foreign_keys=ON")
        for fname in (
            "001_base_schema.sql",
            "002_showcase_expansion.sql",
            "003_audit_append_only.sql",
            "004_audit_hash_chain.sql",
        ):
            con.executescript((SCHEMA_DIR / fname).read_text(encoding="utf-8"))
        prev_hash = GENESIS_HASH
        samples = [
            ("secops", "AUTH_OPERATOR", "AEGIS-BLD-A", "OK", '{"role":"SECURITY_OPERATOR"}'),
            ("secops", "PUBLISH", "AEGIS-BLD-A", "OK", '{"priority":"CRITICAL","targets":3}'),
            ("DEV-A-F05-A-01", "ACK_USER", "AEGIS-BLD-A", "OK", '{"revision":1}'),
        ]
        base_ts = datetime.now(timezone.utc)
        for idx, (actor, action, scope, outcome, payload) in enumerate(samples, start=1):
            row_id = str(uuid.uuid4())
            occurred_at = base_ts.strftime(f"%Y-%m-%dT%H:%M:%S.{idx:09d}Z")
            corr = str(uuid.uuid4())
            entry_hash = compute_entry_hash(
                prev_hash, idx, row_id, occurred_at, actor, action, scope, outcome, corr, payload
            )
            con.execute(
                "INSERT INTO audit_events(id,occurred_at,actor_id,action,scope,outcome,"
                "correlation_id,payload_json,seq_no,prev_hash,entry_hash) "
                "VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                (row_id, occurred_at, actor, action, scope, outcome, corr, payload, idx, prev_hash, entry_hash),
            )
            prev_hash = entry_hash
        con.commit()
        return len(samples)
    finally:
        con.close()


def flip_one_byte_text(value: str) -> str:
    """Flips exactly 1 ASCII byte in `value` while keeping the same length."""
    if not value:
        return "X"
    raw = bytearray(value.encode("utf-8"))
    # Prefer flipping the last ASCII letter's case (1 bit flip: e.g. "OK" -> "Ok")
    for idx in range(len(raw) - 1, -1, -1):
        b = raw[idx]
        if 65 <= b <= 90:  # A-Z -> a-z
            raw[idx] = b + 32
            return raw.decode("utf-8")
        if 97 <= b <= 122:  # a-z -> A-Z
            raw[idx] = b - 32
            return raw.decode("utf-8")
    # Fallback: change last ASCII byte by +1 (keep printable)
    raw[-1] = 66 if raw[-1] == 65 else 65
    return raw.decode("utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(
        description="AEGIS-EBS Safe 1-Byte Audit Tamper Sandbox Demo (never touches live DB)."
    )
    parser.add_argument(
        "--db",
        default=os.environ.get("AEGIS_DB") or str(ebsp.REPO / "aegis.db"),
        help="Source SQLite DB path to snapshot read-only (default: aegis.db)",
    )
    parser.add_argument("--json", action="store_true", help="Print machine-readable JSON summary")
    args = parser.parse_args()

    src_db = Path(args.db)
    cp = server_classpath()
    live_existed = src_db.is_file()
    live_sha_before = sha256_file(src_db) if live_existed else None
    used_fresh_temp = False

    sandbox_dir = Path(tempfile.mkdtemp(prefix="aegis-tamper-sandbox-"))
    temp_db = sandbox_dir / "aegis-tamper-copy.db"

    def log(msg: str) -> None:
        if not args.json:
            print(msg)

    try:
        log("========================================================================")
        log("  AEGIS-EBS — DEMO KIỂM CHỨNG CHỐNG SỬA 1 BYTE AUDIT HASH-CHAIN (SANDBOX)")
        log("========================================================================")

        # 1. Copy live DB read-only into temp sandbox (or create fresh temp DB if missing/empty)
        chained_in_copy = 0
        if live_existed:
            chained_in_copy = snapshot_readonly(src_db, temp_db)
        if chained_in_copy < 1:
            used_fresh_temp = True
            chained_in_copy = create_fresh_sandbox_db(temp_db)
            log(f"[1/5] Tạo CSDL tạm sandbox (live DB trống/chưa có dòng chained): {temp_db}")
        else:
            log(f"[1/5] Sao chép READ-ONLY từ {src_db} -> bản sao tạm {temp_db} ({chained_in_copy} dòng chained)")

        # 2. Verify temp copy BEFORE tampering -> must be VALID (exit 0)
        rc_before, before_json, _ = run_audit_verify(temp_db, cp)
        if rc_before != 0 or not before_json.get("valid"):
            raise RuntimeError(f"Expected VALID baseline on sandbox copy, got exit={rc_before} {before_json}")
        log(
            f"[2/5] AuditVerifyMain (TRƯỚC khi sửa): exit={rc_before} · VALID ✅ "
            f"· chainedRows={before_json['chainedRows']}/{before_json['totalRows']} "
            f"· headHash={before_json['headHash'][:16]}..."
        )

        # 3. Flip exactly 1 byte in audit_events ON TEMP COPY ONLY
        con = sqlite3.connect(str(temp_db), timeout=15)
        try:
            con.row_factory = sqlite3.Row
            rows = con.execute(
                "SELECT id, occurred_at, actor_id, action, scope, outcome, correlation_id, "
                "payload_json, seq_no, prev_hash, entry_hash "
                "FROM audit_events WHERE seq_no IS NOT NULL ORDER BY seq_no ASC"
            ).fetchall()
            target = rows[len(rows) // 2]  # middle chained row proves history immutability
            target_id = target["id"]
            target_seq = int(target["seq_no"])
            orig_outcome = target["outcome"]
            tampered_outcome = flip_one_byte_text(orig_outcome)
            assert tampered_outcome != orig_outcome and len(tampered_outcome.encode("utf-8")) == len(
                orig_outcome.encode("utf-8")
            )

            # Layer 1 proof: append-only SQLite trigger blocks unauthorized UPDATE
            trigger_blocked = False
            try:
                con.execute("UPDATE audit_events SET outcome=? WHERE id=?", (tampered_outcome, target_id))
            except sqlite3.DatabaseError:
                trigger_blocked = True
                con.rollback()

            # Simulate attacker with raw file access dropping trigger ON TEMP COPY ONLY
            con.execute("DROP TRIGGER IF EXISTS audit_events_no_update")
            con.execute("UPDATE audit_events SET outcome=? WHERE id=?", (tampered_outcome, target_id))
            con.commit()

            stored_hash = target["entry_hash"]
            recomputed_hash = compute_entry_hash(
                target["prev_hash"],
                target_seq,
                target_id,
                target["occurred_at"],
                target["actor_id"],
                target["action"],
                target["scope"],
                tampered_outcome,
                target["correlation_id"],
                target["payload_json"],
            )
        finally:
            con.close()

        log(
            f"[3/5] Giả lập kẻ tấn công sửa 1 byte trên BẢN SAO TẠM (trigger chặn={trigger_blocked} -> "
            f"gỡ trigger bản sao -> đổi seq={target_seq} outcome '{orig_outcome}' -> '{tampered_outcome}')"
        )
        log(f"      Hash gốc lưu trong DB : {stored_hash}")
        log(f"      Hash tính lại sau sửa : {recomputed_hash}")

        # 4. Verify temp copy AFTER 1-byte flip -> MUST exit 1 + BROKEN seq + hash mismatch
        rc_after, after_json, _ = run_audit_verify(temp_db, cp)
        if rc_after != 1 or after_json.get("valid") is not False:
            raise RuntimeError(f"Expected exit=1 and valid=False after tamper, got exit={rc_after} {after_json}")
        if int(after_json.get("firstBrokenSeq", -1)) != target_seq:
            raise RuntimeError(
                f"Expected firstBrokenSeq={target_seq}, got {after_json.get('firstBrokenSeq')}"
            )
        reason = str(after_json.get("reason") or "")
        if "mismatch" not in reason.lower():
            raise RuntimeError(f"Expected hash mismatch reason, got {reason!r}")

        log(
            f"[4/5] AuditVerifyMain (SAU khi sửa 1 byte): exit={rc_after} · BROKEN 🚨 "
            f"· firstBrokenSeq={after_json['firstBrokenSeq']} · reason='{reason}'"
        )
    finally:
        shutil.rmtree(sandbox_dir, ignore_errors=True)

    # 5. Confirm temp copy deleted & live DB untouched
    if temp_db.exists() or sandbox_dir.exists():
        raise RuntimeError(f"Temp sandbox was not cleaned up: {sandbox_dir}")

    live_verified = None
    live_sha_unchanged = None
    if live_existed:
        live_sha_after = sha256_file(src_db)
        live_sha_unchanged = live_sha_after == live_sha_before
        rc_live, live_json, _ = run_audit_verify(src_db, cp)
        if rc_live != 0 or not live_json.get("valid"):
            raise RuntimeError(f"Live DB verification failed: exit={rc_live} {live_json}")
        live_verified = live_json
        log(
            f"[5/5] Đã xóa bản sao tạm · Kiểm tra lại CSDL thật {src_db}: "
            f"VALID ✅ (exit=0, chainedRows={live_json['chainedRows']}, "
            f"file SHA-256 unchanged={live_sha_unchanged})"
        )
    else:
        log("[5/5] Đã xóa sạch thư mục sandbox tạm (không tác động CSDL nào trong dự án).")

    summary = {
        "ok": True,
        "sourceDb": str(src_db),
        "liveDbExisted": live_existed,
        "usedFreshTempSeed": used_fresh_temp,
        "beforeTamper": {"exitCode": rc_before, **before_json},
        "tamperAction": {
            "triggerBlockedFirst": trigger_blocked,
            "targetSeq": target_seq,
            "targetId": target_id,
            "originalOutcome": orig_outcome,
            "tamperedOutcome": tampered_outcome,
            "storedHash": stored_hash,
            "recomputedHash": recomputed_hash,
        },
        "afterTamper": {"exitCode": rc_after, **after_json},
        "tempCopyDeleted": not temp_db.exists(),
        "liveDbSha256Unchanged": live_sha_unchanged,
        "liveDbVerification": live_verified,
    }
    if args.json:
        print(json.dumps(summary, ensure_ascii=False, indent=2))
    else:
        log("------------------------------------------------------------------------")
        log("KẾT LUẬN: PASS ✅ — Phát hiện chính xác sai lệch 1 byte & CSDL thật an toàn 100%.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
