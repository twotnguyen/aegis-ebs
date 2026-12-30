#!/usr/bin/env python3
"""Offline tests for the authenticated Admin Console surface of web-operator-bridge.py."""
import importlib.util
import json
import os
import sqlite3
import sys
import tempfile
import types
import unittest
import uuid
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
BRIDGE = SCRIPTS / "web-operator-bridge.py"
SECRET = "super-secret-hash-DO-NOT-LEAK"
PASSWORDS = {"root": "root-pass", "alice": "alice-pass", "bob": "bob-pass"}

SCHEMA = """
CREATE TABLE buildings (id TEXT PRIMARY KEY, code TEXT NOT NULL UNIQUE,
                        name TEXT NOT NULL);
CREATE TABLE floors (id TEXT PRIMARY KEY,
                     building_id TEXT NOT NULL REFERENCES buildings(id),
                     floor_number INTEGER NOT NULL, label TEXT,
                     UNIQUE(building_id, floor_number));
CREATE TABLE users (id TEXT PRIMARY KEY, username TEXT NOT NULL UNIQUE,
                    password_hash TEXT NOT NULL,
                    role TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1,
                    created_at TEXT NOT NULL);
CREATE TABLE role_grants (id TEXT PRIMARY KEY,
                          user_id TEXT NOT NULL REFERENCES users(id),
                          building_id TEXT REFERENCES buildings(id),
                          floor_id TEXT REFERENCES floors(id),
                          scope TEXT NOT NULL, granted_at TEXT NOT NULL);
CREATE TABLE alerts (id TEXT PRIMARY KEY,
                     building_id TEXT NOT NULL REFERENCES buildings(id),
                     created_by TEXT NOT NULL REFERENCES users(id),
                     category TEXT NOT NULL, priority TEXT NOT NULL,
                     state TEXT NOT NULL, current_revision INTEGER NOT NULL DEFAULT 1,
                     created_at TEXT NOT NULL, expires_at TEXT);
CREATE TABLE audit_events (id TEXT PRIMARY KEY, occurred_at TEXT NOT NULL,
                           actor_id TEXT, action TEXT NOT NULL, scope TEXT,
                           outcome TEXT NOT NULL, correlation_id TEXT,
                           payload_json TEXT);
"""
TS = "2026-01-01T00:00:00.000000000Z"
FRAMES = []          # (type, payload) the bridge sent over the admin TLS session
SERVER_DOWN = False


def seed(db_path):
    conn = sqlite3.connect(str(db_path))
    try:
        conn.executescript(SCHEMA)
        conn.executemany("INSERT INTO buildings VALUES (?,?,?)", [
            ("B-1", "MAIN", "Main building"), ("B-2", "ANNEX", "Annex")])
        conn.executemany("INSERT INTO floors VALUES (?,?,?,?)", [
            ("F-1-1", "B-1", 1, "F01"), ("F-1-2", "B-1", 2, "F02"),
            ("F-2-1", "B-2", 1, "A01")])
        conn.executemany("INSERT INTO users VALUES (?,?,?,?,?,?)", [
            ("U-ALICE", "alice", SECRET, "SECURITY_OPERATOR", 1, TS),
            ("U-BOB", "bob", "another-secret-hash", "FLOOR_MANAGER", 0, TS),
            ("U-ADMIN", "root", "root-secret-hash-DO-NOT-LEAK", "SYSTEM_ADMIN", 1, TS)])
        conn.execute("INSERT INTO role_grants VALUES (?,?,?,?,?,?)",
                     ("G-SEED", "U-BOB", "B-1", "F-1-2", "VIEW", TS))
        conn.executemany("INSERT INTO alerts VALUES (?,?,?,?,?,?,?,?,?)", [
            ("A-ACTIVE", "B-1", "U-ALICE", "FIRE_DRILL", "CRITICAL",
             "ACTIVE", 1, TS, None),
            ("A-CANCELLED", "B-1", "U-ALICE", "FIRE_DRILL", "CRITICAL",
             "CANCELLED", 1, TS, None)])
        conn.executemany("INSERT INTO audit_events VALUES (?,?,?,?,?,?,?,?)", [
            ("E-1", "2026-01-02T00:00:00.000000000Z", "U-BOB",
             "USER_LOGIN", "B-1", "OK", None, '{"password":"hunter2"}'),
            ("E-2", "2026-01-03T00:00:00.000000000Z", "U-ALICE",
             "ROLE_GRANT_CREATED", "B-1", "OK", "G-SEED",
             '{"grantId":"G-SEED"}'),
            ("E-3", "2026-01-04T00:00:00.000000000Z", "U-BOB",
             "USER_LOGIN", "B-1", "FAIL", None, "{}")])
        conn.commit()
    finally:
        conn.close()


def fake_ebsp_module(db_path):
    """Stand in for the slow/external TLS auth at the test boundary."""
    class BoundOperator:
        def __init__(self, username, password, port=None):
            self.role = None
            self.user_id = None
            con = sqlite3.connect(str(db_path))
            try:
                row = con.execute(
                    "SELECT id, role, enabled FROM users WHERE username=?",
                    (username,)).fetchone()
            finally:
                con.close()
            if row is None or PASSWORDS.get(username) != password or not row[2]:
                raise PermissionError("auth rejected")
            self.role = row[1]
            self.user_id = row[0]
            self.closed = False
            FRAMES.clear()

        def command(self, msg_type, payload, timeout=15):
            # Grant rules are the Java server's job (AdminCommandsIntegrationTest);
            # here we only check what the bridge forwards and how it maps replies.
            FRAMES.append((msg_type, dict(payload)))
            if SERVER_DOWN:
                raise ConnectionError("server gone")
            if payload.get("username") == "employee":
                return {"ok": False, "code": "BAD_REQUEST", "message": "role cannot publish"}
            grant = {"grantId": payload.get("grantId", "G-NEW"), "username": "alice",
                     "role": "SECURITY_OPERATOR", "buildingId": payload.get("buildingId", "B-1"),
                     "floorId": None, "scope": "PUBLISH", "grantedAt": TS}
            return {"ok": True, "duplicate": False, "auditId": "AUD-1", "grant": grant}

        def close(self):
            self.closed = True

    module = types.ModuleType("ebsp")
    module.Operator = BoundOperator
    module.REPO = str(SCRIPTS.parent)
    return module


def load_bridge(name, db_path, host=None, origins=None):
    keys = {"AEGIS_DB": str(db_path), "WEB_BRIDGE_HOST": host,
            "WEB_BRIDGE_ORIGINS": origins}
    previous = {key: os.environ.get(key) for key in keys}
    old_ebsp = sys.modules.get("ebsp")
    try:
        for key, value in keys.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value
        sys.modules["ebsp"] = fake_ebsp_module(db_path)
        spec = importlib.util.spec_from_file_location(name, BRIDGE)
        assert spec is not None and spec.loader is not None
        module = importlib.util.module_from_spec(spec)
        sys.modules[name] = module
        spec.loader.exec_module(module)
        return module
    finally:
        for key, value in previous.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value
        if old_ebsp is None:
            sys.modules.pop("ebsp", None)
        else:
            sys.modules["ebsp"] = old_ebsp


class InProcessHandler:
    def __init__(self, bridge, body=None, headers=None):
        self.bridge = bridge
        self.body = body or {}
        self.headers = headers or {}
        self.sent = (0, {})

    def _json_body(self):
        return self.body

    def _send(self, status, obj):
        self.sent = status, obj

    def get(self, path, query=""):
        full = path + ("?" + query if query else "")
        route, query_string = (full.split("?", 1) + [""])[:2]
        self.bridge.Handler._reply(
            self, route, lambda: self.bridge.Handler._get(self, route, query_string, self.headers))
        return self.sent

    def post(self, path, body):
        route = path.split("?", 1)[0]
        self.body = body
        self.bridge.Handler._reply(
            self, route, lambda: self.bridge.Handler._post(
                self, route, self._json_body(), self.headers))
        return self.sent


class AdminBridgeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.db = Path(cls.tmp.name) / "admin-test.db"
        seed(cls.db)
        cls.bridge = load_bridge("web_operator_bridge_admin", cls.db)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()
        sys.modules.pop("web_operator_bridge_admin", None)

    def req(self, method, path, body=None, query="", token=None):
        headers = {"Authorization": f"Bearer {token}"} if token else {}
        handler = InProcessHandler(self.bridge, body, headers)
        return handler.get(path, query) if method == "GET" else handler.post(path, body)

    def login(self, username="root", password="root-pass"):
        status, result = self.req("POST", "/api/admin/login",
                                  {"username": username, "password": password})
        self.assertEqual(200, status, result)
        return result["token"]

    def audit_count(self):
        return self.bridge.admin_overview()["counts"]["auditEvents"]

    def assert_clean(self, payload):
        text = json.dumps(payload, ensure_ascii=False)
        for secret in (SECRET, "another-secret-hash", "root-secret-hash-DO-NOT-LEAK",
                       "root-pass", "password_hash"):
            self.assertNotIn(secret, text)

    def test_01_default_config_stays_loopback(self):
        self.assertEqual("127.0.0.1", self.bridge.BIND_HOST)
        self.assertIn("http://localhost:5173", self.bridge.ALLOWED_ORIGINS)

    def test_02_unauthenticated_admin_routes_401(self):
        for method, path, body in (
            ("GET", "/api/admin/overview", None),
            ("GET", "/api/admin/users", None),
            ("GET", "/api/admin/grants", None),
            ("GET", "/api/admin/audit", None),
            ("POST", "/api/admin/grants/approve", {}),
            ("POST", "/api/admin/grants/revoke", {}),
        ):
            status, result = self.req(method, path, body)
            self.assertEqual(401, status, (method, path, result))

    def test_03_login_rejects_bad_credentials(self):
        for username, password in (("root", "wrong"), ("alice", "alice-pass"),
                                   ("bob", "bob-pass"), ("ghost", "root-pass")):
            status, result = self.req("POST", "/api/admin/login",
                                      {"username": username, "password": password})
            self.assertEqual(401, status, (username, result))
            self.assert_clean(result)

    def test_04_authenticated_reads_and_approve_is_a_server_command(self):
        token = self.login()
        status, result = self.req("GET", "/api/admin/overview", token=token)
        self.assertEqual(200, status, result)
        self.assertEqual({"users": 3, "roleGrants": 1, "auditEvents": 3,
                          "activeAlerts": 1}, result["counts"])
        status, result = self.req("POST", "/api/admin/grants/approve", {
            "username": "alice", "buildingId": "B-1", "operator": "alice",
        }, token=token)
        self.assertEqual(200, status, result)
        # the actor comes from the authenticated TLS session, never from the body
        self.assertEqual([("ADMIN_GRANT_APPROVE", {"username": "alice", "buildingId": "B-1"})],
                         FRAMES)
        self.assertEqual("G-NEW", result["grant"]["id"])
        self.assertEqual("B-1", result["grant"]["building_id"])
        self.assertEqual("AUD-1", result["auditId"])
        # the bridge itself no longer writes role_grants
        self.assertEqual(1, self.bridge.admin_overview()["counts"]["roleGrants"])

    def test_05_non_admin_login_rejected(self):
        status, result = self.req("POST", "/api/admin/login",
                                  {"username": "alice", "password": "alice-pass"})
        self.assertEqual(401, status, result)

    def test_06_server_rejection_is_400(self):
        token = self.login()
        status, result = self.req("POST", "/api/admin/grants/approve", {
            "username": "employee", "buildingId": "B-1", "scope": "PUBLISH",
        }, token=token)
        self.assertEqual(400, status, result)
        self.assertEqual("PUBLISH", FRAMES[-1][1]["scope"])

    def test_07_revoke_forwards_grant_id(self):
        token = self.login()
        status, result = self.req("POST", "/api/admin/grants/revoke",
                                  {"grantId": "G-SEED"}, token=token)
        self.assertEqual(200, status, result)
        self.assertEqual([("ADMIN_GRANT_REVOKE", {"grantId": "G-SEED"})], FRAMES)
        self.assertEqual("G-SEED", result["revoked"])

    def test_08_lost_server_connection_ends_the_session(self):
        global SERVER_DOWN
        token = self.login()
        SERVER_DOWN = True
        try:
            status, _ = self.req("POST", "/api/admin/grants/revoke",
                                 {"grantId": "G-SEED"}, token=token)
            self.assertEqual(400, status)
        finally:
            SERVER_DOWN = False
        self.assertEqual(401, self.req("GET", "/api/admin/overview", token=token)[0])

    def test_09_audit_filters_and_scrub(self):
        token = self.login()
        status, result = self.req("GET", "/api/admin/audit",
                                  query="action=USER_LOGIN", token=token)
        self.assertEqual(200, status)
        self.assertEqual(["E-3", "E-1"], [e["id"] for e in result["events"]])
        for bad in ("limit=0", "limit=501", "limit=abc", "limit="):
            status, result = self.req("GET", "/api/admin/audit",
                                      query=bad, token=token)
            self.assertEqual(400, status, bad)
        clean = self.req("GET", "/api/admin/audit", query="action=USER_LOGIN",
                         token=token)[1]
        self.assertNotIn("hunter2", json.dumps(clean["events"]))
        self.assertIn("***", next(e for e in clean["events"] if e["id"] == "E-1")["payload_json"])

    def test_10_legacy_routes_404_and_safe_error(self):
        # Fleet endpoints now require admin auth (INF-06)
        self.assertEqual(401, self.req("GET", "/api/fleet/stats")[0])
        self.assertEqual(401, self.req("POST", "/api/fleet/start", {"count": 1})[0])
        self.assertEqual(401, self.req("POST", "/api/fleet/stop", {})[0])
        token = self.login()
        self.assertEqual(200, self.req("GET", "/api/fleet/stats", token=token)[0])
        self.assertEqual(404, self.req("GET", "/api/nope")[0])
        err = self.bridge.safe_error(ValueError(
            'bad password="%s" secret=abc123' % SECRET), secrets=(SECRET,))
        self.assertNotIn(SECRET, err)
        self.assertIn("***", err)

    def test_11_post_from_foreign_origin_is_refused(self):
        token = self.login()
        handler = InProcessHandler(self.bridge, headers={"Origin": "https://evil.example",
                                                         "Authorization": f"Bearer {token}"})
        self.assertEqual(403, handler.post("/api/fleet/stop", {})[0])
        for headers in ({"Origin": "http://localhost:5173", "Authorization": f"Bearer {token}"},
                        {"Authorization": f"Bearer {token}"}):
            handler = InProcessHandler(self.bridge, headers=headers)
            self.assertEqual(200, handler.post("/api/fleet/stop", {})[0], headers)

    def test_12_admin_logout_invalidates_token_and_closes_operator(self):
        token = self.login()
        self.assertGreaterEqual(len(token), 32)
        op = self.bridge._admin_sessions[token]["op"]
        status, result = self.req("POST", "/api/admin/logout", {}, token=token)
        self.assertEqual(200, status, result)
        self.assertTrue(result.get("loggedOut"))
        self.assertTrue(op.closed)
        self.assertEqual(401, self.req("GET", "/api/admin/overview", token=token)[0])

    def test_13_admin_session_cap_and_expired_reaping(self):
        old_max = self.bridge.MAX_ADMIN_SESSIONS
        self.bridge._admin_sessions.clear()
        self.bridge.MAX_ADMIN_SESSIONS = 2
        try:
            t1 = self.login()
            t2 = self.login()
            status, _ = self.req("POST", "/api/admin/login",
                                 {"username": "root", "password": "root-pass"})
            self.assertEqual(429, status)
            # Expire t1 and confirm reaping frees a slot
            op1 = self.bridge._admin_sessions[t1]["op"]
            self.bridge._admin_sessions[t1]["expiresAt"] = 0
            t3 = self.login()
            self.assertTrue(op1.closed)
            self.assertNotIn(t1, self.bridge._admin_sessions)
            self.assertIn(t2, self.bridge._admin_sessions)
            self.assertIn(t3, self.bridge._admin_sessions)
        finally:
            self.bridge._admin_sessions.clear()
            self.bridge.MAX_ADMIN_SESSIONS = old_max

    def test_14_non_loopback_bind_refused_without_tls_or_opt_in(self):
        self.bridge._validate_bind_config("127.0.0.1")
        self.bridge._validate_bind_config("localhost")
        self.bridge._validate_bind_config("::1")
        with self.assertRaises(RuntimeError):
            self.bridge._validate_bind_config("0.0.0.0")
        self.bridge._validate_bind_config("0.0.0.0", tls_cert="/tmp/c.pem", tls_key="/tmp/k.pem")
        self.bridge._validate_bind_config("0.0.0.0", allow_insecure_lan=True)


if __name__ == "__main__":
    unittest.main(verbosity=2)
