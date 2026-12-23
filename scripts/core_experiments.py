#!/usr/bin/env python3
"""Measurements for the core requirements (SIMULATION/TRAINING ONLY).

  E1 priority  a CRITICAL published behind a backlog of INFO alerts
  E3 retry     no ACK, client offline, server restart mid-retry
  E5 history   reconnect after 1000 old alerts

Usage: python3 scripts/core_experiments.py [e1|e3|e5 ...]   (default: all)
Needs a built project and free ports 9443/9444. Writes docs/evidence/core/<runId>.json.
"""
import json
import os
import sqlite3
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ebsp

FLEET = 100
BACKLOG = 100
TMP = tempfile.mkdtemp(prefix="aegis-core-")


def query(db, sql, *args):
    con = sqlite3.connect(db, timeout=15)
    try:
        return con.execute(sql, args).fetchall()
    finally:
        con.close()


def publish(op, priority="CRITICAL", **kw):
    reply = op.publish(priority=priority, title="experiment " + priority,
                       instruction="SIMULATION. Do not act.", **kw)
    assert reply.get("ok"), reply
    return reply["alertId"]


def delivery(db, alert_id, code):
    return query(db, "SELECT d.state, d.attempt_count FROM deliveries d JOIN devices v ON v.id=d.device_id"
                     " WHERE d.alert_id=? AND v.device_code=?", alert_id, code)[0]


def wait_state(db, alert_id, code, state, timeout=90):
    end = time.time() + timeout
    while delivery(db, alert_id, code)[0] != state:
        if time.time() > end:
            raise TimeoutError(f"{code} never reached {state}: {delivery(db, alert_id, code)}")
        time.sleep(0.5)
    return {"state": state, "attempts": delivery(db, alert_id, code)[1]}


def e1_priority():
    db = os.path.join(TMP, "e1.db")
    server, _ = ebsp.seed_and_provision(db, os.path.join(TMP, "e1.log"), n_sim=FLEET)
    sim = None
    try:
        with open(os.path.join(TMP, "e1-sim.log"), "w") as log:
            sim = subprocess.Popen(ebsp.sim_cmd(FLEET, "clean", seed=42, duration=90, port=9443),
                                   cwd=ebsp.REPO, stdout=log, stderr=subprocess.STDOUT)
        end = time.time() + 40
        while query(db, "SELECT COUNT(*) FROM audit_events WHERE action='AUTH_DEVICE_SUCCESS'")[0][0] < FLEET:
            assert time.time() < end, "fleet did not connect"
            time.sleep(0.5)
        op = ebsp.Operator("admin", "admin-demo-secret")
        # not waiting for replies: the backlog must still be queued when the CRITICAL arrives
        for i, priority in enumerate(["INFO"] * BACKLOG + ["CRITICAL"]):
            op._conn.send("ALERT_PUBLISH", {
                "requestId": f"e1-{i}", "category": "FIRE_DRILL", "priority": priority,
                "title": f"e1 {priority} {i}", "instruction": "SIMULATION.", "simulation": True,
                "urgency": "Immediate", "severity": "Severe", "certainty": "Observed"})
        sim.wait(timeout=240)
        op.close()
        acks = query(db, "SELECT a.priority, a.created_at, k.acked_at FROM device_acks k"
                         " JOIN alerts a ON a.id=k.alert_id WHERE k.ack_kind='RECEIVED'")
        published = dict(query(db, "SELECT priority, MIN(created_at) FROM alerts GROUP BY priority"))
        done = {p: max((t for q, _, t in acks if q == p), default=None) for p in ("INFO", "CRITICAL")}
        latency = {p: sorted((ebsp.parse_ts(t) - ebsp.parse_ts(c)).total_seconds() * 1000
                             for q, c, t in acks if q == p) for p in ("INFO", "CRITICAL")}
        critical_done = done["CRITICAL"]
        return {
            "fleet": FLEET, "infoAlerts": BACKLOG, "published": published,
            "receivedAcks": {p: len(v) for p, v in latency.items()},
            "medianLatencyMs": {p: round(v[len(v) // 2], 1) for p, v in latency.items() if v},
            "maxLatencyMs": {p: round(v[-1], 1) for p, v in latency.items() if v},
            "infoStillUnackedWhenCriticalFinished": sum(
                1 for p, _, t in acks if p == "INFO" and t > critical_done),
            "states": ebsp.db_stats(db)["deliveriesByState"],
            "retries": ebsp.db_stats(db)["retriesFromAttempts"],
        }
    finally:
        if sim and sim.poll() is None:
            sim.kill()
        server.stop()


def e3_retry():
    db = os.path.join(TMP, "e3.db")
    log = os.path.join(TMP, "e3.log")
    server = ebsp.ServerProc(db, log)
    ebsp._init_db(__import__("pathlib").Path(db))
    server.start()
    out = {}
    try:
        op = ebsp.Operator("admin", "admin-demo-secret")

        silent = ebsp.Device("DEV-A-F01-A-01", auto_ack=False)
        alert = publish(op, floor=1, zone="A")
        out["noAck"] = wait_state(db, alert, "DEV-A-F01-A-01", "FAILED")
        out["noAck"]["pushesReceived"] = sum(1 for p in silent.push_log if p["payload"].get("alertId") == alert)
        silent.close()

        alert = publish(op, floor=2, zone="A")  # nobody connected
        failed = wait_state(db, alert, "DEV-A-F02-A-01", "FAILED")
        back = ebsp.Device("DEV-A-F02-A-01")
        back.sync()
        out["offlineThenReconnect"] = {"whileOffline": failed,
                                       "afterSync": wait_state(db, alert, "DEV-A-F02-A-01", "RECEIVED", 15)}
        back.close()

        alert = publish(op, floor=3, zone="A")
        time.sleep(4)
        before = delivery(db, alert, "DEV-A-F03-A-01")
        exhausted = query(db, "SELECT alert_id FROM deliveries WHERE state='FAILED' LIMIT 1")[0][0]
        op.close()
        server.kill9()
        server = ebsp.ServerProc(db, log).start()
        late = ebsp.Device("DEV-A-F03-A-01")
        out["serverKilledMidRetry"] = {
            "before": {"state": before[0], "attempts": before[1]},
            "after": wait_state(db, alert, "DEV-A-F03-A-01", "RECEIVED", 45)}
        out["failedDeliveryAfterRestart"] = [
            {"state": s, "attempts": n} for s, n in
            query(db, "SELECT state, attempt_count FROM deliveries WHERE alert_id=?", exhausted)]
        late.close()
        return out
    finally:
        server.stop()


def e5_history():
    db = os.path.join(TMP, "e5.db")
    ebsp._init_db(__import__("pathlib").Path(db))
    server = ebsp.ServerProc(db, os.path.join(TMP, "e5.log")).start()
    try:
        op = ebsp.Operator("admin", "admin-demo-secret")
        seen = ebsp.Device("DEV-A-F01-A-01")
        for _ in range(1000):
            reply = op.cancel(publish(op, floor=1, zone="A"))
            assert reply.get("ok"), reply
        time.sleep(2)
        for _ in range(100):
            publish(op, floor=1, zone="A")
        seen.close()
        fresh = ebsp.Device("DEV-A-F01-A-01", auto_ack=False)
        started = time.time()
        reply = fresh.sync()
        result = {"oldAlerts": 1000, "activeAlerts": 100,
                  "syncSeconds": round(time.time() - started, 2),
                  "alertsReturned": len(reply["alerts"]),
                  "tombstonesReturned": len(reply.get("tombstones") or [])}
        fresh.close()
        op.close()
        assert result["alertsReturned"] == 100, result
        return result
    finally:
        server.stop()


if __name__ == "__main__":
    ebsp.install_signal_handlers()
    wanted = sys.argv[1:] or ["e1", "e3", "e5"]
    experiments = {"e1": e1_priority, "e3": e3_retry, "e5": e5_history}
    meta = ebsp.run_meta()
    report = {"meta": meta}
    for name in wanted:
        print("running", name, "...", flush=True)
        report[name] = experiments[name]()
        print(json.dumps(report[name], indent=1), flush=True)
    folder = os.path.join(ebsp.REPO, "docs", "evidence", "core")
    os.makedirs(folder, exist_ok=True)
    path = os.path.join(folder, meta["runId"] + ".json")
    with open(path, "w") as f:
        json.dump(report, f, indent=1)
    print("evidence:", path, "| server logs:", TMP)
