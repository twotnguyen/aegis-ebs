// Unit tests for the dashboard's pure logic (node --test).
// Run: npm test  — no DOM, no network, no Java modules involved.

import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import * as THREE from 'three';

import { makeMockSnapshot, makeMockDelta, applyDelta, deriveSeverity } from '../src/data.js';
import { build as buildStatusViz } from '../src/three/statusViz.js';
import { build as buildSafety } from '../src/three/safety.js';
import { build as buildCamera } from '../src/three/camera.js';
import { build as buildEnvironment } from '../src/three/environment.js';
import { build as buildLighting, applyRenderer as applyLightingRenderer, SKY } from '../src/three/lighting.js';
import { build as buildUi } from '../src/three/ui.js';
import { STATUS_COLORS } from '../src/three/config.js';
import { getLang, setLang, t } from '../src/i18n.js';
import {
  makeEvent,
  createEventStore,
  eventsFromDelta,
  makeMockIncident,
  EVENT_KINDS,
} from '../src/events.js';
import { applyEventToState, createReplay } from '../src/replay.js';
import { createChaosEngine, formatChaosCommandStatus } from '../src/chaos.js';
import { createFunnelTracker } from '../src/funnel.js';
import { createMetricsHistory, toCSV, sparklineSVG } from '../src/reports.js';
import { isStatusSnapshot } from '../src/ws.js';
import {
  ZONE_LABELS,
  zoneLabelFor,
  alertCoversZone,
  isAlertPending,
  resolveZoneVisualState,
  createAdminSessionClient,
  classifyBridgeError,
  buildAdminGrantPayload,
  shouldPollRollCall,
  classifyRollCallStatus,
  ROLLCALL_POLL_MS,
  isRollCallTerminalError,
  resetAdminStateForAccountChange,
  pickTemplateTexts,
  buildSosEscalation,
  formatRoomColumn,
  computeTargetFps,
  computePixelRatio,
  readEcoGpuPref,
  writeEcoGpuPref,
  createOperatorSessionClient,
  extractHealthBadges,
  formatAuditChainStatus,
  buildAdminDevicesUrl,
  formatAdminDevicesSummary,
  buildPostIncidentReportUrl,
  postIncidentReportFilename,
  fetchPostIncidentReport,
  presentPostIncidentBlob,
  classifySosSource,
  parseWallboardFromSearch,
  buildWallboardUrl,
  resolveWebClientUrls,
  buildWebClientMagicLink,
  buildAdminCreateUserPayload,
  buildAdminUpdateRolePayload,
  buildAdminResetPasswordPayload,
  buildAdminEnrollDevicePayload,
  buildAdminRotateDeviceSecretPayload,
  readPanelThemePref,
  writePanelThemePref,
  ADMIN_DB_RESET_MODES,
  HW_TEST_COMPONENTS,
  buildAdminDbResetPayload,
  buildDeviceHwTestPayload,
  classifyHwTestOutcome,
  formatHwTelemetryChips,
  isAllowedDashboardHost,
  resolveSafeBridgeUrl,
  resolveSafeWsUrl,
  AUDIT_TIME_PRESETS,
  AUDIT_INCIDENT_TYPES,
  AUDIT_SEVERITIES,
  OFFSITE_CHANNELS,
  computeDatePresetRange,
  buildAuditQueryParams,
  computeAuditSeverityCounts,
  fetchAdminAuditCsv,
  parseOffsiteList,
  buildOffsiteConfigPayload,
} from '../src/logic.js';
import { encodeQrMatrix, renderQrSvg } from '../src/qr.js';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// --- status/1 contract regression (data.js must stay intact) ------------------

test('deriveSeverity implements the normative rules', () => {
  assert.equal(deriveSeverity({ devicesTotal: 5, online: 0, received: 3, acknowledged: 3, failed: 0 }), 'offline');
  assert.equal(deriveSeverity({ devicesTotal: 5, online: 5, received: 10, acknowledged: 5, failed: 3 }), 'critical');
  assert.equal(deriveSeverity({ devicesTotal: 5, online: 4, received: 10, acknowledged: 10, failed: 0 }), 'warning');
  assert.equal(deriveSeverity({ devicesTotal: 5, online: 5, received: 10, acknowledged: 10, failed: 0 }), 'online');
});

test('applyDelta replaces sosReports wholesale and keeps them when absent', () => {
  const snap = { ...makeMockSnapshot(7), sosReports: [] };
  const report = { sosId: 's1', deviceCode: 'DEV-A-F05-A-02', floorNumber: 5, zoneCode: 'F05-A', at: '2026-12-18T14:00:00Z' };
  const withSos = applyDelta(snap, { version: 1, type: 'STATUS_DELTA', buildingId: snap.buildingId, sosReports: [report] });
  assert.deepEqual(withSos.sosReports, [report]);
  const kept = applyDelta(withSos, { version: 1, type: 'STATUS_DELTA', buildingId: snap.buildingId, metrics: { connected: 2 } });
  assert.deepEqual(kept.sosReports, [report]);
});

test('applyDelta replaces facilityReports wholesale and keeps them when absent', () => {
  const snap = { ...makeMockSnapshot(7), facilityReports: [] };
  const report = {
    reportId: 'f1', reportType: 'FACILITY', status: 'OPEN', category: 'NET_OUTAGE',
    deviceCode: 'DEV-A-F05-B-01', floorNumber: 5, zoneCode: 'F05-B',
    affectedFloor: 6, affectedZone: 'F06-A', affectedAsset: 'PC-06-03',
    note: 'Mất mạng LAN', at: '2026-12-28T08:00:00Z',
  };
  const withFac = applyDelta(snap, { version: 1, type: 'STATUS_DELTA', buildingId: snap.buildingId, facilityReports: [report] });
  assert.deepEqual(withFac.facilityReports, [report]);
  const kept = applyDelta(withFac, { version: 1, type: 'STATUS_DELTA', buildingId: snap.buildingId, metrics: { connected: 3 } });
  assert.deepEqual(kept.facilityReports, [report]);
});

test('applyDelta merges partial zones, recomputes severity, replaces alerts', () => {
  const snap = makeMockSnapshot(42);
  const zone = snap.floors[0].zones[0];
  const delta = {
    version: 1,
    type: 'STATUS_DELTA',
    buildingId: snap.buildingId,
    ts: '2026-11-21T10:00:02Z',
    floors: [{ floorNumber: 1, zones: [{ zoneCode: zone.zoneCode, online: 0 }] }],
    activeAlerts: [],
    metrics: { connected: 1 },
  };
  const next = applyDelta(snap, delta);
  const merged = next.floors[0].zones[0];
  assert.equal(merged.online, 0);
  assert.equal(merged.severity, 'offline');
  assert.equal(merged.received, zone.received); // absent fields kept
  assert.deepEqual(next.activeAlerts, []);
  assert.equal(next.metrics.connected, 1);
  assert.equal(next.metrics.p50, snap.metrics.p50); // field-wise merge
  assert.equal(applyDelta(snap, { ...delta, buildingId: 'OTHER' }), snap);
});

test('human ACK delta updates userAcknowledged without changing receipt count', () => {
  const snap = makeMockSnapshot(42);
  const zone = snap.floors[0].zones[0];
  const delta = {
    type: 'STATUS_DELTA',
    floors: [{ floorNumber: 1, zones: [{ zoneCode: zone.zoneCode,
      acknowledged: zone.acknowledged, userAcknowledged: 3 }] }],
  };
  const merged = applyDelta(snap, delta).floors[0].zones[0];
  assert.equal(merged.userAcknowledged, 3);
  assert.equal(merged.acknowledged, zone.acknowledged);
});

// --- events ---------------------------------------------------------------------

test('event store assigns seq, caps size, notifies subscribers', () => {
  const store = createEventStore({ limit: 3 });
  const seen = [];
  store.subscribe((e) => seen.push(e));
  for (let i = 0; i < 5; i++) {
    store.append(makeEvent({ incidentId: 'INC-X', eventKind: 'ACK_RECEIVED', payload: { count: i } }));
  }
  assert.equal(store.size, 3);
  assert.equal(store.all[0].seq, 3);
  assert.equal(store.all[2].seq, 5);
  assert.equal(seen.length, 5);
  assert.equal(store.append({ type: 'STATUS_DELTA' }), null); // only INCIDENT_EVENT
});

test('eventsFromDelta derives delivery/ack/failure/alert events', () => {
  const prev = makeMockSnapshot(42);
  const next = structuredClone(prev);
  const z = next.floors[6].zones[2]; // F07-C (critical showcase zone)
  z.received += 4;
  z.acknowledged += 2;
  z.failed += 1;
  z.severity = deriveSeverity(z);
  next.ts = '2026-11-21T10:00:04Z';
  next.activeAlerts = [{ alertId: 'AL-NEW', severity: 'warning', floorNumber: 1, zoneCode: 'F01-A', message: 'm', ts: next.ts }];

  const events = eventsFromDelta(prev, next);
  const kinds = events.map((e) => e.eventKind);
  assert.ok(kinds.includes('DELIVERY_SENT'));
  assert.ok(kinds.includes('ACK_RECEIVED'));
  assert.ok(kinds.includes('RETRY_SCHEDULED'));
  assert.ok(kinds.includes('DELIVERY_FAILED'));
  assert.ok(kinds.includes('ALERT_PUBLISHED'));
  const failed = events.find((e) => e.eventKind === 'DELIVERY_FAILED');
  assert.equal(failed.payload.count, 1);
  assert.equal(failed.payload.zoneCode, 'F07-C');
  assert.deepEqual(failed.payload.counters, {
    online: z.online, received: z.received, acknowledged: z.acknowledged, failed: z.failed,
  });
  const retries = events.find((e) => e.eventKind === 'RETRY_SCHEDULED');
  assert.equal(retries.payload.count, 3); // EBSP: 3 retries per failed delivery
  for (const e of events) {
    assert.equal(e.type, 'INCIDENT_EVENT');
    assert.equal(e.version, 1);
    assert.equal(e.buildingId, prev.buildingId);
  }

  // alert removal ⇒ resolved transition + cancelled tombstone
  const cleared = structuredClone(next);
  cleared.activeAlerts = [];
  const closeEvents = eventsFromDelta(next, cleared);
  assert.ok(closeEvents.some((e) => e.eventKind === 'INCIDENT_TRANSITION' && e.payload.state === 'RESOLVED'));
  assert.ok(closeEvents.some((e) => e.eventKind === 'ALERT_CANCELLED'));
});

test('makeMockIncident is deterministic, monotonic and contract-shaped', () => {
  const a = makeMockIncident({ seed: 7, startTs: 1763700000000 });
  const b = makeMockIncident({ seed: 7, startTs: 1763700000000 });
  assert.deepEqual(a, b);
  assert.ok(a.length >= 15);
  let lastTs = 0;
  let lastAck = -1;
  let lastFailed = -1;
  let lastReceived = -1;
  for (const e of a) {
    assert.equal(e.type, 'INCIDENT_EVENT');
    assert.ok(EVENT_KINDS.includes(e.eventKind));
    const t = Date.parse(e.ts);
    assert.ok(t >= lastTs);
    lastTs = t;
    const c = e.payload.counters;
    assert.ok(c, 'every demo event carries replay counters');
    assert.ok(c.acknowledged >= lastAck, 'acknowledged monotonic');
    assert.ok(c.failed >= lastFailed, 'failed monotonic');
    assert.ok(c.received >= lastReceived, 'received monotonic');
    assert.ok(c.acknowledged <= c.received);
    lastAck = c.acknowledged;
    lastFailed = c.failed;
    lastReceived = c.received;
  }
  assert.equal(a[0].eventKind, 'INCIDENT_OPENED');
  assert.equal(a[a.length - 1].payload.state, 'CLOSED');
});

// --- replay ---------------------------------------------------------------------

test('applyEventToState patches zone counters without mutating input', () => {
  const base = makeMockSnapshot(42);
  const before = JSON.stringify(base);
  const evt = makeEvent({
    incidentId: 'INC-1',
    eventKind: 'DELIVERY_FAILED',
    payload: { zoneCode: 'F07-C', counters: { online: 9, received: 40, acknowledged: 18, failed: 12 } },
  });
  const next = applyEventToState(base, evt);
  const z = next.floors[6].zones[2];
  assert.equal(z.failed, 12);
  assert.equal(z.severity, 'critical');
  assert.equal(JSON.stringify(base), before);
  assert.equal(applyEventToState(base, makeEvent({ incidentId: 'I', eventKind: 'INCIDENT_TRANSITION', payload: { state: 'OPEN' } })), base);
});

test('replay controller: load/step/seek/stop are coherent', () => {
  const base = makeMockSnapshot(42);
  const events = makeMockIncident({ seed: 3, startTs: 1763700000000 });
  const paints = [];
  const replay = createReplay({ tickMs: 5 });
  replay.onPaint = (s, e) => paints.push([s, e]);
  replay.load(events, base);
  assert.equal(replay.index, -1);
  replay.stepForward();
  assert.equal(replay.index, 0);
  assert.equal(replay.state.floors[4].zones[1].zoneCode, 'F05-B');
  replay.seek(5);
  assert.equal(replay.index, 5);
  replay.stepBack();
  assert.equal(replay.index, 4);
  replay.stop();
  assert.equal(replay.index, -1);
  assert.equal(paints[paints.length - 1][0], null); // restore-live signal
});

test('replay play() advances to the end and fires onEnd', async () => {
  const base = makeMockSnapshot(42);
  const events = makeMockIncident({ seed: 3, startTs: 1763700000000 }).slice(0, 4);
  const replay = createReplay({ tickMs: 5 });
  let ended = false;
  replay.onEnd = () => { ended = true; };
  replay.load(events, base);
  replay.play();
  await sleep(120);
  assert.equal(replay.index, events.length - 1);
  assert.equal(replay.playing, false);
  assert.equal(ended, true);
});

// --- chaos ------------------------------------------------------------------------

function zoneDelta(prev, zoneCode, patch, metrics = {}) {
  const floor = prev.floors.find((f) => f.zones.some((z) => z.zoneCode === zoneCode));
  const z = floor.zones.find((x) => x.zoneCode === zoneCode);
  return {
    version: 1,
    type: 'STATUS_DELTA',
    buildingId: prev.buildingId,
    ts: '2026-11-21T10:00:02Z',
    floors: [{ floorNumber: floor.floorNumber, zones: [{ zoneCode, ...{ online: z.online, received: z.received, acknowledged: z.acknowledged, failed: z.failed, severity: z.severity }, ...patch }] }],
    metrics: { connected: prev.metrics.connected, p50: 40, p95: 180, p99: 350, retryCount: prev.metrics.retryCount, ...metrics },
  };
}

test('chaos DROP_ACK freezes acknowledged and fails deliveries after sustained unacked', () => {
  const prev = makeMockSnapshot(42);
  const z = prev.floors[0].zones[0];
  const chaos = createChaosEngine({ ackDelayMs: 5 });
  const emitted = [];
  const chaos2 = createChaosEngine({ emit: (e) => emitted.push(e), ackDelayMs: 5 });
  chaos2.command('DROP_ACK', { enabled: true });
  assert.equal(emitted.length, 1);
  assert.equal(emitted[0].eventKind, 'CHAOS_COMMAND');
  assert.equal(emitted[0].correlationId, chaos2.log[0].id);

  const d1 = zoneDelta(prev, z.zoneCode, { received: z.received + 5, acknowledged: z.acknowledged + 5 });
  const t1 = chaos2.transformDelta(prev, d1);
  const z1 = t1.floors[0].zones[0];
  assert.equal(z1.acknowledged, z.acknowledged); // ACK dropped
  assert.equal(z1.failed, z.failed); // streak 1: not yet failed

  const prev2 = applyDelta(prev, t1);
  const d2 = zoneDelta(prev2, z.zoneCode, { received: z.received + 10, acknowledged: z.acknowledged + 10 });
  const t2 = chaos2.transformDelta(prev2, d2);
  const z2 = t2.floors[0].zones[0];
  assert.equal(z2.acknowledged, prev2.floors[0].zones[0].acknowledged);
  assert.equal(z2.failed, z.failed + 1); // max retries exhausted
  assert.equal(t2.metrics.retryCount, d2.metrics.retryCount + 3);
  assert.equal(chaos.transformDelta(prev, d1), d1); // all-disabled ⇒ identity
});

test('chaos DELAY_ACK inflates percentiles; DISCONNECT drops devices; prev untouched', () => {
  const prev = makeMockSnapshot(42);
  const before = JSON.stringify(prev);
  const z = prev.floors[2].zones[0]; // F03-A
  const chaos = createChaosEngine({ ackDelayMs: 5 });
  chaos.command('DELAY_ACK', { enabled: true, ms: 500 });
  chaos.command('DISCONNECT', { enabled: true, pct: 20 });
  const d = zoneDelta(prev, z.zoneCode, {});
  const t = chaos.transformDelta(prev, d);
  assert.equal(t.metrics.p50, 240); // 40 + 0.4*500
  assert.equal(t.metrics.p95, 680); // 180 + 500
  assert.equal(t.metrics.p99, 1150); // 350 + 1.6*500
  const tz = t.floors[0].zones[0];
  assert.equal(tz.online, Math.floor(z.online * 0.8));
  assert.equal(tz.severity, deriveSeverity({ ...z, online: tz.online }));
  assert.equal(JSON.stringify(prev), before);
  chaos.allOff();
  assert.equal(chaos.anyEnabled, false);
});

test('chaos command log reaches acknowledged (mock COMMAND_RESULT)', async () => {
  const chaos = createChaosEngine({ ackDelayMs: 10 });
  const rec = chaos.command('DISCONNECT', { enabled: true, pct: 25 });
  assert.equal(rec.status, 'sent');
  await sleep(40);
  assert.equal(rec.status, 'acknowledged');
  assert.equal(chaos.state.disconnectPct, 25);
});

// --- funnel ---------------------------------------------------------------------

function funnelState({ received = 20, acknowledged = 20, failed = 0, alerts = true } = {}) {
  return {
    version: 1,
    type: 'STATUS_SNAPSHOT',
    buildingId: 'AEGIS-BLD-A',
    ts: '2026-11-21T10:00:00Z',
    floors: [{ floorNumber: 1, zones: [{ zoneCode: 'F01-A', devicesTotal: 10, online: 10, received, acknowledged, failed, severity: 'warning' }] }],
    activeAlerts: alerts ? [{ alertId: 'AL-F01-A', severity: 'warning', floorNumber: 1, zoneCode: 'F01-A', message: 'm', ts: '2026-11-21T10:00:00Z' }] : [],
    metrics: { connected: 10, p50: 40, p95: 180, p99: 350, retryCount: 0 },
  };
}

test('funnel tracks increments since alert opened and clamps to targeted', () => {
  const tracker = createFunnelTracker();
  const s1 = funnelState();
  tracker.update(s1);
  const s2 = funnelState({ received: 25, acknowledged: 23, failed: 1 });
  tracker.update(s2);
  const f = tracker.funnelFor('AL-F01-A', s2);
  assert.equal(f.targeted, 10);
  assert.equal(f.received, 5);
  assert.equal(f.acknowledged, 3);
  assert.equal(f.failed, 1);
  assert.equal(f.pending, 5);
  assert.equal(f.unacked, 1);
  assert.ok(Math.abs(f.ackRate - 0.6) < 1e-9);

  const s3 = funnelState({ received: 100, acknowledged: 90, failed: 5 });
  tracker.update(s3);
  const g = tracker.funnelFor('AL-F01-A', s3);
  assert.equal(g.received, 10); // clamped to targeted
  assert.equal(g.acknowledged, 10); // clamped to received
  assert.equal(g.failed, 0); // clamped to received − acknowledged
  assert.ok(g.acknowledged + g.failed <= g.received);

  tracker.update(funnelState({ alerts: false }));
  const closed = tracker.funnelFor('AL-F01-A', funnelState({ alerts: false }));
  assert.equal(closed.active, false);
  assert.ok(closed.closedTs);
  assert.equal(tracker.all(s3)[0].alertId, 'AL-F01-A');
});

// --- reports ----------------------------------------------------------------------

test('metrics history computes window stats; CSV escapes; sparkline renders', () => {
  const h = createMetricsHistory({ limit: 3 });
  for (const [i, p95] of [100, 200, 300, 400].entries()) {
    h.sample({ ts: `2026-11-21T10:00:0${i}Z`, metrics: { connected: 10, p50: 40, p95, p99: 350, retryCount: i } });
  }
  assert.equal(h.samples.length, 3); // capped
  const s = h.stats();
  assert.equal(s.metrics.p95.min, 200);
  assert.equal(s.metrics.p95.max, 400);
  assert.equal(s.metrics.p95.avg, 300);
  assert.equal(s.metrics.p95.current, 400);
  assert.equal(s.from, '2026-11-21T10:00:01Z');

  const csv = toCSV([{ a: 'x,y', b: 'say "hi"', c: null }], [{ key: 'a' }, { key: 'b' }, { key: 'c' }]);
  assert.equal(csv, 'a,b,c\r\n"x,y","say ""hi""",');
  assert.ok(sparklineSVG([1, 2, 3]).includes('<polyline'));
  assert.equal(sparklineSVG([]), '');
});

// --- mock feed coherence (chaos transform plugs into makeMockDelta output) --------

test('mock delta + chaos transform keeps the world coherent', () => {
  let rngState = 12345;
  const rng = () => {
    rngState = (rngState * 1103515245 + 12345) % 2147483648;
    return rngState / 2147483648;
  };
  const chaos = createChaosEngine({ ackDelayMs: 5 });
  chaos.command('DROP_ACK', { enabled: true });
  let state = makeMockSnapshot(42);
  for (let i = 0; i < 6; i++) {
    const delta = chaos.transformDelta(state, makeMockDelta(state, rng));
    assert.equal(delta.type, 'STATUS_DELTA');
    const next = applyDelta(state, delta);
    for (const f of next.floors) {
      for (const z of f.zones) {
        assert.ok(z.acknowledged <= z.received);
        assert.ok(z.online >= 0 && z.online <= z.devicesTotal);
        assert.equal(z.severity, deriveSeverity(z));
      }
    }
    state = next;
  }
});

test('LIVE requires a valid flat status/1 snapshot, not just an open socket', () => {
  assert.equal(isStatusSnapshot({ type: 'SERVER_HELLO' }), false);
  assert.equal(isStatusSnapshot({ type: 'STATUS_DELTA', floors: [] }), false);
  assert.equal(isStatusSnapshot({ type: 'STATUS_SNAPSHOT' }), false);
  assert.equal(isStatusSnapshot({ type: 'STATUS_SNAPSHOT', floors: [], activeAlerts: [], metrics: {} }), true);
});

// --- V-P0-3: 3D zone + activeAlerts visual resolution -------------------------

test('ZONE_LABELS covers all 40 rooms and zoneLabelFor prefers explicit label', () => {
  assert.equal(Object.keys(ZONE_LABELS).length, 40);
  assert.equal(zoneLabelFor('F05-A'), 'Phòng Kỹ thuật & Hành lang A');
  assert.equal(zoneLabelFor('F05-B'), 'Văn phòng Kinh doanh');
  assert.equal(zoneLabelFor('F10-C'), 'Trung tâm Dữ liệu (Server Room)');
  assert.equal(zoneLabelFor('F05-A', 'Custom Room'), 'Custom Room');
  assert.equal(zoneLabelFor('UNKNOWN'), '');
});

test('alertCoversZone handles building-wide, floor-wide, zone-specific and legacy fallback', () => {
  const f05a = { floorNumber: 5, zoneCode: 'F05-A' };
  const f05b = { floorNumber: 5, zoneCode: 'F05-B' };
  const f06a = { floorNumber: 6, zoneCode: 'F06-A' };

  const buildingWide = { scopeFloorNumber: 0, scopeZoneCode: '', floorNumber: 1, zoneCode: 'F01-A' };
  assert.equal(alertCoversZone(buildingWide, f05a), true);
  assert.equal(alertCoversZone(buildingWide, f06a), true);

  const floor5Wide = { scopeFloorNumber: 5, scopeZoneCode: '', floorNumber: 5, zoneCode: 'F05-A' };
  assert.equal(alertCoversZone(floor5Wide, f05a), true);
  assert.equal(alertCoversZone(floor5Wide, f05b), true);
  assert.equal(alertCoversZone(floor5Wide, f06a), false);

  const zoneOnly = { scopeFloorNumber: 5, scopeZoneCode: 'F05-A', floorNumber: 5, zoneCode: 'F05-A' };
  assert.equal(alertCoversZone(zoneOnly, f05a), true);
  assert.equal(alertCoversZone(zoneOnly, f05b), false);

  // Legacy / mock alert without scopeFloorNumber/scopeZoneCode falls back to floorNumber/zoneCode
  const legacy = { floorNumber: 5, zoneCode: 'F05-B' };
  assert.equal(alertCoversZone(legacy, f05b), true);
  assert.equal(alertCoversZone(legacy, f05a), false);

  // Works even when zone object omits floorNumber (parses F05-A)
  assert.equal(alertCoversZone(floor5Wide, { zoneCode: 'F05-B' }), true);
});

test('resolveZoneVisualState escalates online zone for CRITICAL/EMERGENCY/WARNING/INFO and calms on ALL_CLEAR or full ACK_USER', () => {
  const onlineZone = {
    floorNumber: 5, zoneCode: 'F05-A', devicesTotal: 2, online: 2,
    received: 2, acknowledged: 2, userAcknowledged: 0, failed: 0, severity: 'online',
  };

  // CRITICAL unconfirmed -> flashing red + 3D strobe + beacon even though ACK_RECEIVED == received
  const crit = {
    alertId: 'a1', severity: 'critical', priority: 'CRITICAL', category: 'FIRE',
    scopeFloorNumber: 5, scopeZoneCode: '', floorNumber: 5, zoneCode: 'F05-A',
    targeted: 2, userAcknowledged: 0, failed: 0, unacked: 0, message: 'FIRE',
  };
  const vCrit = resolveZoneVisualState(onlineZone, [crit]);
  assert.equal(vCrit.severity, 'critical');
  assert.equal(vCrit.pulse, true);
  assert.equal(vCrit.strobe, true);
  assert.equal(vCrit.beacon, true);
  assert.equal(vCrit.beaconSeverity, 'critical');

  // EMERGENCY with targeted === 0 still escalates to critical
  const emerg = { ...crit, alertId: 'a2', priority: 'EMERGENCY', targeted: 0, userAcknowledged: 0 };
  const vEmerg = resolveZoneVisualState(onlineZone, [emerg]);
  assert.equal(vEmerg.severity, 'critical');
  assert.equal(vEmerg.pulse, true);
  assert.equal(vEmerg.strobe, true);

  // WARNING unconfirmed -> yellow/amber + beacon
  const warn = { ...crit, alertId: 'a3', severity: 'warning', priority: 'WARNING', category: 'POWER_OUTAGE' };
  const vWarn = resolveZoneVisualState(onlineZone, [warn]);
  assert.equal(vWarn.severity, 'warning');
  assert.equal(vWarn.beacon, true);
  assert.equal(vWarn.beaconSeverity, 'warning');
  assert.equal(vWarn.pulse, false);

  // INFO (non-ALL_CLEAR) unconfirmed -> teal/blue info accent
  const info = { ...crit, alertId: 'a4', severity: 'warning', priority: 'INFO', category: 'MAINTENANCE' };
  const vInfo = resolveZoneVisualState(onlineZone, [info]);
  assert.equal(vInfo.severity, 'info');
  assert.equal(vInfo.beacon, true);
  assert.equal(vInfo.beaconSeverity, 'info');

  // ALL_CLEAR -> calm green even if userAcknowledged < targeted and severity === 'warning'
  const allClear = { ...crit, alertId: 'a5', severity: 'warning', priority: 'INFO', category: 'ALL_CLEAR', targeted: 2, userAcknowledged: 0 };
  const vClear = resolveZoneVisualState(onlineZone, [allClear]);
  assert.equal(vClear.severity, 'online');
  assert.equal(vClear.allClear, true);
  assert.equal(vClear.pulse, false);
  assert.equal(vClear.strobe, false);
  assert.equal(vClear.beacon, false);

  // Full ACK_USER (userAcknowledged >= targeted && failed === 0) -> returns to safe green
  const confirmed = { ...crit, userAcknowledged: 2, failed: 0 };
  assert.equal(isAlertPending(confirmed), false);
  const vDone = resolveZoneVisualState(onlineZone, [confirmed]);
  assert.equal(vDone.severity, 'online');
  assert.equal(vDone.pulse, false);
  assert.equal(vDone.strobe, false);
  assert.equal(vDone.beacon, false);

  // If failed > 0 even when userAcknowledged >= targeted -> remains pending/critical
  const withFailed = { ...crit, userAcknowledged: 2, failed: 1 };
  assert.equal(isAlertPending(withFailed), true);
  assert.equal(resolveZoneVisualState(onlineZone, [withFailed]).severity, 'critical');

  // Pending CRITICAL wins over ALL_CLEAR on same zone
  const vBoth = resolveZoneVisualState(onlineZone, [allClear, crit]);
  assert.equal(vBoth.severity, 'critical');
  assert.equal(vBoth.strobe, true);

  // Legacy/mock alert without targeted/userAcknowledged/priority still escalates
  const legacyCrit = { alertId: 'AL-F05-A', severity: 'critical', floorNumber: 5, zoneCode: 'F05-A', message: 'm' };
  assert.equal(resolveZoneVisualState(onlineZone, [legacyCrit]).severity, 'critical');
});

// --- V-P1-7: Admin single-flight login, 401 single retry, error classification ---

test('createAdminSessionClient coalesces 6 concurrent logins into 1 and handles 401 single retry cleanly', async () => {
  let loginCalls = 0;
  let dataCalls = 0;
  let failOnceWith401 = false;
  let always401 = false;

  const client = createAdminSessionClient({
    getCredentials: () => ({ username: 'admin', password: 'secret' }),
    fetchFn: async (path, body, headers) => {
      if (path === '/api/admin/login') {
        loginCalls += 1;
        await sleep(15);
        return { ok: true, token: `tok-${loginCalls}` };
      }
      dataCalls += 1;
      if (always401) {
        const err = new Error(`${path} → HTTP 401 · session expired`);
        err.status = 401;
        throw err;
      }
      if (failOnceWith401 && headers.Authorization === 'Bearer tok-1') {
        const err = new Error(`${path} → HTTP 401 · session expired`);
        err.status = 401;
        throw err;
      }
      return { ok: true, path, auth: headers.Authorization };
    },
  });

  // 6 concurrent requests with no token -> exactly 1 login call
  const r1 = await Promise.all([
    client.request('/api/admin/overview'),
    client.request('/api/fleet/stats'),
    client.request('/api/admin/users'),
    client.request('/api/admin/grants'),
    client.request('/api/admin/devices'),
    client.request('/api/admin/audit'),
  ]);
  assert.equal(loginCalls, 1);
  assert.equal(dataCalls, 6);
  assert.ok(r1.every((x) => x.auth === 'Bearer tok-1'));

  // 3 concurrent requests hit 401 on tok-1 -> exactly 1 re-login to tok-2 and all 3 succeed
  failOnceWith401 = true;
  const r2 = await Promise.all([
    client.request('/api/admin/users'),
    client.request('/api/admin/grants'),
    client.request('/api/admin/audit'),
  ]);
  assert.equal(loginCalls, 2);
  assert.ok(r2.every((x) => x.auth === 'Bearer tok-2'));

  // Persistent 401 retries at most 1 time (does not loop), clears token, classifies as HTTP 401 (not offline)
  always401 = true;
  await assert.rejects(
    () => client.request('/api/admin/overview'),
    (err) => err.status === 401 && classifyBridgeError(err).kind === 'http',
  );
  assert.equal(loginCalls, 3);
  assert.equal(client.getToken(), null);
});

test('classifyBridgeError never reports HTTP 400/403/409/429 as Bridge offline', () => {
  for (const status of [400, 401, 403, 409, 429, 500]) {
    const err = new Error(`/api/test → HTTP ${status} · detail`);
    err.status = status;
    err.detail = 'detail';
    const cls = classifyBridgeError(err);
    assert.equal(cls.kind, 'http');
    assert.equal(cls.status, status);
  }
  const netErr = new TypeError('Failed to fetch');
  assert.equal(classifyBridgeError(netErr).kind, 'offline');
  const abortErr = Object.assign(new Error('timeout'), { name: 'AbortError' });
  assert.equal(classifyBridgeError(abortErr).kind, 'timeout');
});

// --- V-P1-9 + P2: Admin Grant dropdown, Roll-Call polling/CANCELLED, Funnel ---

test('buildAdminGrantPayload supports whole-building and floorNumber/floorId resolution', () => {
  assert.deepEqual(
    buildAdminGrantPayload({ username: 'op1', buildingId: 'AEGIS-BLD-A', floorValue: '', floors: [] }),
    { username: 'op1', buildingId: 'AEGIS-BLD-A', scope: 'PUBLISH' },
  );
  assert.deepEqual(
    buildAdminGrantPayload({ username: 'op1', buildingId: 'AEGIS-BLD-A', floorValue: '5', floors: [] }),
    { username: 'op1', buildingId: 'AEGIS-BLD-A', scope: 'PUBLISH', floorNumber: 5 },
  );
  assert.deepEqual(
    buildAdminGrantPayload({
      username: 'op1', buildingId: 'AEGIS-BLD-A', floorValue: '5',
      floors: [{ floorNumber: 5, floorId: 'fl-uuid-5' }],
    }),
    { username: 'op1', buildingId: 'AEGIS-BLD-A', scope: 'PUBLISH', floorNumber: 5, floorId: 'fl-uuid-5' },
  );
});

test('shouldPollRollCall and classifyRollCallStatus handle tab switches, All-Clear, and CANCELLED cleanly', () => {
  assert.equal(shouldPollRollCall({ activeTab: 'operator', alertId: 'AL-1', alertState: 'ACTIVE', isAllClear: false }), true);
  assert.equal(shouldPollRollCall({ activeTab: 'twin', alertId: 'AL-1', alertState: 'ACTIVE', isAllClear: false }), false);
  assert.equal(shouldPollRollCall({ activeTab: 'operator', alertId: '', alertState: 'ACTIVE', isAllClear: false }), false);
  assert.equal(shouldPollRollCall({ activeTab: 'operator', alertId: 'AL-1', alertState: 'CANCELLED', isAllClear: false }), false);
  assert.equal(shouldPollRollCall({ activeTab: 'operator', alertId: 'AL-1', alertState: 'EXPIRED', isAllClear: false }), false);
  assert.equal(shouldPollRollCall({ activeTab: 'operator', alertId: 'AL-1', alertState: 'ACTIVE', isAllClear: true }), false);

  const cancelled = classifyRollCallStatus({
    ok: true, alertId: 'AL-1', state: 'CANCELLED', targeted: 2, received: 2, userAcked: 0, failed: 0,
    unconfirmed: [
      { deviceCode: 'DEV-1', zoneCode: 'F05-A', state: 'CANCELLED', received: true, attempts: 1 },
      { deviceCode: 'DEV-2', zoneCode: 'F05-B', state: 'CANCELLED', received: true, attempts: 1 },
    ],
  });
  assert.equal(cancelled.isCancelled, true);
  assert.equal(cancelled.shouldStopPolling, true);
  assert.equal(cancelled.unconfirmed.length, 0); // NEVER listed as unconfirmed
  assert.equal(cancelled.cancelledDevices.length, 2);

  const active = classifyRollCallStatus({
    ok: true, alertId: 'AL-2', state: 'ACTIVE', targeted: 2, received: 2, userAcked: 1, failed: 0,
    unconfirmed: [{ deviceCode: 'DEV-1', zoneCode: 'F05-A', state: 'ACK_RECEIVED', received: true, attempts: 1 }],
  });
  assert.equal(active.isCancelled, false);
  assert.equal(active.shouldStopPolling, false);
  assert.equal(active.unconfirmed.length, 1);
});

test('funnel uses exact server activeAlerts counts and prev-zone baseline so real alerts never drop to 0%', () => {
  const tracker = createFunnelTracker();
  const s0 = {
    version: 1, type: 'STATUS_SNAPSHOT', buildingId: 'AEGIS-BLD-A', ts: '2026-12-24T06:00:00Z',
    floors: [{ floorNumber: 5, zones: [{ zoneCode: 'F05-A', devicesTotal: 2, online: 2, received: 0, acknowledged: 0, userAcknowledged: 0, failed: 0, severity: 'online' }] }],
    activeAlerts: [],
    metrics: { connected: 2, p50: 10, p95: 20, p99: 30, retryCount: 0 },
  };
  tracker.update(s0);

  // Real server delta: alert arrives in the SAME frame that devices already sent ACK_RECEIVED
  const s1 = {
    ...s0, ts: '2026-12-24T06:00:01Z',
    floors: [{ floorNumber: 5, zones: [{ zoneCode: 'F05-A', devicesTotal: 2, online: 2, received: 2, acknowledged: 2, userAcknowledged: 1, failed: 0, severity: 'online' }] }],
    activeAlerts: [{
      alertId: 'AL-REAL-1', severity: 'critical', priority: 'CRITICAL', category: 'FIRE',
      scopeFloorNumber: 5, scopeZoneCode: 'F05-A', floorNumber: 5, zoneCode: 'F05-A',
      targeted: 2, userAcknowledged: 1, failed: 0, unacked: 0, message: 'FIRE', ts: '2026-12-24T06:00:01Z',
    }],
  };
  tracker.update(s1);
  const f1 = tracker.funnelFor('AL-REAL-1', s1);
  assert.equal(f1.targeted, 2);
  assert.equal(f1.received, 2);
  assert.equal(f1.acknowledged, 2);
  assert.equal(f1.userAcknowledged, 1);
  assert.equal(f1.failed, 0);
  assert.equal(f1.ackRate, 1);

  // After closing, funnel preserves exact counts (does not drop to 0%)
  const s2 = { ...s1, ts: '2026-12-24T06:00:10Z', activeAlerts: [] };
  tracker.update(s2);
  const f2 = tracker.funnelFor('AL-REAL-1', s2);
  assert.equal(f2.active, false);
  assert.equal(f2.acknowledged, 2);
  assert.equal(f2.ackRate, 1);

  // Legacy alert (no targeted field) appearing on delta after s0 uses s0 baseline, not s1 jumped counters
  const sLegacy = {
    ...s0, ts: '2026-12-24T06:00:02Z',
    floors: [{ floorNumber: 5, zones: [{ zoneCode: 'F05-A', devicesTotal: 2, online: 2, received: 2, acknowledged: 2, userAcknowledged: 0, failed: 0, severity: 'online' }] }],
    activeAlerts: [{ alertId: 'AL-LEG', severity: 'warning', floorNumber: 5, zoneCode: 'F05-A', message: 'm', ts: '2026-12-24T06:00:02Z' }],
  };
  const t2 = createFunnelTracker();
  t2.update(s0);
  t2.update(sLegacy);
  const fl = t2.funnelFor('AL-LEG', sLegacy);
  assert.equal(fl.received, 2);
  assert.equal(fl.acknowledged, 2);
  assert.equal(fl.ackRate, 1);
});

test('applyDelta preserves zoneLabel when present in delta', () => {
  const snap = makeMockSnapshot(42);
  const delta = {
    version: 1, type: 'STATUS_DELTA', buildingId: snap.buildingId, ts: '2026-12-24T06:00:00Z',
    floors: [{ floorNumber: 5, zones: [{ zoneCode: 'F05-B', zoneLabel: 'Văn phòng Kinh doanh' }] }],
  };
  const next = applyDelta(snap, delta);
  const z = next.floors[4].zones.find((x) => x.zoneCode === 'F05-B');
  assert.equal(z.zoneLabel, 'Văn phòng Kinh doanh');
});

test('statusViz + safety 3D modules turn online zone RED + beacon/strobe on active CRITICAL alert and GREEN on ACK_USER / ALL_CLEAR', () => {
  const root = new THREE.Group();
  const zoneMesh = new THREE.Mesh(
    new THREE.BoxGeometry(10, 0.2, 10),
    new THREE.MeshStandardMaterial({ color: 0xffffff }),
  );
  zoneMesh.userData = { floor: 4, zone: 0, zoneCode: 'F05-A' };
  root.add(zoneMesh);

  const viz = buildStatusViz({ THREE, root });
  const safety = buildSafety({ THREE, root });
  // Headless ui.build() must stay Node-safe and expose selectZone/clearSelection
  const ui = buildUi({ THREE, root });
  assert.equal(typeof ui.selectZone, 'function');
  assert.equal(typeof ui.clearSelection, 'function');

  const mkStatus = (activeAlerts, userAcknowledged = 0) => ({
    version: 1, type: 'STATUS_SNAPSHOT', buildingId: 'AEGIS-BLD-A', ts: '2026-12-24T06:00:00Z',
    floors: [{
      floorNumber: 5,
      zones: [{
        zoneCode: 'F05-A', zoneLabel: 'Phòng Kỹ thuật & Hành lang A',
        devicesTotal: 2, online: 2, received: 2, acknowledged: 2, userAcknowledged, failed: 0, severity: 'online',
      }],
    }],
    activeAlerts,
    metrics: { connected: 2, p50: 10, p95: 20, p99: 30, retryCount: 0 },
  });

  // 1. Active CRITICAL fire on floor 5 (ACK_RECEIVED done, ACK_USER pending 0/2) -> RED + beacon + strobe
  const sCrit = mkStatus([{
    alertId: 'AL-FIRE', severity: 'critical', priority: 'CRITICAL', category: 'FIRE',
    scopeFloorNumber: 5, scopeZoneCode: '', floorNumber: 5, zoneCode: 'F05-A',
    targeted: 2, userAcknowledged: 0, failed: 0, unacked: 0, message: 'FIRE', ts: '2026-12-24T06:00:00Z',
  }]);
  viz.setStatus(sCrit);
  assert.equal(zoneMesh.material.color.getHex(), STATUS_COLORS.critical);
  assert.equal(viz.getStats().critical, 1);
  assert.equal(viz.getStats().beacons, 1);
  // Safety strobe dome for F05-A must keep its own strobe material and flash bright (> 1.0)
  const strobeF05A = safety.group.getObjectByName('strobe-F05-A');
  assert.ok(strobeF05A);
  let maxStrobe = 0;
  for (let i = 0; i < 12; i++) {
    safety.update(sCrit, 0.05);
    maxStrobe = Math.max(maxStrobe, strobeF05A.material.emissiveIntensity);
  }
  assert.ok(maxStrobe >= 3.0, `expected F05-A strobe to flash bright, got ${maxStrobe}`);

  // 2. All users press ACK_USER (2/2, failed=0) -> returns to GREEN, beacon OFF, strobe calm
  const sDone = mkStatus([{
    alertId: 'AL-FIRE', severity: 'critical', priority: 'CRITICAL', category: 'FIRE',
    scopeFloorNumber: 5, scopeZoneCode: '', floorNumber: 5, zoneCode: 'F05-A',
    targeted: 2, userAcknowledged: 2, failed: 0, unacked: 0, message: 'FIRE', ts: '2026-12-24T06:00:05Z',
  }], 2);
  viz.setStatus(sDone);
  safety.update(sDone, 0.05);
  assert.equal(zoneMesh.material.color.getHex(), STATUS_COLORS.online);
  assert.equal(viz.getStats().critical, 0);
  assert.equal(viz.getStats().beacons, 0);
  assert.ok(strobeF05A.material.emissiveIntensity <= 0.35);

  // 3. ALL_CLEAR -> calm GREEN, beacon OFF even with userAcknowledged=0
  const sClear = mkStatus([{
    alertId: 'AL-CLEAR', severity: 'warning', priority: 'INFO', category: 'ALL_CLEAR',
    scopeFloorNumber: 5, scopeZoneCode: '', floorNumber: 5, zoneCode: 'F05-A',
    targeted: 2, userAcknowledged: 0, failed: 0, unacked: 0, message: 'ALL CLEAR', ts: '2026-12-24T06:00:10Z',
  }]);
  viz.setStatus(sClear);
  assert.equal(zoneMesh.material.color.getHex(), STATUS_COLORS.online);
  assert.equal(viz.getStats().beacons, 0);

  // 4. INFO (non-ALL_CLEAR) -> teal/blue info accent + beacon ON
  const sInfo = mkStatus([{
    alertId: 'AL-INFO', severity: 'warning', priority: 'INFO', category: 'MAINTENANCE',
    scopeFloorNumber: 5, scopeZoneCode: 'F05-A', floorNumber: 5, zoneCode: 'F05-A',
    targeted: 2, userAcknowledged: 0, failed: 0, unacked: 0, message: 'INFO', ts: '2026-12-24T06:00:15Z',
  }]);
  viz.setStatus(sInfo);
  assert.equal(zoneMesh.material.color.getHex(), STATUS_COLORS.info);
  assert.equal(viz.getStats().beacons, 1);

  viz.dispose();
  safety.dispose();
  ui.dispose();
});

// --- micro-fix #3/#4: funnel received, roll-call poll cadence, admin state reset ---

test('funnel exact path reads server received and falls back to targeted - unacked - failed', () => {
  const zone = { zoneCode: 'F03-A', devicesTotal: 4, online: 2, received: 2, acknowledged: 2, userAcknowledged: 0, failed: 1, severity: 'critical' };
  const base = {
    version: 1, type: 'STATUS_SNAPSHOT', buildingId: 'AEGIS-BLD-A', ts: '2026-12-24T07:00:00Z',
    floors: [{ floorNumber: 3, zones: [zone] }],
    metrics: { connected: 2, p50: 10, p95: 20, p99: 30, retryCount: 0 },
  };
  // No `received` from server: 4 targeted, 1 FAILED, 1 still unacked (offline) -> 2 received, not 100%.
  const tracker = createFunnelTracker();
  const s1 = { ...base, activeAlerts: [{ alertId: 'AL-OFF', severity: 'critical', floorNumber: 3, zoneCode: 'F03-A', targeted: 4, failed: 1, unacked: 1, userAcknowledged: 0, message: 'm', ts: base.ts }] };
  tracker.update(s1);
  const f = tracker.funnelFor('AL-OFF', s1);
  assert.equal(f.targeted, 4);
  assert.equal(f.received, 2);
  assert.equal(f.reachRate, 0.5);
  assert.equal(f.pending, 2);
  assert.ok(f.acknowledged <= f.received);

  // Server-provided `received` wins (clamped to targeted).
  const t2 = createFunnelTracker();
  const s2 = { ...base, activeAlerts: [{ alertId: 'AL-RCV', severity: 'critical', floorNumber: 3, zoneCode: 'F03-A', targeted: 4, received: 3, acknowledged: 3, failed: 1, unacked: 0, userAcknowledged: 1, message: 'm', ts: base.ts }] };
  t2.update(s2);
  const g = t2.funnelFor('AL-RCV', s2);
  assert.equal(g.received, 3);
  assert.equal(g.reachRate, 0.75);

  // Degenerate counts never go negative.
  const t3 = createFunnelTracker();
  const s3 = { ...base, activeAlerts: [{ alertId: 'AL-NEG', severity: 'critical', floorNumber: 3, zoneCode: 'F03-A', targeted: 2, failed: 5, unacked: 5, message: 'm', ts: base.ts }] };
  t3.update(s3);
  assert.equal(t3.funnelFor('AL-NEG', s3).received, 0);
});

test('roll-call auto-poll runs every 5 s and stops on 401/403/404/429', () => {
  assert.equal(ROLLCALL_POLL_MS, 5000);
  for (const status of [401, 403, 404, 429]) assert.equal(isRollCallTerminalError({ status }), true, String(status));
  for (const status of [500, 502, undefined]) assert.equal(isRollCallTerminalError({ status }), false, String(status));
  assert.equal(isRollCallTerminalError(null), false);
});

test('account change wipes every cached admin view including devices/overview/fleet', () => {
  const st = {
    token: 'tok', loaded: true, overview: { users: 3 }, fleet: { online: 9 },
    users: [{ id: 1 }], grants: [{ id: 2 }], devices: [{ deviceCode: 'DEV-1' }], audit: [{ id: 3 }],
  };
  const out = resetAdminStateForAccountChange(st);
  assert.equal(out, st);
  assert.equal(st.token, null);
  assert.equal(st.loaded, false);
  assert.equal(st.overview, null);
  assert.equal(st.fleet, null);
  assert.deepEqual(st.users, []);
  assert.deepEqual(st.grants, []);
  assert.deepEqual(st.devices, []);
  assert.deepEqual(st.audit, []);
});

// --- Tier-1 polish TDD tests --------------------------------------------------

/** Minimal headless DOM shim so src/three/ui.js can be exercised in node --test. */
function withMockDom(fn) {
  const prev = {
    document: globalThis.document,
    window: globalThis.window,
    MutationObserver: globalThis.MutationObserver,
    ResizeObserver: globalThis.ResizeObserver,
    CustomEvent: globalThis.CustomEvent,
  };
  const byId = new Map();
  class MockNode {
    constructor(tag) {
      this.tagName = String(tag).toUpperCase();
      this.children = [];
      this.parentNode = null;
      this.attributes = new Map();
      this.dataset = {};
      this.style = { setProperty: () => {} };
      this.hidden = false;
      this.title = '';
      this.type = '';
      this.className = '';
      this.offsetWidth = 120;
      this.offsetHeight = 60;
      this._id = '';
      this._text = '';
      this._listeners = new Map();
    }
    get id() { return this._id; }
    set id(v) {
      if (this._id) byId.delete(this._id);
      this._id = String(v);
      if (this._id) byId.set(this._id, this);
    }
    get textContent() {
      if (this.children.length === 0) return this._text;
      return this.children.map((c) => c.textContent).join('');
    }
    set textContent(v) {
      this._text = String(v ?? '');
      this.children = [];
    }
    set innerHTML(v) {
      this.children = [];
      const child = new MockNode('svg');
      child._text = String(v ?? '');
      child.parentNode = this;
      this.children.push(child);
    }
    get firstChild() { return this.children[0] ?? null; }
    appendChild(child) {
      if (!child) return child;
      child.parentNode = this;
      this.children.push(child);
      return child;
    }
    append(...nodes) {
      for (const n of nodes) this.appendChild(n);
    }
    remove() {
      if (this._id && byId.get(this._id) === this) byId.delete(this._id);
      if (this.parentNode) {
        const idx = this.parentNode.children.indexOf(this);
        if (idx >= 0) this.parentNode.children.splice(idx, 1);
        this.parentNode = null;
      }
    }
    setAttribute(k, v) { this.attributes.set(k, String(v)); }
    getAttribute(k) { return this.attributes.get(k) ?? null; }
    addEventListener(ev, handler) {
      if (!this._listeners.has(ev)) this._listeners.set(ev, []);
      this._listeners.get(ev).push(handler);
    }
    removeEventListener(ev, handler) {
      const list = this._listeners.get(ev);
      if (!list) return;
      const i = list.indexOf(handler);
      if (i >= 0) list.splice(i, 1);
    }
    click() {
      for (const h of this._listeners.get('click') ?? []) h({ target: this, stopPropagation() {} });
    }
    getBoundingClientRect() { return { left: 0, top: 0, width: 120, height: 40 }; }
    queryAll(pred, out = []) {
      if (pred(this)) out.push(this);
      for (const c of this.children) if (c instanceof MockNode) c.queryAll(pred, out);
      return out;
    }
  }
  const head = new MockNode('head');
  const body = new MockNode('body');
  body.dataset.tab = 'twin';
  const documentElement = new MockNode('html');
  documentElement.append(head, body);
  const winListeners = new Map();
  globalThis.document = {
    head,
    body,
    documentElement,
    createElement: (tag) => new MockNode(tag),
    createTextNode: (txt) => {
      const n = new MockNode('#text');
      n._text = String(txt ?? '');
      return n;
    },
    getElementById: (id) => byId.get(id) ?? null,
  };
  globalThis.window = {
    innerWidth: 1280,
    innerHeight: 800,
    addEventListener: (ev, h) => {
      if (!winListeners.has(ev)) winListeners.set(ev, []);
      winListeners.get(ev).push(h);
    },
    removeEventListener: (ev, h) => {
      const list = winListeners.get(ev);
      if (!list) return;
      const i = list.indexOf(h);
      if (i >= 0) list.splice(i, 1);
    },
    dispatchEvent: () => true,
  };
  globalThis.MutationObserver = class { observe() {} disconnect() {} };
  globalThis.ResizeObserver = undefined;
  globalThis.CustomEvent = class { constructor(type, init = {}) { this.type = type; this.detail = init.detail; } };
  try {
    return fn({ body, getById: (id) => byId.get(id) ?? null });
  } finally {
    globalThis.document = prev.document;
    globalThis.window = prev.window;
    globalThis.MutationObserver = prev.MutationObserver;
    globalThis.ResizeObserver = prev.ResizeObserver;
    globalThis.CustomEvent = prev.CustomEvent;
  }
}

test('T1-1: 3D HUD aria-pressed toggles Cutaway, Explode, Night independently and Overview resets all', () => {
  const prevLang = getLang();
  try {
    withMockDom(({ getById }) => {
      const root = new THREE.Group();
      const lighting = buildLighting({ THREE, root });
      const cam = buildCamera({ THREE, root });
      const ui = buildUi({
        THREE,
        root,
        helpers: {
          onViewChange: (view) => {
            if (view === 'night') lighting.setMode('night');
            else if (view === 'day' || view === 'overview') lighting.setMode('day');
          },
        },
      });
      ui.bindCamera(cam);

      const hud = getById('at3-hud');
      const viewBtn = (id) => hud.queryAll((n) => n.className === 'at3-view-btn' && n.dataset.view === id)[0];
      const floorBtn = (k) => hud.queryAll((n) => n.className === 'at3-floor-btn' && n.dataset.floor === String(k))[0];
      const pressed = (id) => viewBtn(id).getAttribute('aria-pressed');

      assert.equal(pressed('overview'), 'true');
      assert.equal(pressed('cutaway'), 'false');
      assert.equal(pressed('explode'), 'false');
      assert.equal(pressed('night'), 'false');

      // Toggle Cutaway ON -> OFF
      viewBtn('cutaway').click();
      assert.equal(cam.getState().cutaway, true);
      assert.equal(pressed('cutaway'), 'true');
      assert.equal(pressed('overview'), 'false');

      viewBtn('cutaway').click();
      assert.equal(cam.getState().cutaway, false);
      assert.equal(pressed('cutaway'), 'false');
      assert.equal(pressed('overview'), 'true');

      // Combine Cutaway + Explode simultaneously
      viewBtn('cutaway').click();
      viewBtn('explode').click();
      assert.equal(cam.getState().cutaway, true);
      assert.equal(cam.getState().explode, true);
      assert.equal(pressed('cutaway'), 'true');
      assert.equal(pressed('explode'), 'true');
      assert.equal(pressed('overview'), 'false');

      // Toggle Night ON -> OFF -> ON (must toggle lighting day <-> night too)
      viewBtn('night').click();
      assert.equal(pressed('night'), 'true');
      assert.equal(lighting.getMode(), 'night');
      assert.equal(pressed('cutaway'), 'true');
      assert.equal(pressed('explode'), 'true');

      viewBtn('night').click();
      assert.equal(pressed('night'), 'false');
      assert.equal(lighting.getMode(), 'day');

      viewBtn('night').click();
      floorBtn(4).click();
      assert.equal(floorBtn(4).getAttribute('aria-pressed'), 'true');

      // Click Overview: resets cutaway=false, explode=false, lighting='day', and syncs all HUD aria-pressed
      viewBtn('overview').click();
      assert.equal(cam.getState().cutaway, false);
      assert.equal(cam.getState().explode, false);
      assert.equal(lighting.getMode(), 'day');
      assert.equal(pressed('overview'), 'true');
      assert.equal(pressed('cutaway'), 'false');
      assert.equal(pressed('explode'), 'false');
      assert.equal(pressed('night'), 'false');
      assert.equal(floorBtn('all').getAttribute('aria-pressed'), 'true');
      assert.equal(floorBtn(4).getAttribute('aria-pressed'), 'false');

      ui.dispose();
      cam.dispose();
      lighting.dispose();
    });
  } finally {
    setLang(prevLang);
  }
});

test('T1-2: camera isolateFloor(5) -> showAll() preserves statusViz CRITICAL red color on floor 5', () => {
  const root = new THREE.Group();
  const sharedFloorMat = new THREE.MeshStandardMaterial({ color: 0xdddddd });
  const floor5Mesh = new THREE.Mesh(new THREE.BoxGeometry(10, 0.2, 10), sharedFloorMat);
  floor5Mesh.userData = { floor: 4, zone: 0, zoneCode: 'F05-A' };
  const floor6Mesh = new THREE.Mesh(new THREE.BoxGeometry(10, 0.2, 10), sharedFloorMat);
  floor6Mesh.userData = { floor: 5, zone: 0, zoneCode: 'F06-A' };
  root.add(floor5Mesh, floor6Mesh);

  // Build in main.js order: statusViz built before camera, camera scans BEFORE first setStatus() clones material
  const viz = buildStatusViz({ THREE, root });
  const cam = buildCamera({ THREE, root });

  const mkStatus = (activeAlerts) => ({
    version: 1, type: 'STATUS_SNAPSHOT', buildingId: 'AEGIS-BLD-A', ts: '2026-12-24T08:00:00Z',
    floors: [
      {
        floorNumber: 5,
        zones: [{
          zoneCode: 'F05-A', devicesTotal: 2, online: 2,
          received: 2, acknowledged: 2, userAcknowledged: 0, failed: 0, severity: 'online',
        }],
      },
      {
        floorNumber: 6,
        zones: [{
          zoneCode: 'F06-A', devicesTotal: 2, online: 2,
          received: 2, acknowledged: 2, userAcknowledged: 2, failed: 0, severity: 'online',
        }],
      },
    ],
    activeAlerts,
    metrics: { connected: 4, p50: 10, p95: 20, p99: 30, retryCount: 0 },
  });

  // Apply CRITICAL red to floor 5 (F05-A)
  const sCrit = mkStatus([{
    alertId: 'AL-F05-CRIT', severity: 'critical', priority: 'CRITICAL', category: 'FIRE',
    scopeFloorNumber: 5, scopeZoneCode: '', floorNumber: 5, zoneCode: 'F05-A',
    targeted: 2, userAcknowledged: 0, failed: 0, unacked: 0, message: 'FIRE FLOOR 5', ts: '2026-12-24T08:00:00Z',
  }]);
  viz.setStatus(sCrit);
  assert.equal(floor5Mesh.material.color.getHex(), STATUS_COLORS.critical);
  assert.equal(floor6Mesh.material.color.getHex(), STATUS_COLORS.online);

  // isolateFloor(5) ghosts floor 5 (0-based floor 4) -> showAll() MUST restore cloned CRITICAL red material
  cam.isolateFloor(5);
  assert.notEqual(floor5Mesh.material.opacity, 1); // ghosted while another floor is isolated
  cam.showAll();
  assert.equal(floor5Mesh.material.color.getHex(), STATUS_COLORS.critical, 'floor 5 must stay CRITICAL red after showAll()');
  assert.equal(floor6Mesh.material.color.getHex(), STATUS_COLORS.online, 'floor 6 must stay online green after showAll()');

  // Also verify isolating floor 4 (floor 5) -> showAll() keeps both colors intact
  cam.isolateFloor(4);
  cam.showAll();
  assert.equal(floor5Mesh.material.color.getHex(), STATUS_COLORS.critical);
  assert.equal(floor6Mesh.material.color.getHex(), STATUS_COLORS.online);

  // Live statusViz link must remain active: subsequent ALL_CLEAR must still repaint floor 5 green
  viz.setStatus(mkStatus([{
    alertId: 'AL-CLEAR', severity: 'warning', priority: 'INFO', category: 'ALL_CLEAR',
    scopeFloorNumber: 5, scopeZoneCode: '', floorNumber: 5, zoneCode: 'F05-A',
    targeted: 2, userAcknowledged: 0, failed: 0, unacked: 0, message: 'ALL CLEAR', ts: '2026-12-24T08:01:00Z',
  }]));
  assert.equal(floor5Mesh.material.color.getHex(), STATUS_COLORS.online);

  cam.dispose();
  viz.dispose();
  sharedFloorMat.dispose();
});

test('T1-3 & T1-4c: single 5-state legend with INFO #38bdf8 and localized 3D tooltip severity chips', () => {
  const prevLang = getLang();
  try {
    // Verify index.html no longer has the duplicate static legend panel
    const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
    assert.equal(html.includes('class="legend"'), false, 'duplicate static legend in index.html must be removed');

    withMockDom(({ getById }) => {
      setLang('vi');
      const root = new THREE.Group();
      const ui = buildUi({ THREE, root });
      const hud = getById('at3-hud');

      // Legend must contain all 5 states including INFO (#38bdf8)
      const items = hud.queryAll((n) => n.className === 'at3-legend-item');
      assert.equal(items.length, 5, 'HUD legend must list all 5 states');
      const swatches = items.map((it) => it.children[0].style.background);
      assert.ok(swatches.includes('#38bdf8'), 'HUD legend must include INFO #38bdf8 swatch');

      // INFO zone must be counted in the INFO bucket (not online)
      const statusWithInfo = {
        version: 1, type: 'STATUS_SNAPSHOT', buildingId: 'AEGIS-BLD-A', ts: '2026-12-24T08:00:00Z',
        floors: [{
          floorNumber: 5,
          zones: [
            { zoneCode: 'F05-A', devicesTotal: 2, online: 2, received: 2, acknowledged: 2, userAcknowledged: 0, failed: 0, severity: 'online' },
            { zoneCode: 'F05-B', devicesTotal: 2, online: 2, received: 2, acknowledged: 2, userAcknowledged: 2, failed: 0, severity: 'online' },
          ],
        }],
        activeAlerts: [{
          alertId: 'AL-INFO', severity: 'warning', priority: 'INFO', category: 'MAINTENANCE',
          scopeFloorNumber: 5, scopeZoneCode: 'F05-A', floorNumber: 5, zoneCode: 'F05-A',
          targeted: 2, userAcknowledged: 0, failed: 0, unacked: 0, message: 'Scheduled check', ts: '2026-12-24T08:00:00Z',
        }],
        metrics: { connected: 4, p50: 10, p95: 20, p99: 30, retryCount: 0 },
      };
      ui.setStatus(statusWithInfo);
      const infoItem = items.find((it) => it.children[0].style.background === '#38bdf8');
      assert.equal(infoItem.children[2].textContent, '1', 'INFO zone count should be 1');

      // Tooltip chip in VI mode must use translated Vietnamese (not raw English CRITICAL/INFO)
      ui.showTooltip(statusWithInfo.floors[0].zones[0], 100, 100, statusWithInfo.activeAlerts);
      const ttChip = hud.queryAll((n) => n.className === 'at3-tt-chip')[0];
      assert.equal(ttChip.textContent, t('sev.info'));
      assert.notEqual(ttChip.textContent, 'INFO');

      // Switch to EN: legend labels and tooltip chip switch cleanly
      setLang('en');
      ui.showTooltip(
        { zoneCode: 'F05-A', devicesTotal: 2, online: 2, received: 2, acknowledged: 0, userAcknowledged: 0, failed: 2, severity: 'critical' },
        100,
        100,
        [],
      );
      assert.equal(ttChip.textContent, t('sev.critical'));
      assert.equal(infoItem.children[1].textContent, t('legend.info'));

      ui.dispose();
    });
  } finally {
    setLang(prevLang);
  }
});

test('T1-4a & T1-4b: SOP templates and SOS escalation respect VI/EN with zero language leak', () => {
  const tpl = {
    code: 'FIRE_EVAC',
    priority: 'CRITICAL',
    category: 'FIRE',
    titleVi: 'Cháy — Sơ tán khẩn cấp',
    titleEn: 'Fire — Emergency Evacuation',
    bodyVi: 'Di chuyển theo cầu thang bộ.',
    bodyEn: 'Evacuate via the stairwell.',
  };
  assert.deepEqual(pickTemplateTexts(tpl, 'vi'), { title: 'Cháy — Sơ tán khẩn cấp', body: 'Di chuyển theo cầu thang bộ.' });
  assert.deepEqual(pickTemplateTexts(tpl, 'en'), { title: 'Fire — Emergency Evacuation', body: 'Evacuate via the stairwell.' });
  // Safe fallbacks when one language is missing
  assert.deepEqual(pickTemplateTexts({ code: 'X', titleVi: 'Chỉ có VI', bodyVi: 'Nội dung VI' }, 'en'), { title: 'Chỉ có VI', body: 'Nội dung VI' });
  assert.deepEqual(pickTemplateTexts({ code: 'X', titleEn: 'EN only', bodyEn: 'Body EN' }, 'vi'), { title: 'EN only', body: 'Body EN' });

  const prevLang = getLang();
  const viDiacritic = /[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]/i;
  try {
    const report = { deviceCode: 'DEV-F05-A-01', floorNumber: 5, zoneCode: 'F05-A', zoneLabel: 'Server Room', note: 'Smoke detected' };
    setLang('en');
    const enEsc = buildSosEscalation(report, t);
    assert.equal(viDiacritic.test(enEsc.title), false, `EN SOS title leaked VI: ${enEsc.title}`);
    assert.equal(viDiacritic.test(enEsc.instruction), false, `EN SOS instruction leaked VI: ${enEsc.instruction}`);
    assert.equal(viDiacritic.test(enEsc.log), false, `EN SOS log leaked VI: ${enEsc.log}`);
    assert.ok(enEsc.title.includes('F05-A'));
    assert.ok(enEsc.instruction.includes('Smoke detected'));

    const enNoNote = buildSosEscalation({ deviceCode: 'DEV-1', zoneCode: 'F01-A' }, t);
    assert.equal(viDiacritic.test(enNoNote.instruction), false);
    assert.ok(enNoNote.instruction.includes('DEV-1'));

    setLang('vi');
    const viEsc = buildSosEscalation(report, t);
    assert.ok(viDiacritic.test(viEsc.title), `VI SOS title should be Vietnamese: ${viEsc.title}`);
    assert.ok(viDiacritic.test(viEsc.instruction), `VI SOS instruction should be Vietnamese: ${viEsc.instruction}`);
    assert.ok(viDiacritic.test(viEsc.log), `VI SOS log should be Vietnamese: ${viEsc.log}`);

    // Verify panels.js re-renders #op-template options (including first option) on language switch
    const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');
    assert.ok(panelsSrc.includes('function opRenderTemplateOptions()'), 'panels.js must define opRenderTemplateOptions()');
    const subIdx = panelsSrc.lastIndexOf('subscribe(() => {');
    const subBlock = panelsSrc.slice(subIdx);
    assert.ok(subBlock.includes('opRenderTemplateOptions()'), 'language subscribe() must re-render #op-template options');
    assert.ok(panelsSrc.includes("first.setAttribute('data-i18n', 'operator.templateNone')"), 'first SOP option must be localized');
  } finally {
    setLang(prevLang);
  }
});

test('T1-5: ALL_CLEAR roll-call stops polling without listing unconfirmed devices, and formatRoomColumn deduplicates floor prefix', () => {
  // ALL_CLEAR state stops polling and never lists devices as unconfirmed
  assert.equal(shouldPollRollCall({ activeTab: 'operator', alertId: 'AL-CLR', alertState: 'ALL_CLEAR', isAllClear: false }), false);
  const allClear = classifyRollCallStatus({
    ok: true,
    state: 'ALL_CLEAR',
    allClear: true,
    alertId: 'AL-CLR',
    unconfirmed: [{ deviceCode: 'DEV-1', zoneCode: 'F05-A', state: 'ACK_RECEIVED' }],
  });
  assert.equal(allClear.isAllClear, true);
  assert.equal(allClear.shouldStopPolling, true);
  assert.deepEqual(allClear.unconfirmed, []);

  // formatRoomColumn avoids repeating F5 · F05-A · ...
  assert.equal(
    formatRoomColumn({ floorNumber: 5, zoneCode: 'F05-A', zoneLabel: 'Phòng Kỹ thuật & Hành lang A' }),
    'F05-A · Phòng Kỹ thuật & Hành lang A',
  );
  assert.equal(
    formatRoomColumn({ floorNumber: 5, zoneCode: 'F05-A' }),
    'F05-A · Phòng Kỹ thuật & Hành lang A',
  );
  assert.equal(formatRoomColumn({ floorNumber: 5, zoneCode: 'A' }), 'F5 · A');
  assert.equal(formatRoomColumn({ floorNumber: 5, zoneCode: 'A', zoneLabel: 'Lobby' }), 'F5 · A · Lobby');
  assert.equal(formatRoomColumn({ floorNumber: 5, zoneCode: '' }), 'F5');
  assert.equal(formatRoomColumn({}), '–');

  // Verify panels.js op-update sets rcAlertState = 'ACTIVE' before syncRollCallPolling and op-all-clear doesn't load allClearAlertId into roll-call
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');
  const updateBlock = panelsSrc.slice(panelsSrc.indexOf("$('op-update')"), panelsSrc.indexOf("$('op-all-clear')"));
  assert.ok(
    /rcAlertState\s*=\s*'ACTIVE'[\s\S]*syncRollCallPolling\(\)/.test(updateBlock),
    'op-update must set opState.rcAlertState = ACTIVE before syncRollCallPolling()',
  );
  const allClearBlock = panelsSrc.slice(panelsSrc.indexOf("$('op-all-clear')"), panelsSrc.indexOf("$('op-rollcall-btn')"));
  assert.equal(
    allClearBlock.includes('opRefreshRollCall(res.allClearAlertId)'),
    false,
    'op-all-clear must not load the new ALL_CLEAR alert into unconfirmed roll-call',
  );
});

// --- Tier-2 TDD tests: Eco GPU, Operator Bearer, Health Pills, Audit Chain ---

test('T2-1a: computeTargetFps and computePixelRatio enforce Eco GPU adaptive frame pacing deterministically', () => {
  // Hidden tab ALWAYS pauses rendering (0 FPS), regardless of Eco mode or activity
  assert.equal(computeTargetFps({ eco: true, hidden: true, panelOpen: false, activeAlerts: true, interacting: true }), 0);
  assert.equal(computeTargetFps({ eco: false, hidden: true, panelOpen: false, activeAlerts: true, interacting: true }), 0);

  // Eco GPU ON (default): 30 FPS active/alerts/replay, 10 FPS idle, 2 FPS when overlay panel covers scene
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: false, activeAlerts: false, interacting: false }), 10);
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: false, activeAlerts: true, interacting: false }), 30);
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: false, activeAlerts: 2, interacting: false }), 30);
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: false, activeAlerts: [{ alertId: 'A1' }], interacting: false }), 30);
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: false, activeAlerts: [], interacting: false }), 10);
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: false, activeAlerts: false, interacting: true }), 30);
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: false, activeAlerts: false, interacting: false, replaying: true }), 30);

  // Overlay panel covers 3D scene -> drop to 2 FPS even if alerts exist, unless replaying or interacting on canvas
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: true, activeAlerts: false, interacting: false }), 2);
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: true, activeAlerts: true, interacting: false }), 2);
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: true, activeAlerts: false, interacting: false, replaying: true }), 30);
  assert.equal(computeTargetFps({ eco: true, hidden: false, panelOpen: true, activeAlerts: false, interacting: true }), 30);

  // Eco GPU OFF: full 60 FPS whenever visible
  assert.equal(computeTargetFps({ eco: false, hidden: false, panelOpen: false, activeAlerts: false, interacting: false }), 60);
  assert.equal(computeTargetFps({ eco: false, hidden: false, panelOpen: true, activeAlerts: false, interacting: false }), 60);

  // Pixel ratio cap: 1.5 in Eco mode, 2 when Eco is OFF
  assert.equal(computePixelRatio(2, true), 1.5);
  assert.equal(computePixelRatio(3, true), 1.5);
  assert.equal(computePixelRatio(1, true), 1);
  assert.equal(computePixelRatio(2, false), 2);
  assert.equal(computePixelRatio(3, false), 2);
  assert.equal(computePixelRatio(1.25, false), 1.25);
  assert.equal(computePixelRatio(undefined, true), 1);
  assert.equal(computePixelRatio(0, false), 1);

  // Eco preference helper defaults to true and persists cleanly via storage
  const storeMap = new Map();
  const mockStorage = {
    getItem: (k) => (storeMap.has(k) ? storeMap.get(k) : null),
    setItem: (k, v) => storeMap.set(k, String(v)),
  };
  assert.equal(readEcoGpuPref(mockStorage), true);
  writeEcoGpuPref(false, mockStorage);
  assert.equal(readEcoGpuPref(mockStorage), false);
  writeEcoGpuPref(true, mockStorage);
  assert.equal(readEcoGpuPref(mockStorage), true);
  assert.equal(readEcoGpuPref(null), true);
});

test('T2-1b: 3D HUD exposes Eco GPU toggle button (aria-pressed=true by default) with VI/EN labels', () => {
  const prevLang = getLang();
  try {
    withMockDom(({ getById }) => {
      setLang('vi');
      const root = new THREE.Group();
      const seen = [];
      const ui = buildUi({
        THREE,
        root,
        helpers: {
          ecoGpu: true,
          onEcoChange: (val) => seen.push(val),
        },
      });
      const hud = getById('at3-hud');
      const ecoBtn = hud.queryAll((n) => n.dataset?.eco === 'toggle')[0];
      assert.ok(ecoBtn, '3D HUD must render an Eco GPU toggle button');
      assert.equal(ecoBtn.getAttribute('aria-pressed'), 'true');
      assert.equal(ui.getEcoMode(), true);
      assert.ok(ecoBtn.title.includes('30 FPS'));

      // Toggle OFF -> aria-pressed="false" and fires onEcoChange(false)
      ecoBtn.click();
      assert.equal(ecoBtn.getAttribute('aria-pressed'), 'false');
      assert.equal(ui.getEcoMode(), false);
      assert.deepEqual(seen, [false]);

      // Overview click must NOT silently reset Eco GPU back to true
      const overviewBtn = hud.queryAll((n) => n.dataset?.view === 'overview')[0];
      overviewBtn.click();
      assert.equal(ecoBtn.getAttribute('aria-pressed'), 'false');

      // Toggle back ON and switch language to EN
      ecoBtn.click();
      assert.equal(ecoBtn.getAttribute('aria-pressed'), 'true');
      assert.deepEqual(seen, [false, true]);
      setLang('en');
      assert.equal(ecoBtn.title, t('hud.ecoGpuTitleOn'));

      ui.dispose();
    });
  } finally {
    setLang(prevLang);
  }
});

test('T2-2: createOperatorSessionClient single-flight Bearer auth, strips password, handles 401 & logout, never uses localStorage', async () => {
  const prevStorage = globalThis.localStorage;
  let storageWrites = 0;
  globalThis.localStorage = {
    getItem: () => null,
    setItem: () => { storageWrites += 1; },
    removeItem: () => {},
  };
  try {
    let loginCalls = 0;
    let logoutCalls = 0;
    const calls = [];
    let failNextWith401 = false;

    const client = createOperatorSessionClient({
      getCredentials: () => ({ username: 'secops', password: 'secops-demo-secret' }),
      fetchFn: async (path, body, headers) => {
        calls.push({ path, body, headers });
        if (path === '/api/operator/login') {
          loginCalls += 1;
          await sleep(10);
          return { ok: true, token: `op-tok-${loginCalls}`, username: body.username, role: 'OPERATOR' };
        }
        if (path === '/api/operator/logout') {
          logoutCalls += 1;
          return { ok: true };
        }
        if (failNextWith401) {
          failNextWith401 = false;
          const err = new Error(`${path} → HTTP 401 · expired`);
          err.status = 401;
          throw err;
        }
        return { ok: true, path, auth: headers.Authorization };
      },
    });

    // 4 concurrent requests coalesce to ONE /api/operator/login, send Bearer header, never send password in body
    const res = await Promise.all([
      client.request('/api/publish', { floor: '5', zone: 'A', title: 'Fire' }),
      client.request('/api/alert-status', { alertId: 'AL-1' }),
      client.request('/api/fleet/start', { count: 10, silentFloor: 1 }),
      client.request('/api/update', { alertId: 'AL-1', title: 'Updated' }),
    ]);
    assert.equal(loginCalls, 1);
    assert.equal(storageWrites, 0, 'operatorToken must NEVER be persisted in localStorage');
    assert.equal(client.getToken(), 'op-tok-1');
    assert.deepEqual(client.getSession(), { username: 'secops', role: 'OPERATOR' });
    assert.ok(res.every((r) => r.auth === 'Bearer op-tok-1'));
    const actionCalls = calls.filter((c) => c.path !== '/api/operator/login');
    assert.equal(actionCalls.length, 4);
    for (const c of actionCalls) {
      assert.equal(c.headers.Authorization, 'Bearer op-tok-1');
      assert.equal(Object.hasOwn(c.body ?? {}, 'password'), false, `password leaked in body for ${c.path}`);
    }

    // Even if caller passed password in payload, Bearer path strips it
    await client.request('/api/cancel', { alertId: 'AL-1', password: 'should-be-stripped', reason: 'test' });
    const cancelCall = calls[calls.length - 1];
    assert.equal(cancelCall.headers.Authorization, 'Bearer op-tok-1');
    assert.equal(Object.hasOwn(cancelCall.body, 'password'), false);

    // 401 with retry: false (Roll-Call poll): clears token immediately, does NOT re-login, rejects 401
    failNextWith401 = true;
    await assert.rejects(
      () => client.request('/api/alert-status', { alertId: 'AL-1' }, { retry: false }),
      (err) => err.status === 401 && isRollCallTerminalError(err),
    );
    assert.equal(client.getToken(), null);
    assert.equal(loginCalls, 1);

    // Next interactive call acquires op-tok-2, and a 401 with default retry:true re-auths once cleanly
    await client.request('/api/all-clear', { alertId: 'AL-1', sendNotice: true });
    assert.equal(loginCalls, 2);
    assert.equal(client.getToken(), 'op-tok-2');

    failNextWith401 = true;
    const retried = await client.request('/api/fleet/stop', {});
    assert.equal(loginCalls, 3);
    assert.equal(retried.auth, 'Bearer op-tok-3');

    // Logout calls POST /api/operator/logout with Bearer token and clears token immediately
    await client.logout();
    assert.equal(logoutCalls, 1);
    assert.equal(client.getToken(), null);
    assert.equal(client.getSession(), null);
    const logoutCall = calls[calls.length - 1];
    assert.equal(logoutCall.path, '/api/operator/logout');
    assert.equal(logoutCall.headers.Authorization, 'Bearer op-tok-3');

    // Calling logout again when already cleared is a no-op (0 extra HTTP calls)
    await client.logout();
    assert.equal(logoutCalls, 1);

    // Legacy server fallback: if /api/operator/login returns 404, falls back to body credentials cleanly
    const legacyCalls = [];
    const legacyClient = createOperatorSessionClient({
      getCredentials: () => ({ username: 'admin', password: 'admin-demo-secret' }),
      fetchFn: async (path, body, headers) => {
        legacyCalls.push({ path, body, headers });
        if (path === '/api/operator/login') {
          const err = new Error('Not found');
          err.status = 404;
          throw err;
        }
        return { ok: true, alertId: 'AL-LEG' };
      },
    });
    const legRes = await legacyClient.request('/api/publish', { floor: '1', zone: 'A' });
    assert.equal(legRes.alertId, 'AL-LEG');
    assert.equal(legacyCalls[1].body.username, 'admin');
    assert.equal(legacyCalls[1].body.password, 'admin-demo-secret');
    assert.equal(legacyCalls[1].headers.Authorization, undefined);
  } finally {
    globalThis.localStorage = prevStorage;
  }
});

test('T2-3a: extractHealthBadges handles full Wave-2 health fields and gracefully hides missing legacy fields', () => {
  // Older server omits optional fields -> empty badge list (nothing broken or shown)
  assert.deepEqual(extractHealthBadges(null), []);
  assert.deepEqual(extractHealthBadges({ ok: true, status: 'UP' }), []);

  // Full Wave-2 health response
  const badges = extractHealthBadges({
    ok: true,
    haRole: 'PRIMARY',
    dbDialect: 'POSTGRESQL',
    wsTls: true,
    mtlsRequired: true,
    auditHeadHash: '0123456789abcdef9988776655',
  });
  assert.equal(badges.length, 5);
  assert.deepEqual(badges.map((b) => b.id), ['ha', 'db', 'wsTls', 'mtls', 'auditHead']);
  assert.equal(badges[0].tone, 'ok');
  assert.equal(badges[0].labelKey, 'health.ha.PRIMARY');
  assert.equal(badges[0].shortKey, 'health.haShort.PRIMARY');
  assert.equal(badges[1].tone, 'info');
  assert.equal(badges[1].labelKey, 'health.db.POSTGRESQL');
  assert.equal(badges[2].tone, 'ok');
  assert.equal(badges[2].labelKey, 'health.wsTlsOn');
  assert.equal(badges[3].tone, 'ok');
  assert.equal(badges[3].labelKey, 'health.mtlsOn');
  assert.equal(badges[4].vars.head, '0123456789ab');
  assert.equal(badges[4].fullTitle, '0123456789abcdef9988776655');
  assert.equal(badges[4].topBar, false);

  // Failover PROMOTED gets warn tone; STANDBY gets info; STANDALONE & SQLITE get muted
  const promoted = extractHealthBadges({ haRole: 'PROMOTED', dbDialect: 'SQLITE', wsTls: false, mtlsRequired: false });
  assert.equal(promoted.find((b) => b.id === 'ha').tone, 'warn');
  assert.equal(promoted.find((b) => b.id === 'db').tone, 'muted');
  assert.equal(promoted.find((b) => b.id === 'wsTls').tone, 'muted');
  assert.equal(promoted.find((b) => b.id === 'mtls').tone, 'muted');

  const standby = extractHealthBadges({ haRole: 'STANDBY' });
  assert.equal(standby[0].tone, 'info');
  const standalone = extractHealthBadges({ haRole: 'STANDALONE' });
  assert.equal(standalone[0].tone, 'muted');
});

test('T2-3b: formatAuditChainStatus renders localized green intact badge and red tamper alert banner', () => {
  const prevLang = getLang();
  try {
    const validRes = {
      ok: true,
      valid: true,
      totalRows: 42,
      chainedRows: 42,
      headHash: 'a1b2c3d4e5f67890fedcba0987654321',
    };
    setLang('vi');
    const viOk = formatAuditChainStatus(validRes, t);
    assert.equal(viOk.status, 'valid');
    assert.equal(viOk.kind, 'ok');
    assert.equal(viOk.headShort, 'a1b2c3d4e5f6');
    assert.ok(viOk.text.includes('Chuỗi toàn vẹn'));
    assert.ok(viOk.text.includes('42'));
    assert.ok(viOk.text.includes('a1b2c3d4e5f6'));

    setLang('en');
    const enOk = formatAuditChainStatus(validRes, t);
    assert.equal(enOk.status, 'valid');
    assert.ok(enOk.text.includes('Chain intact'));
    assert.ok(enOk.text.includes('42'));
    assert.ok(enOk.text.includes('a1b2c3d4e5f6'));

    // Partial legacy rows (totalRows > chainedRows) still valid and informative
    const legacyValid = formatAuditChainStatus({ ...validRes, totalRows: 50, chainedRows: 42 }, t);
    assert.equal(legacyValid.status, 'valid');
    assert.ok(legacyValid.text.includes('50'));
    assert.ok(legacyValid.text.includes('42'));

    // Tamper detected
    const brokenRes = {
      ok: true,
      valid: false,
      totalRows: 42,
      chainedRows: 42,
      headHash: 'deadbeef12345678',
      firstBrokenSeq: 17,
      firstBrokenId: 'aud-017',
      reason: 'entry_hash mismatch',
    };
    setLang('vi');
    const viBad = formatAuditChainStatus(brokenRes, t);
    assert.equal(viBad.status, 'tampered');
    assert.equal(viBad.kind, 'error');
    assert.ok(viBad.text.includes('PHÁT HIỆN GIẢ MẠO'));
    assert.ok(viBad.text.includes('#17'));
    assert.ok(viBad.text.includes('aud-017'));
    assert.ok(viBad.text.includes('entry_hash mismatch'));

    setLang('en');
    const enBad = formatAuditChainStatus(brokenRes, t);
    assert.equal(enBad.status, 'tampered');
    assert.equal(enBad.kind, 'error');
    assert.ok(enBad.text.includes('TAMPER DETECTED'));
    assert.ok(enBad.text.includes('#17'));
    assert.ok(enBad.text.includes('aud-017'));
    assert.ok(enBad.text.includes('entry_hash mismatch'));

    // Null/empty input -> unknown
    assert.equal(formatAuditChainStatus(null, t).status, 'unknown');
  } finally {
    setLang(prevLang);
  }
});

test('T2-4: panels.js & main.js structural wiring (Bearer-only operator actions, Eco GPU loop, Audit verify)', () => {
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');
  const mainSrc = readFileSync(fileURLToPath(new URL('../src/main.js', import.meta.url)), 'utf8');

  // Operator actions must NEVER spread ...opAuth() into JSON payloads (Bearer token carries auth)
  assert.equal(panelsSrc.includes('...opAuth()'), false, 'panels.js must not spread ...opAuth() into request bodies');
  for (const path of ['/api/publish', '/api/update', '/api/cancel', '/api/all-clear', '/api/alert-status', '/api/fleet/start', '/api/fleet/stop']) {
    assert.ok(panelsSrc.includes(`opRequest('${path}'`), `expected opRequest('${path}') in panels.js`);
  }
  assert.ok(panelsSrc.includes("auditVerify: '/api/admin/audit/verify'"), 'Admin audit verify endpoint must be wired');
  assert.ok(panelsSrc.includes('adminFetch(ADMIN_ENDPOINTS.auditVerify)'), 'Audit verify must use Admin Bearer token');

  // main.js must wire computeTargetFps & computePixelRatio into renderer loop
  assert.ok(mainSrc.includes('computeTargetFps('), 'main.js must use computeTargetFps in render loop');
  assert.ok(mainSrc.includes('computePixelRatio('), 'main.js must cap pixel ratio via computePixelRatio');
  assert.ok(mainSrc.includes('if (targetFps <= 0) return;'), 'main.js must skip rendering when document.hidden (0 FPS)');

  // P3-4: account switch calls adminClient.logout() and audit verify clears prior banner before fetch
  assert.ok(panelsSrc.includes("logout: '/api/admin/logout'"), 'ADMIN_ENDPOINTS must declare /api/admin/logout');
  assert.ok(panelsSrc.includes('adminClient.logout()'), 'account switch must call best-effort adminClient.logout()');
  const verifyStart = panelsSrc.indexOf('async function adminVerifyAuditChain()');
  const verifyEnd = panelsSrc.indexOf('async function adminLoadDevices()');
  const verifyBlock = panelsSrc.slice(verifyStart, verifyEnd);
  assert.ok(
    /adminState\.auditVerify\s*=\s*null[\s\S]*adminRenderAuditVerify\(\)[\s\S]*adminFetch\(ADMIN_ENDPOINTS\.auditVerify\)/.test(verifyBlock),
    'adminVerifyAuditChain must clear prior green integrity banner before fetching',
  );
});

test('P3-4: createAdminSessionClient.logout() sends best-effort POST /api/admin/logout and clears token cleanly', async () => {
  const calls = [];
  let failLogout = false;
  const client = createAdminSessionClient({
    getCredentials: () => ({ username: 'admin', password: 'secret' }),
    fetchFn: async (path, body, headers) => {
      calls.push({ path, body, headers });
      if (path === '/api/admin/login') {
        await sleep(5);
        return { ok: true, token: `adm-tok-${calls.length}` };
      }
      if (path === '/api/admin/logout') {
        if (failLogout) throw new TypeError('network down');
        return { ok: true };
      }
      return { ok: true, auth: headers.Authorization };
    },
  });

  // Logout before any login is a no-op (0 HTTP calls)
  assert.equal(await client.logout(), false);
  assert.equal(calls.length, 0);

  // Login then logout sends Bearer header to /api/admin/logout and clears token immediately
  await client.request('/api/admin/overview');
  const issued = client.getToken();
  assert.ok(issued);
  const logoutPromise = client.logout();
  assert.equal(client.getToken(), null, 'token must be cleared synchronously on logout');
  assert.equal(await logoutPromise, true);
  const last = calls[calls.length - 1];
  assert.equal(last.path, '/api/admin/logout');
  assert.equal(last.headers.Authorization, `Bearer ${issued}`);

  // Second logout is a no-op
  const before = calls.length;
  assert.equal(await client.logout(), false);
  assert.equal(calls.length, before);

  // Best-effort: network error during logout does not throw
  await client.request('/api/admin/overview');
  failLogout = true;
  assert.equal(await client.logout(), true);
  assert.equal(client.getToken(), null);
});

test('P10: index.html #admin-audit-action includes Tier-2 audit actions and has no bridge.quản trị typo', () => {
  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const selectMatch = html.match(/<select\s+id="admin-audit-action"[^>]*>([\s\S]*?)<\/select>/);
  assert.ok(selectMatch, 'expected <select id="admin-audit-action"> in index.html');
  const options = [...selectMatch[1].matchAll(/<option\s+value="([^"]+)"[^>]*>/g)].map((m) => m[1]);
  for (const action of ['HA_PROMOTED', 'RECOVERY', 'SESSION_TTL_EXPIRED']) {
    assert.ok(options.includes(action), `#admin-audit-action must include ${action}`);
  }
  assert.equal(html.includes('bridge.quản trị'), false, 'index.html must not contain bridge.quản trị typo');
});

// --- Polish Slice 1: Admin Devices search, truncation summary, Admin sign-out ---

test('Pol-1: buildAdminDevicesUrl encodes onlyEnabled, limit, query, and floor cleanly', () => {
  assert.equal(
    buildAdminDevicesUrl('/api/admin/devices', { onlyEnabled: true, limit: 200, query: '', floor: '' }),
    '/api/admin/devices?onlyEnabled=true&limit=200',
  );
  assert.equal(
    buildAdminDevicesUrl('/api/admin/devices', { onlyEnabled: false, limit: 200, query: 'DEV-WEB-QA-01', floor: '5' }),
    '/api/admin/devices?onlyEnabled=false&limit=200&query=DEV-WEB-QA-01&floor=5',
  );
  assert.equal(
    buildAdminDevicesUrl('/api/admin/devices', { onlyEnabled: true, limit: 200, query: '  F05-A  ', floor: 'ALL' }),
    '/api/admin/devices?onlyEnabled=true&limit=200&query=F05-A',
  );
});

test('Pol-1: formatAdminDevicesSummary reports exact N / M count and truncation hint in VI and EN', () => {
  const prevLang = getLang();
  try {
    setLang('vi');
    const truncVi = formatAdminDevicesSummary({ returnedCount: 200, totalCount: 482, truncated: true }, t);
    assert.equal(truncVi.isTruncated, true);
    assert.equal(truncVi.shown, 200);
    assert.equal(truncVi.total, 482);
    assert.ok(truncVi.text.includes('200 / 482'), `expected 200 / 482 in: ${truncVi.text}`);

    const fullVi = formatAdminDevicesSummary({ returnedCount: 1, totalCount: 1, truncated: false }, t);
    assert.equal(fullVi.isTruncated, false);
    assert.ok(fullVi.text.includes('1 / 1'), `expected 1 / 1 in: ${fullVi.text}`);

    setLang('en');
    const truncEn = formatAdminDevicesSummary({ returnedCount: 200, totalCount: 482, truncated: false }, t);
    assert.equal(truncEn.isTruncated, true); // shown < total implies truncated even if flag omitted
    assert.ok(truncEn.text.includes('Showing 200 / 482 devices'), `expected EN summary in: ${truncEn.text}`);

    // Legacy response without totalCount falls back cleanly to returnedCount
    const legacyEn = formatAdminDevicesSummary({ returnedCount: 12 }, t);
    assert.equal(legacyEn.isTruncated, false);
    assert.equal(legacyEn.total, 12);
    assert.ok(legacyEn.text.includes('12 / 12'));
  } finally {
    setLang(prevLang);
  }
});

test('Pol-2: createAdminSessionClient exposes hasToken() and notifies onSessionChange', async () => {
  const events = [];
  const client = createAdminSessionClient({
    getCredentials: () => ({ username: 'admin', password: 'secret' }),
    onSessionChange: (hasTok) => events.push(hasTok),
    fetchFn: async (path) => {
      if (path === '/api/admin/login') return { ok: true, token: 'tok-abc' };
      return { ok: true };
    },
  });
  assert.equal(client.hasToken(), false);
  await client.request('/api/admin/overview');
  assert.equal(client.hasToken(), true);
  assert.deepEqual(events, [true]);

  await client.logout();
  assert.equal(client.hasToken(), false);
  assert.deepEqual(events, [true, false]);

  // resetAdminStateForAccountChange also clears devicesTotal / devicesTruncated
  const st = {
    token: 't', loaded: true, overview: {}, fleet: {}, users: [1], grants: [1],
    devices: [1], devicesTotal: 482, devicesTruncated: true, audit: [1], auditVerify: {},
  };
  resetAdminStateForAccountChange(st);
  assert.equal(st.devicesTotal, 0);
  assert.equal(st.devicesTruncated, false);
});

test('Pol-1 & Pol-2: index.html and panels.js wire #admin-device-search, #admin-device-floor, #admin-devices-summary, and #admin-logout', () => {
  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');

  assert.ok(html.includes('id="admin-device-search"'), 'index.html must include #admin-device-search');
  assert.ok(html.includes('id="admin-device-floor"'), 'index.html must include #admin-device-floor');
  assert.ok(html.includes('id="admin-devices-summary"'), 'index.html must include #admin-devices-summary');
  assert.ok(html.includes('id="admin-logout"'), 'index.html must include #admin-logout');

  const floorSelect = html.match(/<select\s+id="admin-device-floor"[^>]*>([\s\S]*?)<\/select>/);
  assert.ok(floorSelect, 'expected <select id="admin-device-floor">');
  for (let n = 1; n <= 10; n += 1) {
    assert.ok(floorSelect[1].includes(`value="${n}"`), `#admin-device-floor must include floor ${n}`);
  }

  assert.ok(panelsSrc.includes('buildAdminDevicesUrl('), 'panels.js must build devices URL with query/floor params');
  assert.ok(panelsSrc.includes('formatAdminDevicesSummary('), 'panels.js must render truncation summary');
  assert.ok(panelsSrc.includes("$('admin-logout')"), 'panels.js must wire #admin-logout click handler');
  assert.ok(panelsSrc.includes('adminClient.hasToken()'), 'panels.js must check adminClient.hasToken()');
});

// --- Polish Slice 2: Favicon, zero Three.js deprecations, Night sky dome ---

test('Pol-3: index.html includes inline SVG favicon and src/ has zero THREE.Clock or PCFSoftShadowMap deprecations', () => {
  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  assert.match(
    html,
    /<link\s+rel="icon"\s+type="image\/svg\+xml"\s+href="data:image\/svg\+xml,[^"]+"/,
    'index.html must include an inline SVG <link rel="icon"> to prevent /favicon.ico 404',
  );

  const srcRoot = fileURLToPath(new URL('../src', import.meta.url));
  const files = [];
  const walk = (dir) => {
    for (const ent of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, ent.name);
      if (ent.isDirectory()) walk(full);
      else if (ent.isFile() && ent.name.endsWith('.js')) files.push(full);
    }
  };
  walk(srcRoot);

  for (const file of files) {
    const src = readFileSync(file, 'utf8');
    assert.equal(src.includes('THREE.Clock'), false, `deprecated THREE.Clock found in ${file}`);
    assert.equal(src.includes('PCFSoftShadowMap'), false, `removed PCFSoftShadowMap found in ${file}`);
  }

  const fakeRenderer = { shadowMap: { enabled: false, type: null }, toneMapping: null, toneMappingExposure: 1 };
  applyLightingRenderer(fakeRenderer);
  assert.equal(fakeRenderer.shadowMap.enabled, true);
  assert.equal(fakeRenderer.shadowMap.type, THREE.PCFShadowMap);
});

test('Pol-4e: switching lighting day <-> night cross-fades environment sky dome to dark night sky', () => {
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(SKY.day.background);
  scene.fog = new THREE.Fog(SKY.day.fog, 150, 470);
  const root = new THREE.Group();
  scene.add(root);

  const env = buildEnvironment({ THREE, root });
  const lighting = buildLighting({ THREE, root });
  const skyDome = env.group.getObjectByName('env-sky-dome');
  assert.ok(skyDome?.material?.uniforms?.topColor && skyDome?.material?.uniforms?.horizonColor, 'expected sky dome uniforms');

  // Day starts with bright daytime horizon
  assert.ok(skyDome.material.uniforms.horizonColor.value.b > 0.7, 'expected bright daytime horizonColor initially');

  // Switch to Night and advance cross-fade
  lighting.setMode('night');
  for (let i = 0; i < 40; i += 1) lighting.update(0.1);

  const nightTop = skyDome.material.uniforms.topColor.value;
  const nightHorizon = skyDome.material.uniforms.horizonColor.value;
  assert.ok(nightTop.r < 0.1 && nightTop.g < 0.1 && nightTop.b < 0.15, `expected dark night topColor, got ${nightTop.getHexString()}`);
  assert.ok(nightHorizon.r < 0.15 && nightHorizon.g < 0.2 && nightHorizon.b < 0.3, `expected dark night horizonColor (no pale band), got ${nightHorizon.getHexString()}`);

  // Switch back to Day and advance cross-fade
  lighting.setMode('day');
  for (let i = 0; i < 40; i += 1) lighting.update(0.1);
  assert.ok(skyDome.material.uniforms.horizonColor.value.b > 0.7, 'expected daytime horizonColor restored');

  lighting.dispose();
  env.dispose();
});

// --- Polish Slice 3: Chaos i18n formatting & CSS/layout guards ---

test('Pol-4f: formatChaosCommandStatus localizes sent and acknowledged OK (mock) cleanly in VI & EN', async () => {
  const prevLang = getLang();
  try {
    const chaos = createChaosEngine({ ackDelayMs: 5 });
    const rec = chaos.command('DROP_ACK', { enabled: true });

    setLang('vi');
    assert.equal(formatChaosCommandStatus(rec, t), t('chaos.status.sent'));
    setLang('en');
    assert.equal(formatChaosCommandStatus(rec, t), 'sent');

    await sleep(30);
    assert.equal(rec.status, 'acknowledged');

    setLang('vi');
    const viAck = formatChaosCommandStatus(rec, t);
    assert.equal(viAck.includes('acknowledged'), false, `VI chaos status leaked EN: ${viAck}`);
    assert.equal(viAck.includes('(mock)'), false, `VI chaos result leaked EN: ${viAck}`);
    assert.ok(viAck.includes(t('chaos.status.acknowledged')));
    assert.ok(viAck.includes(t('chaos.result.okMock')));

    setLang('en');
    assert.equal(formatChaosCommandStatus(rec, t), 'acknowledged · OK (mock)');
  } finally {
    setLang(prevLang);
  }
});

test('Pol-4a..4d: CSS & HTML apply day-mode glass contrast, Operator .panel-head wrap, and Audit table column fit', () => {
  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const css = readFileSync(fileURLToPath(new URL('../src/styles.css', import.meta.url)), 'utf8');
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');

  // Operator header uses dedicated .panel-head + .panel-head-pills so h2 never crushes into 4 lines
  assert.ok(html.includes('class="panel-head"'), 'index.html must wrap Operator/Admin header in .panel-head');
  assert.ok(html.includes('class="panel-head-pills"'), 'index.html must place header status pills in .panel-head-pills');
  assert.ok(css.includes('.panel-head-pills'), 'styles.css must style .panel-head-pills');

  // Day-mode glass contrast on .brand, #lang-toggle, and #hud-foot
  assert.match(css, /\.brand\s*\{[^}]*background:\s*rgba\(15,\s*23,\s*42,/);
  assert.match(css, /#lang-toggle\s*\{[^}]*background:\s*rgba\(15,\s*23,\s*42,/);
  assert.match(css, /#hud-foot\s*\{[^}]*background:\s*rgba\(15,\s*23,\s*42,/);

  // Audit table compact fixed layout prevents KẾT QUẢ column right-edge clipping
  assert.ok(css.includes('#admin-audit-table'), 'styles.css must tune #admin-audit-table column widths');
  assert.ok(panelsSrc.includes('formatChaosCommandStatus('), 'panels.js must localize chaos log status via formatChaosCommandStatus');
});

// --- Phase 3 TDD: Post-Incident Report export & Sensor SOS badges ------------

test('P3-1: buildPostIncidentReportUrl encodes alertId/format cleanly and never embeds credentials', () => {
  assert.equal(
    buildPostIncidentReportUrl('http://localhost:9445', 'AL-2026/05#1', 'html'),
    'http://localhost:9445/api/reports/post-incident?alertId=AL-2026%2F05%231&format=html',
  );
  assert.equal(
    buildPostIncidentReportUrl('http://127.0.0.1:9445///', 'AL-99', 'CSV'),
    'http://127.0.0.1:9445/api/reports/post-incident?alertId=AL-99&format=csv',
  );
  // Unknown format falls back safely to html; blank alertId returns null
  assert.equal(
    buildPostIncidentReportUrl('http://localhost:9445', 'AL-1', 'pdf'),
    'http://localhost:9445/api/reports/post-incident?alertId=AL-1&format=html',
  );
  assert.equal(buildPostIncidentReportUrl('http://localhost:9445', '   ', 'html'), null);
  assert.equal(buildPostIncidentReportUrl('http://localhost:9445', null, 'csv'), null);

  // Filenames sanitize unsafe characters cleanly
  assert.equal(postIncidentReportFilename('AL-2026/05:01', 'csv'), 'aegis-post-incident-AL-2026-05-01.csv');
  assert.equal(postIncidentReportFilename('AL-42', 'html'), 'aegis-post-incident-AL-42.html');
  assert.equal(postIncidentReportFilename('   ', 'csv'), 'aegis-post-incident-alert.csv');
});

test('P3-2: fetchPostIncidentReport sends Bearer Authorization header, preserves HTML/CSV blobs, and rejects missing alert/auth', async () => {
  const calls = [];

  // Missing alertId -> rejects cleanly without making any HTTP request
  await assert.rejects(
    () => fetchPostIncidentReport({
      bridgeBase: 'http://localhost:9445',
      alertId: '  ',
      format: 'html',
      token: 'tok-op',
      fetchFn: async (...args) => { calls.push(args); },
    }),
    (err) => err.code === 'NO_ALERT_ID',
  );
  assert.equal(calls.length, 0);

  // Missing Bearer token -> rejects cleanly with 401 NOT_AUTHENTICATED and zero HTTP calls
  await assert.rejects(
    () => fetchPostIncidentReport({
      bridgeBase: 'http://localhost:9445',
      alertId: 'AL-100',
      format: 'csv',
      token: '',
      fetchFn: async (...args) => { calls.push(args); },
    }),
    (err) => err.code === 'NOT_AUTHENTICATED' && err.status === 401,
  );
  assert.equal(calls.length, 0);

  // HTML fetch sends Authorization: Bearer and never puts token in URL
  const htmlRes = await fetchPostIncidentReport({
    bridgeBase: 'http://localhost:9445/',
    alertId: 'AL-100',
    format: 'html',
    token: 'secret-op-token-xyz',
    fetchFn: async (url, init) => {
      calls.push({ url, init });
      return {
        ok: true,
        status: 200,
        headers: new Headers({ 'Content-Type': 'text/html; charset=utf-8' }),
        blob: async () => new Blob(['<!doctype html><html><body>Report AL-100</body></html>'], { type: 'text/html' }),
      };
    },
  });
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, 'http://localhost:9445/api/reports/post-incident?alertId=AL-100&format=html');
  assert.equal(calls[0].url.includes('secret-op-token-xyz'), false, 'Bearer token must NEVER appear in URL');
  assert.equal(calls[0].init.method, 'GET');
  assert.equal(calls[0].init.headers.Authorization, 'Bearer secret-op-token-xyz');
  assert.equal(htmlRes.ok, true);
  assert.equal(htmlRes.format, 'html');
  assert.equal(htmlRes.mime, 'text/html;charset=utf-8');
  assert.equal(htmlRes.filename, 'aegis-post-incident-AL-100.html');
  assert.ok((await htmlRes.blob.text()).includes('Report AL-100'));

  // CSV fetch preserves UTF-8 BOM bytes and honors Content-Disposition filename when exposed
  const bomCsvBytes = new Uint8Array([0xef, 0xbb, 0xbf, ...Buffer.from('deviceCode,state\r\nDEV-1,ACK_USER\r\n', 'utf8')]);
  const csvRes = await fetchPostIncidentReport({
    bridgeBase: 'http://localhost:9445',
    alertId: 'AL-100',
    format: 'csv',
    token: 'adm-tok-9',
    fetchFn: async (url, init) => {
      calls.push({ url, init });
      return {
        ok: true,
        status: 200,
        headers: new Headers({
          'Content-Type': 'text/csv; charset=utf-8',
          'Content-Disposition': 'attachment; filename="post-incident-AL-100.csv"',
        }),
        blob: async () => new Blob([bomCsvBytes], { type: 'text/csv;charset=utf-8' }),
      };
    },
  });
  assert.equal(csvRes.format, 'csv');
  assert.equal(csvRes.filename, 'post-incident-AL-100.csv');
  const outBytes = new Uint8Array(await csvRes.blob.arrayBuffer());
  assert.deepEqual([...outBytes.slice(0, 3)], [0xef, 0xbb, 0xbf], 'UTF-8 BOM must be preserved');

  // HTTP 404 propagates status & detail cleanly
  await assert.rejects(
    () => fetchPostIncidentReport({
      bridgeBase: 'http://localhost:9445',
      alertId: 'AL-MISSING',
      format: 'html',
      token: 'tok-op',
      fetchFn: async () => ({
        ok: false,
        status: 404,
        text: async () => JSON.stringify({ ok: false, error: 'alert not found' }),
      }),
    }),
    (err) => err.status === 404 && err.detail === 'alert not found',
  );
});

test('P3-3 (APP-07): presentPostIncidentBlob downloads HTML & CSV safely without opening same-origin blob tabs', () => {
  const revoked = [];
  const createdUrls = [];
  const mockUrl = {
    createObjectURL: (blob) => {
      const u = `blob:aegis/${createdUrls.length + 1}:${blob.type}`;
      createdUrls.push(u);
      return u;
    },
    revokeObjectURL: (u) => revoked.push(u),
  };
  const immediateRevoke = (fn) => fn();

  const htmlBlob = new Blob(['<html><script>alert(1)</script></html>'], { type: 'text/html;charset=utf-8' });
  withMockDom(({ body }) => {
    let clicked = 0;
    let capturedDownload = '';
    const origCreate = document.createElement;
    document.createElement = (tag) => {
      const el = origCreate(tag);
      if (tag === 'a') {
        el.click = () => {
          clicked += 1;
          capturedDownload = el.download;
        };
      }
      return el;
    };

    // HTML -> NEVER calls window.open (prevents same-origin blob: XSS); downloads as isolated .html file
    const rHtml = presentPostIncidentBlob({
      blob: htmlBlob,
      format: 'html',
      filename: 'aegis-post-incident-AL-1.html',
      doc: document,
      win: { open: () => { throw new Error('HTML must not call window.open on a same-origin blob URL'); } },
      urlApi: mockUrl,
      scheduleRevoke: immediateRevoke,
    });
    assert.equal(rHtml.ok, true);
    assert.equal(rHtml.mode, 'download');
    assert.equal(clicked, 1);
    assert.equal(capturedDownload, 'aegis-post-incident-AL-1.html');
    assert.equal(body.children.length, 0);
    assert.equal(revoked.length, 1);

    // CSV -> anchor download with filename
    const csvBlob = new Blob(['a,b\r\n1,2\r\n'], { type: 'text/csv;charset=utf-8' });
    capturedDownload = '';
    const rCsv = presentPostIncidentBlob({
      blob: csvBlob,
      format: 'csv',
      filename: 'aegis-post-incident-AL-1.csv',
      doc: document,
      win: { open: () => { throw new Error('CSV must not call window.open'); } },
      urlApi: mockUrl,
      scheduleRevoke: immediateRevoke,
    });
    assert.equal(rCsv.ok, true);
    assert.equal(rCsv.mode, 'download');
    assert.equal(capturedDownload, 'aegis-post-incident-AL-1.csv');
  });
});

test('P3-4: classifySosSource identifies SENSOR_FIRE and SENSOR_GAS with exact VI/EN badges while preserving manual SOS', () => {
  const prevLang = getLang();
  try {
    const fire = classifySosSource({ deviceCode: 'ESP32-F05-A', kind: 'SENSOR_FIRE' });
    assert.equal(fire.isSensor, true);
    assert.equal(fire.kind, 'SENSOR_FIRE');
    assert.equal(fire.badgeKey, 'sos.badge.sensorFire');
    assert.equal(fire.badgeClass, 'sos-badge-fire');
    assert.equal(fire.suggestedCategory, 'FIRE');

    const gas = classifySosSource({ deviceCode: 'ESP32-F05-A', kind: 'sensor_gas' });
    assert.equal(gas.isSensor, true);
    assert.equal(gas.kind, 'SENSOR_GAS');
    assert.equal(gas.badgeKey, 'sos.badge.sensorGas');
    assert.equal(gas.badgeClass, 'sos-badge-gas');
    assert.equal(gas.suggestedCategory, 'GAS_LEAK');

    // Category fallback when kind is omitted
    const gasCat = classifySosSource({ deviceCode: 'ESP32-F05-A', category: 'SENSOR_GAS' });
    assert.equal(gasCat.isSensor, true);
    assert.equal(gasCat.kind, 'SENSOR_GAS');

    // Manual SOS or missing kind stays non-sensor
    const manual = classifySosSource({ deviceCode: 'DEV-F05-A-01', kind: 'SOS' });
    assert.equal(manual.isSensor, false);
    assert.equal(manual.badgeKey, null);
    assert.equal(manual.suggestedCategory, 'FIRE');
    assert.equal(classifySosSource({ deviceCode: 'DEV-F05-A-01' }).isSensor, false);
    assert.equal(classifySosSource(null).isSensor, false);

    // Exact bilingual badge text
    setLang('vi');
    assert.equal(t(fire.badgeKey), '🔥 Cảm biến lửa KY-026');
    assert.equal(t(gas.badgeKey), '💨 Cảm biến khí/khói MQ-2');
    setLang('en');
    assert.equal(t(fire.badgeKey), '🔥 Flame Sensor KY-026');
    assert.equal(t(gas.badgeKey), '💨 Gas/Smoke Sensor MQ-2');
  } finally {
    setLang(prevLang);
  }
});

test('P3-5: index.html, panels.js, main.js, and styles.css wire Post-Incident exports and Sensor SOS badges cleanly', () => {
  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');
  const mainSrc = readFileSync(fileURLToPath(new URL('../src/main.js', import.meta.url)), 'utf8');
  const css = readFileSync(fileURLToPath(new URL('../src/styles.css', import.meta.url)), 'utf8');

  assert.ok(html.includes('id="op-report-html"'), 'index.html must include #op-report-html button');
  assert.ok(html.includes('id="op-report-csv"'), 'index.html must include #op-report-csv button');
  assert.ok(html.includes('id="op-rc-feedback"'), 'index.html must include #op-rc-feedback element');

  assert.ok(panelsSrc.includes('fetchPostIncidentReport('), 'panels.js must use fetchPostIncidentReport');
  assert.ok(panelsSrc.includes('presentPostIncidentBlob('), 'panels.js must use presentPostIncidentBlob');
  assert.ok(panelsSrc.includes("$('op-report-html')"), 'panels.js must wire #op-report-html');
  assert.ok(panelsSrc.includes("$('op-report-csv')"), 'panels.js must wire #op-report-csv');
  assert.ok(panelsSrc.includes('classifySosSource('), 'panels.js must classify sensor SOS category on escalate');

  assert.ok(mainSrc.includes('classifySosSource('), 'main.js must classify SOS cards via classifySosSource');
  assert.ok(mainSrc.includes('sos-sensor-badge'), 'main.js must render .sos-sensor-badge for sensor SOS');
  assert.ok(mainSrc.includes('sos-escalate-btn'), 'main.js must preserve 1-click Escalate button');

  assert.ok(css.includes('.sos-sensor-badge'), 'styles.css must style .sos-sensor-badge');
  assert.ok(css.includes('.sos-badge-fire'), 'styles.css must style .sos-badge-fire');
  assert.ok(css.includes('.sos-badge-gas'), 'styles.css must style .sos-badge-gas');
  assert.ok(css.includes('.op-rc-feedback'), 'styles.css must style .op-rc-feedback');
});

test('Sensor Positive Alarm Sequence: applyDelta merges sensorPolicy & pendingSensorCountdowns and UI wires controls', () => {
  const base = {
    version: 1,
    type: 'STATUS_SNAPSHOT',
    buildingId: 'AEGIS-BLD-A',
    ts: '2026-12-28T16:00:00Z',
    floors: [],
    activeAlerts: [],
    sosReports: [],
    facilityReports: [],
    metrics: { connected: 1, p50: 10, p95: 20, p99: 30, retryCount: 0 },
    sensorPolicy: { mode: 'MANUAL', countdownSec: 10, fireScope: 'BUILDING', gasScope: 'FLOOR' },
    pendingSensorCountdowns: [],
  };
  const next = applyDelta(base, {
    version: 1,
    type: 'STATUS_DELTA',
    buildingId: 'AEGIS-BLD-A',
    ts: '2026-12-28T16:00:05Z',
    sensorPolicy: { mode: 'COUNTDOWN', countdownSec: 15, fireScope: 'BUILDING', gasScope: 'FLOOR' },
    pendingSensorCountdowns: [
      {
        reportId: 'rep-1',
        deviceCode: 'DEV-A-F05-A-02',
        category: 'SENSOR_FIRE',
        floorNumber: 5,
        zoneCode: 'F05-A',
        remainingSeconds: 10,
      },
    ],
  });
  assert.equal(next.sensorPolicy.mode, 'COUNTDOWN');
  assert.equal(next.sensorPolicy.countdownSec, 15);
  assert.equal(next.pendingSensorCountdowns.length, 1);
  assert.equal(next.pendingSensorCountdowns[0].reportId, 'rep-1');

  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');
  assert.ok(html.includes('id="sensor-countdown-bar"'));
  assert.ok(html.includes('id="op-sensor-mode"'));
  assert.ok(html.includes('id="op-sensor-apply"'));
  assert.ok(panelsSrc.includes('/api/sensor-policy'));
  assert.ok(panelsSrc.includes('/api/sensor-countdown/dismiss'));
  assert.ok(panelsSrc.includes('/api/sensor-countdown/fire'));
});

test('Wallboard read-only mode: parses URL params, preserves other query args, and wires UI/CSS cleanly', () => {
  assert.equal(parseWallboardFromSearch(''), false);
  assert.equal(parseWallboardFromSearch('?ws=ws://localhost:9444'), false);
  assert.equal(parseWallboardFromSearch('?mode=wallboard'), true);
  assert.equal(parseWallboardFromSearch('?ws=ws://localhost:9444&mode=WALLBOARD'), true);
  assert.equal(parseWallboardFromSearch('?wallboard=1'), true);
  assert.equal(parseWallboardFromSearch('?wallboard=true'), true);

  const onUrl = buildWallboardUrl('http://localhost:5173/?ws=ws://192.168.1.5:9444', true);
  assert.ok(onUrl.includes('mode=wallboard'));
  assert.ok(onUrl.includes('ws=ws%3A%2F%2F192.168.1.5%3A9444'));

  const offUrl = buildWallboardUrl(onUrl, false);
  assert.ok(!offUrl.includes('mode=wallboard'));
  assert.ok(offUrl.includes('ws=ws%3A%2F%2F192.168.1.5%3A9444'));

  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const css = readFileSync(fileURLToPath(new URL('../src/styles.css', import.meta.url)), 'utf8');
  const mainSrc = readFileSync(fileURLToPath(new URL('../src/main.js', import.meta.url)), 'utf8');

  assert.ok(html.includes('id="wallboard-toggle"'));
  assert.ok(html.includes('id="wallboard-badge"'));
  assert.ok(css.includes("body[data-wallboard='true'] #tabs"));
  assert.ok(css.includes("body[data-wallboard='true'] .sos-escalate-btn"));
  assert.ok(mainSrc.includes('parseWallboardFromSearch('));
  assert.ok(mainSrc.includes("ev.key === 'Escape'"));
});

// --- Offline ISO/IEC 18004 QR generator, Web Client LAN QR, & Admin Lifecycle ---

test('QR-1: encodeQrMatrix generates valid ISO/IEC 18004 finder, timing, dark module, format & version bits', () => {
  const shortUrl = 'http://192.168.1.10:9445/client';
  const qrShort = encodeQrMatrix(shortUrl);
  assert.ok(qrShort.version >= 2 && qrShort.version <= 10, `unexpected version ${qrShort.version}`);
  assert.equal(qrShort.size, 17 + 4 * qrShort.version);
  assert.equal(qrShort.modules.length, qrShort.size);
  for (const row of qrShort.modules) assert.equal(row.length, qrShort.size);

  const checkFinder = (m, top, left) => {
    for (let r = 0; r < 7; r += 1) {
      for (let c = 0; c < 7; c += 1) {
        const edge = r === 0 || r === 6 || c === 0 || c === 6;
        const inner = r >= 2 && r <= 4 && c >= 2 && c <= 4;
        assert.equal(m[top + r][left + c], edge || inner ? 1 : 0, `finder (${top + r},${left + c})`);
      }
    }
  };
  checkFinder(qrShort.modules, 0, 0);
  checkFinder(qrShort.modules, 0, qrShort.size - 7);
  checkFinder(qrShort.modules, qrShort.size - 7, 0);

  // Timing patterns along row 6 and col 6 between separators
  for (let i = 8; i < qrShort.size - 8; i += 1) {
    assert.equal(qrShort.modules[6][i], i % 2 === 0 ? 1 : 0, `horizontal timing at col ${i}`);
    assert.equal(qrShort.modules[i][6], i % 2 === 0 ? 1 : 0, `vertical timing at row ${i}`);
  }

  // Dark module at (4*version + 9, 8)
  assert.equal(qrShort.modules[4 * qrShort.version + 9][8], 1, 'dark module must be 1');

  // Format information consistency between top-left and split copies
  const readFormatTopLeft = (m) => {
    const coords = [
      [8, 0], [8, 1], [8, 2], [8, 3], [8, 4], [8, 5], [8, 7], [8, 8],
      [7, 8], [5, 8], [4, 8], [3, 8], [2, 8], [1, 8], [0, 8],
    ];
    return coords.reduce((acc, [r, c]) => (acc << 1) | (m[r][c] ? 1 : 0), 0);
  };
  const readFormatSplit = (m) => {
    const s = m.length;
    const coords = [
      [s - 1, 8], [s - 2, 8], [s - 3, 8], [s - 4, 8], [s - 5, 8], [s - 6, 8], [s - 7, 8],
      [8, s - 8], [8, s - 7], [8, s - 6], [8, s - 5], [8, s - 4], [8, s - 3], [8, s - 2], [8, s - 1],
    ];
    return coords.reduce((acc, [r, c]) => (acc << 1) | (m[r][c] ? 1 : 0), 0);
  };
  const fmtA = readFormatTopLeft(qrShort.modules);
  const fmtB = readFormatSplit(qrShort.modules);
  assert.equal(fmtA, fmtB, 'both format info copies must be identical');
  // Unmask BCH(15,5) format string with 0x5412 and verify zero remainder mod 0x537
  let unmaskedFmt = fmtA ^ 0x5412;
  let rem = unmaskedFmt;
  for (let i = 4; i >= 0; i -= 1) {
    if (rem & (1 << (i + 10))) rem ^= (0x537 << i);
  }
  assert.equal(rem, 0, 'format info must be a valid BCH(15,5) codeword');

  // Long Magic Link (>= 130 chars -> Version >= 7 with Golay version info blocks)
  const magicLink = 'http://192.168.100.25:9445/client#device=DEV-A-F05-A-15&secret=AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-AbCdEfGhIjKlMnOpQrStUvWxYz0123456789';
  const qrLong = encodeQrMatrix(magicLink);
  assert.ok(qrLong.version >= 7 && qrLong.version <= 10, `expected V7..V10 for long magic link, got V${qrLong.version}`);
  assert.equal(readFormatTopLeft(qrLong.modules), readFormatSplit(qrLong.modules));

  // Verify Golay BCH(18,6) version info blocks match in top-right and bottom-left
  const s = qrLong.size;
  let verTR = 0;
  let verBL = 0;
  for (let i = 17; i >= 0; i -= 1) {
    const a = Math.floor(i / 3);
    const b = s - 11 + (i % 3);
    verTR = (verTR << 1) | (qrLong.modules[a][b] ? 1 : 0);
    verBL = (verBL << 1) | (qrLong.modules[b][a] ? 1 : 0);
  }
  assert.equal(verTR, verBL, 'top-right and bottom-left version blocks must match');
  assert.equal(verTR >>> 12, qrLong.version, 'version info MSB must equal QR version');
  let vRem = verTR;
  for (let i = 5; i >= 0; i -= 1) {
    if (vRem & (1 << (i + 12))) vRem ^= (0x1f25 << i);
  }
  assert.equal(vRem, 0, 'version info must be a valid Golay BCH(18,6) codeword');
});

test('QR-2: renderQrSvg outputs pure offline SVG with quiet zone and rejects empty text', () => {
  const svg = renderQrSvg('http://192.168.1.5:9445/client', { label: 'Web Client <LAN>' });
  assert.ok(svg.startsWith('<svg '), 'must return an <svg> element');
  assert.ok(svg.includes('xmlns="http://www.w3.org/2000/svg"'));
  assert.ok(svg.includes('shape-rendering="crispEdges"'));
  assert.ok(svg.includes('aria-label="Web Client &lt;LAN&gt;"'), 'aria-label must be XML-escaped');
  assert.ok(svg.includes('<path d="M'), 'must draw dark modules via SVG path');
  assert.equal(/https?:\/\/(?!www\.w3\.org\/2000\/svg)/.test(svg), false, 'SVG must have zero external CDN references');

  const viewBoxMatch = /viewBox="0 0 (\d+) (\d+)"/.exec(svg);
  assert.ok(viewBoxMatch);
  const vb = Number(viewBoxMatch[1]);
  const qr = encodeQrMatrix('http://192.168.1.5:9445/client');
  assert.equal(vb, qr.size + 8, 'viewBox must include 4-module quiet zone on every side');

  assert.throws(() => encodeQrMatrix(''), /non-empty/i);
});

test('QR-3: independent ISO/IEC 18004 bitmap decoder verifies RS syndromes=0 and bit-exact payload across V1..V10', () => {
  // Minimal independent GF(256) evaluator + ISO/IEC 18004 zig-zag/de-interleave decoder
  const exp = new Uint8Array(512);
  const log = new Uint8Array(256);
  let x = 1;
  for (let i = 0; i < 255; i += 1) {
    exp[i] = x;
    log[x] = i;
    x = (x << 1) ^ (x & 0x80 ? 0x11d : 0);
  }
  for (let i = 255; i < 512; i += 1) exp[i] = exp[i - 255];
  const mul = (a, b) => (a && b ? exp[log[a] + log[b]] : 0);

  const ALIGN = [null, [], [6, 18], [6, 22], [6, 26], [6, 30], [6, 34], [6, 22, 38], [6, 24, 42], [6, 26, 46], [6, 28, 50]];
  const EC = {
    M: [null, [10, 1, 16, 0, 0], [16, 1, 28, 0, 0], [26, 1, 44, 0, 0], [18, 2, 32, 0, 0], [24, 2, 43, 0, 0], [16, 4, 27, 0, 0], [18, 4, 31, 0, 0], [22, 2, 38, 2, 39], [22, 3, 36, 2, 37], [26, 4, 43, 1, 44]],
    L: [null, [7, 1, 19, 0, 0], [10, 1, 34, 0, 0], [15, 1, 55, 0, 0], [20, 1, 80, 0, 0], [26, 1, 108, 0, 0], [18, 2, 68, 0, 0], [20, 2, 78, 0, 0], [24, 2, 97, 0, 0], [30, 2, 116, 0, 0], [18, 2, 68, 2, 69]],
  };
  const maskFn = [
    (r, c) => ((r + c) % 2) === 0,
    (r) => (r % 2) === 0,
    (_, c) => (c % 3) === 0,
    (r, c) => ((r + c) % 3) === 0,
    (r, c) => ((Math.floor(r / 2) + Math.floor(c / 3)) % 2) === 0,
    (r, c) => (((r * c) % 2) + ((r * c) % 3)) === 0,
    (r, c) => ((((r * c) % 2) + ((r * c) % 3)) % 2) === 0,
    (r, c) => ((((r + c) % 2) + ((r * c) % 3)) % 2) === 0,
  ];

  function decodeAndVerify(qr) {
    const { size, version, modules } = qr;
    // Decode format bits from top-left strip
    const coords = [[8, 0], [8, 1], [8, 2], [8, 3], [8, 4], [8, 5], [8, 7], [8, 8], [7, 8], [5, 8], [4, 8], [3, 8], [2, 8], [1, 8], [0, 8]];
    const fmt = coords.reduce((acc, [r, c]) => (acc << 1) | modules[r][c], 0) ^ 0x5412;
    const ecBits = (fmt >>> 13) & 0x3;
    const mask = (fmt >>> 10) & 0x7;
    const ecLevel = ecBits === 0b00 ? 'M' : ecBits === 0b01 ? 'L' : null;
    assert.ok(ecLevel, `unexpected EC bits ${ecBits}`);

    // Mark function modules independently
    const func = Array.from({ length: size }, () => new Uint8Array(size));
    const markBox = (r0, c0, h, w) => {
      for (let r = Math.max(0, r0); r < Math.min(size, r0 + h); r += 1) {
        for (let c = Math.max(0, c0); c < Math.min(size, c0 + w); c += 1) func[r][c] = 1;
      }
    };
    markBox(0, 0, 9, 9);
    markBox(0, size - 8, 9, 8);
    markBox(size - 8, 0, 8, 9);
    for (let i = 0; i < size; i += 1) { func[6][i] = 1; func[i][6] = 1; }
    for (const cr of ALIGN[version]) {
      for (const cc of ALIGN[version]) {
        if ((cr === 6 && cc === 6) || (cr === 6 && cc === size - 7) || (cr === size - 7 && cc === 6)) continue;
        markBox(cr - 2, cc - 2, 5, 5);
      }
    }
    if (version >= 7) {
      markBox(0, size - 11, 6, 3);
      markBox(size - 11, 0, 3, 6);
    }

    // Extract raw unmasked codeword bytes
    const rawBits = [];
    let up = true;
    for (let right = size - 1; right >= 1; right -= 2) {
      if (right === 6) right = 5;
      for (let step = 0; step < size; step += 1) {
        const r = up ? size - 1 - step : step;
        for (let dx = 0; dx < 2; dx += 1) {
          const c = right - dx;
          if (!func[r][c]) rawBits.push(modules[r][c] ^ (maskFn[mask](r, c) ? 1 : 0));
        }
      }
      up = !up;
    }
    const [ecLen, g1B, g1D, g2B, g2D] = EC[ecLevel][version];
    const totalCW = (g1B * g1D + g2B * g2D) + (g1B + g2B) * ecLen;
    const cw = new Uint8Array(totalCW);
    for (let i = 0; i < totalCW; i += 1) {
      let b = 0;
      for (let j = 0; j < 8; j += 1) b = (b << 1) | rawBits[i * 8 + j];
      cw[i] = b;
    }

    // De-interleave into blocks and check every Reed-Solomon syndrome == 0
    const blockCount = g1B + g2B;
    const dataLens = [...Array(g1B).fill(g1D), ...Array(g2B).fill(g2D)];
    const dataBlocks = dataLens.map((len) => new Uint8Array(len));
    const ecBlocks = Array.from({ length: blockCount }, () => new Uint8Array(ecLen));
    let ptr = 0;
    const maxD = Math.max(g1D, g2D);
    for (let i = 0; i < maxD; i += 1) {
      for (let b = 0; b < blockCount; b += 1) {
        if (i < dataLens[b]) dataBlocks[b][i] = cw[ptr++];
      }
    }
    for (let i = 0; i < ecLen; i += 1) {
      for (let b = 0; b < blockCount; b += 1) ecBlocks[b][i] = cw[ptr++];
    }
    for (let b = 0; b < blockCount; b += 1) {
      const full = Uint8Array.from([...dataBlocks[b], ...ecBlocks[b]]);
      for (let s = 0; s < ecLen; s += 1) {
        const root = exp[s];
        let evalVal = 0;
        for (let k = 0; k < full.length; k += 1) evalVal = mul(evalVal, root) ^ full[k];
        assert.equal(evalVal, 0, `V${version}-${ecLevel} block ${b} RS syndrome[${s}] must be 0`);
      }
    }

    // Reassemble byte-mode payload
    const allData = dataBlocks.flatMap((b) => [...b]);
    const bits = [];
    for (const byte of allData) {
      for (let j = 7; j >= 0; j -= 1) bits.push((byte >>> j) & 1);
    }
    let pos = 0;
    const readBits = (n) => {
      let v = 0;
      for (let i = 0; i < n; i += 1) v = (v << 1) | bits[pos++];
      return v;
    };
    assert.equal(readBits(4), 0b0100, 'must be byte mode');
    const len = readBits(version <= 9 ? 8 : 16);
    const out = new Uint8Array(len);
    for (let i = 0; i < len; i += 1) out[i] = readBits(8);
    return new TextDecoder().decode(out);
  }

  const samples = [
    'http://a:9445',                                                               // V1-M
    'http://192.168.1.42:9445/client',                                             // V3-M
    'http://192.168.1.42:9445/client#device=DEV-A-F05-A-15&secret=AbCdEfGhIjKlMnOpQrStUvWx', // V5/V6-M
    `http://192.168.100.25:9445/client#device=DEV-A-F10-D-99&secret=${'S'.repeat(90)}`,      // V8-M (2 block groups!)
    `http://192.168.100.25:9445/client#device=DEV-A-F10-D-99&secret=${'K'.repeat(135)}`,     // V10-M (16-bit count!)
    `http://192.168.100.25:9445/client#device=DEV-A-F10-D-99&secret=${'L'.repeat(185)}`,     // V10-L auto fallback!
  ];
  for (const payload of samples) {
    const qr = encodeQrMatrix(payload);
    assert.equal(decodeAndVerify(qr), payload, `round-trip decode failed for length=${payload.length}`);
  }
});

test('WebClient-1: resolveWebClientUrls and buildWebClientMagicLink produce clean LAN URLs and fragment links', () => {
  const fromHealth = resolveWebClientUrls(
    { lanUrls: ['http://127.0.0.1:9445/client', 'http://192.168.1.42:9445/client', 'http://192.168.1.42:9445/client'] },
    { bridgeBase: 'http://localhost:9445', locationHostname: 'localhost' },
  );
  assert.equal(fromHealth.primary, 'http://192.168.1.42:9445/client', 'must prefer non-loopback LAN URL');
  assert.deepEqual(fromHealth.urls, ['http://192.168.1.42:9445/client', 'http://127.0.0.1:9445/client']);

  const fallbackBridge = resolveWebClientUrls(null, { bridgeBase: 'http://10.0.0.9:9445/' });
  assert.equal(fallbackBridge.primary, 'http://10.0.0.9:9445/client');
  assert.deepEqual(fallbackBridge.urls, ['http://10.0.0.9:9445/client']);

  const fallbackHost = resolveWebClientUrls({}, { locationHostname: '192.168.43.1' });
  assert.equal(fallbackHost.primary, 'http://192.168.43.1:9445/client');

  const link = buildWebClientMagicLink('http://192.168.1.42:9445/client/', 'DEV-A-F05-A-15', 'Sec/ret+123=');
  assert.equal(link, 'http://192.168.1.42:9445/client#device=DEV-A-F05-A-15&secret=Sec%2Fret%2B123%3D');
  assert.equal(link.includes('?secret='), false, 'secret must NEVER be in query string');
  assert.equal(buildWebClientMagicLink('http://192.168.1.42:9445/client', 'DEV-1', ''), null);
  assert.equal(buildWebClientMagicLink('http://192.168.1.42:9445/client', '', 'secret1234'), null);
});

test('Admin-Lifecycle-1: buildAdminCreateUserPayload & buildAdminUpdateRolePayload enforce frozen backend contract', () => {
  // Invalid username / role / short password
  assert.equal(buildAdminCreateUserPayload({ username: 'ab', role: 'EMPLOYEE' }).ok, false);
  assert.equal(buildAdminCreateUserPayload({ username: 'bad user!', role: 'EMPLOYEE' }).ok, false);
  assert.equal(buildAdminCreateUserPayload({ username: 'dev01', role: 'DEVICE' }).ok, false);
  assert.equal(buildAdminCreateUserPayload({ username: 'op_01', role: 'SECURITY_OPERATOR', password: 'short' }).ok, false);

  // Blank password omits password field -> backend auto-generates 1-time secret
  const autoSecOps = buildAdminCreateUserPayload({
    username: 'secops.02',
    role: 'SECURITY_OPERATOR',
    password: '   ',
    autoGrant: true,
    buildingId: 'AEGIS-BLD-A',
  });
  assert.equal(autoSecOps.ok, true);
  assert.equal('password' in autoSecOps.payload, false);
  assert.deepEqual(autoSecOps.payload, {
    username: 'secops.02',
    role: 'SECURITY_OPERATOR',
    autoGrant: true,
    buildingId: 'AEGIS-BLD-A',
  });

  // FLOOR_MANAGER with autoGrant requires floorNumber (1..10) and attaches floorId if known
  assert.equal(
    buildAdminCreateUserPayload({ username: 'fm_05', role: 'FLOOR_MANAGER', autoGrant: true, floorNumber: '' }).ok,
    false,
  );
  const fmOk = buildAdminCreateUserPayload({
    username: 'fm_05',
    role: 'FLOOR_MANAGER',
    password: 'StrongPassword#2026',
    autoGrant: true,
    buildingId: 'AEGIS-BLD-A',
    floorNumber: '5',
    floors: [{ floorNumber: 5, floorId: 'FL-05' }],
  });
  assert.equal(fmOk.ok, true);
  assert.deepEqual(fmOk.payload, {
    username: 'fm_05',
    role: 'FLOOR_MANAGER',
    password: 'StrongPassword#2026',
    autoGrant: true,
    buildingId: 'AEGIS-BLD-A',
    floorNumber: 5,
    floorId: 'FL-05',
  });

  // SYSTEM_ADMIN / EMPLOYEE ignore autoGrant & floor
  const empOk = buildAdminCreateUserPayload({
    username: 'emp.10',
    role: 'EMPLOYEE',
    autoGrant: true,
    floorNumber: 3,
  });
  assert.equal(empOk.ok, true);
  assert.deepEqual(empOk.payload, { username: 'emp.10', role: 'EMPLOYEE' });

  // Update role builder
  assert.equal(buildAdminUpdateRolePayload({ username: '', role: 'EMPLOYEE' }).ok, false);
  assert.equal(buildAdminUpdateRolePayload({ username: 'op1', role: 'FLOOR_MANAGER', autoGrant: true }).ok, false);
  const roleUpd = buildAdminUpdateRolePayload({
    username: 'op1',
    role: 'FLOOR_MANAGER',
    autoGrant: true,
    buildingId: 'AEGIS-BLD-A',
    floorNumber: 7,
    floors: [{ floorNumber: 7, floorId: 'FL-07' }],
  });
  assert.equal(roleUpd.ok, true);
  assert.deepEqual(roleUpd.payload, {
    username: 'op1',
    role: 'FLOOR_MANAGER',
    autoGrant: true,
    buildingId: 'AEGIS-BLD-A',
    floorNumber: 7,
    floorId: 'FL-07',
  });
});

test('Admin-Lifecycle-2: reset password, enroll device (custom/auto secret), and rotate device secret payload builders', () => {
  // Reset password: blank omits password; <8 chars rejected; >=8 accepted
  const rpAuto = buildAdminResetPasswordPayload({ username: 'secops', password: '' });
  assert.equal(rpAuto.ok, true);
  assert.deepEqual(rpAuto.payload, { username: 'secops' });
  assert.equal(buildAdminResetPasswordPayload({ username: 'secops', password: '1234567' }).ok, false);
  const rpCustom = buildAdminResetPasswordPayload({ username: 'secops', password: 'new-strong-password' });
  assert.equal(rpCustom.ok, true);
  assert.deepEqual(rpCustom.payload, { username: 'secops', password: 'new-strong-password' });

  // Enroll device: supports optional custom secret (>=8 chars)
  const enAuto = buildAdminEnrollDevicePayload({ deviceCode: 'DEV-A-F05-A-15', floorNumber: 5, zoneCode: 'A', secret: '' });
  assert.equal(enAuto.ok, true);
  assert.deepEqual(enAuto.payload, { deviceCode: 'DEV-A-F05-A-15', floorNumber: 5, zoneCode: 'A' });
  assert.equal(buildAdminEnrollDevicePayload({ deviceCode: 'DEV-A-F05-A-15', floorNumber: 5, zoneCode: 'A', secret: 'short' }).ok, false);
  const enCustom = buildAdminEnrollDevicePayload({ deviceCode: 'DEV-A-F05-A-15', floorNumber: '5', zoneCode: 'b', secret: 'device-secret-99' });
  assert.equal(enCustom.ok, true);
  assert.deepEqual(enCustom.payload, { deviceCode: 'DEV-A-F05-A-15', floorNumber: 5, zoneCode: 'B', secret: 'device-secret-99' });

  // Rotate device secret
  const rotAuto = buildAdminRotateDeviceSecretPayload({ deviceCode: 'DEV-A-F05-A-15', secret: '  ' });
  assert.equal(rotAuto.ok, true);
  assert.deepEqual(rotAuto.payload, { deviceCode: 'DEV-A-F05-A-15' });
  assert.equal(buildAdminRotateDeviceSecretPayload({ deviceCode: 'DEV-A-F05-A-15', secret: '1234567' }).ok, false);
  const rotCustom = buildAdminRotateDeviceSecretPayload({ deviceCode: 'DEV-A-F05-A-15', secret: 'rotated-secret-2026' });
  assert.equal(rotCustom.ok, true);
  assert.deepEqual(rotCustom.payload, { deviceCode: 'DEV-A-F05-A-15', secret: 'rotated-secret-2026' });
});

test('Panel-Theme-1: readPanelThemePref and writePanelThemePref persist light/dark cleanly', () => {
  const mem = new Map();
  const fakeStorage = {
    getItem: (k) => (mem.has(k) ? mem.get(k) : null),
    setItem: (k, v) => mem.set(k, String(v)),
  };
  assert.equal(readPanelThemePref(fakeStorage), 'dark');
  assert.equal(writePanelThemePref('light', fakeStorage), 'light');
  assert.equal(readPanelThemePref(fakeStorage), 'light');
  assert.equal(writePanelThemePref('dark', fakeStorage), 'dark');
  assert.equal(readPanelThemePref(fakeStorage), 'dark');
  assert.equal(writePanelThemePref('bogus', fakeStorage), 'dark');
  assert.equal(readPanelThemePref(null), 'dark');
});

test('UI-Wiring-1: index.html, styles.css, main.js, and panels.js wire Web Client QR, Light/Dark theme, and Admin Lifecycle Modals', () => {
  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const css = readFileSync(fileURLToPath(new URL('../src/styles.css', import.meta.url)), 'utf8');
  const mainSrc = readFileSync(fileURLToPath(new URL('../src/main.js', import.meta.url)), 'utf8');
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');

  // Top bar Web Client QR button + Light/Dark theme toggle + wallboard hiding
  assert.ok(html.includes('id="webclient-qr-btn"'), 'index.html must include #webclient-qr-btn');
  assert.ok(html.includes('id="webclient-qr-modal"'), 'index.html must include #webclient-qr-modal');
  assert.ok(html.includes('id="theme-toggle"'), 'index.html must include #theme-toggle');
  assert.ok(css.includes("body[data-wallboard='true'] #webclient-qr-btn"), 'styles.css must hide #webclient-qr-btn in wallboard mode');
  assert.ok(css.includes("body[data-theme='light']"), 'styles.css must style Clean Light theme surface');
  assert.ok(mainSrc.includes('readPanelThemePref('), 'main.js must wire panel theme persistence');

  // New Admin audit actions
  const selectMatch = html.match(/<select\s+id="admin-audit-action"[^>]*>([\s\S]*?)<\/select>/);
  assert.ok(selectMatch, 'expected #admin-audit-action');
  for (const action of ['USER_CREATED', 'USER_ROLE_UPDATED', 'USER_PASSWORD_RESET', 'DEVICE_SECRET_ROTATED']) {
    assert.ok(selectMatch[1].includes(`value="${action}"`), `#admin-audit-action must include ${action}`);
  }

  // Admin Lifecycle modals & endpoints
  for (const id of [
    'admin-open-create-user',
    'admin-open-grant',
    'admin-open-enroll-device',
    'admin-user-create-modal',
    'admin-user-role-modal',
    'admin-user-reset-modal',
    'admin-grant-modal',
    'admin-device-enroll-modal',
    'admin-device-rotate-modal',
    'admin-secret-modal',
    'admin-enroll-secret-input',
  ]) {
    assert.ok(html.includes(`id="${id}"`), `index.html must include #${id}`);
  }
  for (const endpoint of [
    '/api/admin/users/create',
    '/api/admin/users/role',
    '/api/admin/users/reset-password',
    '/api/admin/devices/rotate-secret',
  ]) {
    assert.ok(panelsSrc.includes(endpoint), `panels.js must wire ${endpoint}`);
  }
  assert.ok(panelsSrc.includes('renderQrSvg('), 'panels.js must render offline SVG QR codes via src/qr.js');
  assert.ok(panelsSrc.includes('buildWebClientMagicLink('), 'panels.js must build Device Magic Links via logic.js');

  // Security regression (#13): oneTimeSecret must NOT be duplicated into #admin-enroll-secret,
  // and wipeSecretModal() must scrub every secret container including #admin-enroll-secret.
  const enrollStart = panelsSrc.indexOf("$('admin-enroll-form')?.addEventListener('submit'");
  const enrollEnd = panelsSrc.indexOf("$('admin-device-rotate-form')?.addEventListener('submit'");
  const enrollBlock = panelsSrc.slice(enrollStart, enrollEnd);
  assert.equal(
    enrollBlock.includes("$('admin-enroll-secret')"),
    false,
    'enroll handler must not duplicate plaintext oneTimeSecret into #admin-enroll-secret',
  );
  const wipeStart = panelsSrc.indexOf('function wipeSecretModal()');
  const wipeEnd = panelsSrc.indexOf('function closeModal(');
  const wipeBlock = panelsSrc.slice(wipeStart, wipeEnd);
  for (const id of ['admin-secret-value', 'admin-secret-magic-link', 'admin-secret-qr-svg', 'admin-enroll-secret']) {
    assert.ok(wipeBlock.includes(id), `wipeSecretModal() must scrub #${id}`);
  }
});

// --- Phase 2: Clean DB Reset Modal & ESP32-S3 Board Hardware Self-Test -------

test('Phase2-1: buildAdminDbResetPayload validates mode and exact RESET confirmation', () => {
  assert.deepEqual(ADMIN_DB_RESET_MODES, ['FACTORY', 'HISTORY_ONLY']);

  // Missing or wrong confirmation must fail
  assert.equal(buildAdminDbResetPayload({ mode: 'FACTORY', confirm: '' }).ok, false);
  assert.equal(buildAdminDbResetPayload({ mode: 'FACTORY', confirm: 'reset' }).ok, false);
  assert.equal(buildAdminDbResetPayload({ mode: 'FACTORY', confirm: 'RESET ' }).ok, false);
  assert.equal(buildAdminDbResetPayload({ mode: 'INVALID', confirm: 'RESET' }).ok, false);

  // Default mode FACTORY + exact RESET passes
  const factory = buildAdminDbResetPayload({ confirm: 'RESET' });
  assert.equal(factory.ok, true);
  assert.deepEqual(factory.payload, { mode: 'FACTORY', confirm: 'RESET' });

  // HISTORY_ONLY + exact RESET passes
  const hist = buildAdminDbResetPayload({ mode: 'HISTORY_ONLY', confirm: 'RESET' });
  assert.equal(hist.ok, true);
  assert.deepEqual(hist.payload, { mode: 'HISTORY_ONLY', confirm: 'RESET' });
});

test('Phase2-2: buildDeviceHwTestPayload validates canonical 13 components, deviceCode, and optional durationMs', () => {
  assert.deepEqual(HW_TEST_COMPONENTS, [
    'ALL', 'LED_RED', 'LED_YELLOW', 'LED_GREEN', 'LED_ALL',
    'RGB', 'BUZZER', 'TFT', 'TOUCH', 'BUTTONS', 'SENSORS', 'FLASH', 'EXIT',
  ]);

  assert.equal(buildDeviceHwTestPayload({ deviceCode: '', component: 'ALL' }).ok, false);
  assert.equal(buildDeviceHwTestPayload({ deviceCode: 'ESP32-01', component: 'LASER' }).ok, false);

  const basic = buildDeviceHwTestPayload({ deviceCode: ' DEV-A-F05-A-02 ', component: 'all' });
  assert.equal(basic.ok, true);
  assert.deepEqual(basic.payload, { deviceCode: 'DEV-A-F05-A-02', component: 'ALL' });

  const withDur = buildDeviceHwTestPayload({ deviceCode: 'DEV-A-F05-A-02', component: 'LED_RED', durationMs: 1500 });
  assert.equal(withDur.ok, true);
  assert.deepEqual(withDur.payload, { deviceCode: 'DEV-A-F05-A-02', component: 'LED_RED', durationMs: 1500 });
});

test('Phase2-3: classifyHwTestOutcome handles PASS, FAIL, DEVICE_OFFLINE, and TIMEOUT cleanly', () => {
  const passRes = classifyHwTestOutcome({
    ok: true,
    passed: true,
    component: 'ALL',
    summary: 'All 7 checks passed',
    durationMs: 3120,
    details: {
      ky026Do: 1,
      ky026AoMv: 3280,
      mq2AoMv: 410,
      mq2BaselineMv: 390,
      mq2DeltaMv: 20,
      mq2Available: true,
      flashOk: true,
      flashUsedBytes: 12288,
      flashTotalBytes: 1048576,
      rssiDbm: -54,
      items: [
        { component: 'LED_ALL', passed: true, summary: 'R/Y/G ok' },
        { component: 'FLASH', passed: true, summary: 'LittleFS RW ok' },
      ],
    },
  });
  assert.equal(passRes.status, 'pass');
  assert.equal(passRes.badgeKey, 'admin.hwtest.badge.pass');
  assert.equal(passRes.items.length, 2);
  assert.equal(passRes.durationMs, 3120);

  const failRes = classifyHwTestOutcome({
    ok: true,
    passed: false,
    summary: 'Blocked by active emergency alert',
  });
  assert.equal(failRes.status, 'fail');
  assert.equal(failRes.badgeKey, 'admin.hwtest.badge.fail');
  assert.equal(failRes.summary, 'Blocked by active emergency alert');

  const offlineErr = Object.assign(new Error('offline'), {
    status: 409,
    code: 'DEVICE_OFFLINE',
    detail: 'device is not online',
  });
  const offlineRes = classifyHwTestOutcome(null, offlineErr);
  assert.equal(offlineRes.status, 'offline');
  assert.equal(offlineRes.badgeKey, 'admin.hwtest.badge.offline');

  const timeoutErr = Object.assign(new Error('timeout'), {
    name: 'AbortError',
    isTimeout: true,
  });
  const timeoutRes = classifyHwTestOutcome(null, timeoutErr);
  assert.equal(timeoutRes.status, 'timeout');
  assert.equal(timeoutRes.badgeKey, 'admin.hwtest.badge.timeout');

  const serverTimeoutErr = Object.assign(new Error('server timeout'), {
    status: 504,
    code: 'TIMEOUT',
    detail: 'device did not respond within 12s',
  });
  assert.equal(classifyHwTestOutcome(null, serverTimeoutErr).status, 'timeout');
});

test('Phase2-4: index.html, styles.css, and panels.js wire DB Reset modal, HW Test modal, and Audit actions', () => {
  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const css = readFileSync(fileURLToPath(new URL('../src/styles.css', import.meta.url)), 'utf8');
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');

  // Audit filter includes DB_RESET and DEVICE_HW_TEST
  const selectMatch = html.match(/<select\s+id="admin-audit-action"[^>]*>([\s\S]*?)<\/select>/);
  assert.ok(selectMatch, 'expected #admin-audit-action');
  assert.ok(selectMatch[1].includes('value="DB_RESET"'), '#admin-audit-action must include DB_RESET');
  assert.ok(selectMatch[1].includes('value="DEVICE_HW_TEST"'), '#admin-audit-action must include DEVICE_HW_TEST');

  // DB Reset & HW Test DOM hooks
  for (const id of [
    'admin-open-db-reset',
    'admin-db-reset-modal',
    'admin-db-reset-form',
    'admin-db-reset-confirm',
    'admin-db-reset-submit',
    'admin-hw-test-modal',
    'admin-hw-target',
    'admin-hw-run-all',
    'admin-hw-result',
  ]) {
    assert.ok(html.includes(`id="${id}"`), `index.html must include #${id}`);
  }
  for (const comp of HW_TEST_COMPONENTS) {
    assert.ok(html.includes(`data-hw-comp="${comp}"`), `index.html must include HW test button for ${comp}`);
  }

  // Endpoints & helpers wired in panels.js
  assert.ok(panelsSrc.includes('/api/admin/db/reset'), 'panels.js must wire POST /api/admin/db/reset');
  assert.ok(panelsSrc.includes('/api/admin/devices/hw-test'), 'panels.js must wire POST /api/admin/devices/hw-test');
  assert.ok(panelsSrc.includes('buildAdminDbResetPayload('), 'panels.js must use buildAdminDbResetPayload');
  assert.ok(panelsSrc.includes('buildDeviceHwTestPayload('), 'panels.js must use buildDeviceHwTestPayload');
  assert.ok(panelsSrc.includes('classifyHwTestOutcome('), 'panels.js must use classifyHwTestOutcome');
  assert.ok(panelsSrc.includes('data-device-hwtest') || panelsSrc.includes('deviceHwtest'), 'panels.js must wire HW Test row button');

  // Styles for DB Reset & HW Test in both dark and light modes
  assert.ok(css.includes('.btn-danger-outline'), 'styles.css must style .btn-danger-outline');
  assert.ok(css.includes('.hw-grid'), 'styles.css must style .hw-grid');
  assert.ok(css.includes('.hw-result-card'), 'styles.css must style .hw-result-card');
});

test('Phase2-5 (#37): formatHwTelemetryChips renders string LOW/HIGH, numeric 0/1, booleans, and omits DO when ky026Do absent', () => {
  // Real ESP32-S3 firmware sends ky026Do as string "LOW" (flame!) or "HIGH"
  const flameStr = formatHwTelemetryChips({ ky026Do: 'LOW', ky026AoMv: 220 }, t);
  assert.ok(flameStr.includes('KY-026: DO LOW (FLAME) · AO 220 mV'), `got ${JSON.stringify(flameStr)}`);

  const flameLower = formatHwTelemetryChips({ ky026Do: ' low ', ky026AoMv: 180 }, t);
  assert.ok(flameLower.includes('KY-026: DO LOW (FLAME) · AO 180 mV'), `got ${JSON.stringify(flameLower)}`);

  const normalStr = formatHwTelemetryChips({ ky026Do: 'HIGH', ky026AoMv: 3134 }, t);
  assert.ok(normalStr.includes('KY-026: DO HIGH · AO 3134 mV'), `got ${JSON.stringify(normalStr)}`);

  // Numeric & boolean variants still work
  assert.ok(formatHwTelemetryChips({ ky026Do: 0 }, t).includes('KY-026: DO LOW (FLAME)'));
  assert.ok(formatHwTelemetryChips({ ky026Do: false }, t).includes('KY-026: DO LOW (FLAME)'));
  assert.ok(formatHwTelemetryChips({ ky026Do: 1 }, t).includes('KY-026: DO HIGH'));
  assert.ok(formatHwTelemetryChips({ ky026Do: true }, t).includes('KY-026: DO HIGH'));

  // When ky026Do is omitted and only ky026AoMv is provided, DO must NOT be fabricated
  const aoOnly = formatHwTelemetryChips({ ky026AoMv: 2950 }, t);
  assert.deepEqual(aoOnly, ['KY-026: AO 2950 mV']);
  assert.equal(aoOnly[0].includes('DO '), false);

  // Full telemetry payload
  const full = formatHwTelemetryChips({
    ky026Do: 'HIGH',
    ky026AoMv: 3134,
    mq2AoMv: 410,
    mq2BaselineMv: 390,
    mq2DeltaMv: 20,
    mq2Available: true,
    flashOk: true,
    flashUsedBytes: 12288,
    flashTotalBytes: 3538944,
    inboxCount: 3,
    rssiDbm: -47,
    freeHeap: 245760,
    freePsram: 8371200,
    touchCalibrated: true,
    btnAck: 'UP',
    btnSos: 'UP',
    btnBoot: 'UP',
  }, t);
  assert.ok(full.some((c) => c.startsWith('KY-026: DO HIGH')));
  assert.ok(full.some((c) => c.startsWith('MQ-2: 410')));
  assert.ok(full.some((c) => c.startsWith('Flash: 12 KB/3456 KB · inbox 3')));
  assert.ok(full.some((c) => c === 'Wi-Fi RSSI: -47 dBm'));
});

// --- Security Hardening Regression Tests (APP-03, APP-04, APP-07, APP-12) ---

test('SEC-APP-03: resolveSafeBridgeUrl & resolveSafeWsUrl block external origins, credentialed URLs, and HTTPS downgrades', () => {
  const httpLoc = { protocol: 'http:', hostname: '192.168.1.50', origin: 'http://192.168.1.50:5173' };
  const httpsLoc = { protocol: 'https:', hostname: '192.168.1.50', origin: 'https://192.168.1.50:5173' };
  const loopbackLoc = { protocol: 'http:', hostname: '127.0.0.1', origin: 'http://127.0.0.1:5173' };

  assert.equal(isAllowedDashboardHost('localhost', '192.168.1.50'), true);
  assert.equal(isAllowedDashboardHost('127.0.0.1', '192.168.1.50'), true);
  assert.equal(isAllowedDashboardHost('[::1]', '192.168.1.50'), true);
  assert.equal(isAllowedDashboardHost('192.168.1.50', '192.168.1.50'), true);
  assert.equal(isAllowedDashboardHost('attacker.example', '192.168.1.50'), false);
  assert.equal(isAllowedDashboardHost('localhost.attacker.example', 'localhost'), false);

  // Default derivations
  assert.equal(resolveSafeBridgeUrl('', loopbackLoc), 'http://127.0.0.1:9445');
  assert.equal(resolveSafeBridgeUrl('', httpsLoc), 'https://192.168.1.50:9445');
  assert.equal(resolveSafeWsUrl('', loopbackLoc, 'ws://localhost:9444'), 'ws://localhost:9444');
  assert.equal(resolveSafeWsUrl('', httpsLoc, 'ws://localhost:9444'), 'wss://192.168.1.50:9444');

  // Allowed same-host and loopback overrides
  assert.equal(resolveSafeBridgeUrl('?bridge=http://localhost:9445/', httpLoc), 'http://localhost:9445');
  assert.equal(resolveSafeBridgeUrl('?bridge=https://192.168.1.50:9445/', httpsLoc), 'https://192.168.1.50:9445');
  assert.equal(resolveSafeWsUrl('?ws=wss://192.168.1.50:9444', httpsLoc, 'ws://localhost:9444'), 'wss://192.168.1.50:9444');
  assert.equal(resolveSafeWsUrl('?ws=ws://127.0.0.1:9444', httpLoc, 'ws://localhost:9444'), 'ws://127.0.0.1:9444');

  // Reject external / phishing origins
  assert.equal(resolveSafeBridgeUrl('?bridge=https://attacker.example:9445', httpLoc), 'http://192.168.1.50:9445');
  assert.equal(resolveSafeBridgeUrl('?bridge=https://attacker.example', httpsLoc), 'https://192.168.1.50:9445');
  assert.equal(resolveSafeWsUrl('?ws=wss://attacker.example/ws', httpsLoc, 'ws://localhost:9444'), 'wss://192.168.1.50:9444');
  assert.equal(resolveSafeWsUrl('?ws=ws://evil.local:9444', loopbackLoc, 'ws://localhost:9444'), 'ws://localhost:9444');

  // Reject non-http(s)/non-ws(s) schemes and embedded credentials
  assert.equal(resolveSafeBridgeUrl('?bridge=javascript:alert(1)', loopbackLoc), 'http://127.0.0.1:9445');
  assert.equal(resolveSafeBridgeUrl('?bridge=http://user:pass@localhost:9445', loopbackLoc), 'http://127.0.0.1:9445');
  assert.equal(resolveSafeWsUrl('?ws=http://localhost:9444', loopbackLoc, 'ws://localhost:9444'), 'ws://localhost:9444');
  assert.equal(resolveSafeWsUrl('?ws=ws://admin:secret@localhost:9444', loopbackLoc, 'ws://localhost:9444'), 'ws://localhost:9444');

  // Reject HTTPS -> HTTP and HTTPS -> WS downgrades
  assert.equal(resolveSafeBridgeUrl('?bridge=http://192.168.1.50:9445', httpsLoc), 'https://192.168.1.50:9445');
  assert.equal(resolveSafeWsUrl('?ws=ws://192.168.1.50:9444', httpsLoc, 'ws://localhost:9444'), 'wss://192.168.1.50:9444');

  // Wiring check in main.js and panels.js
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');
  const mainSrc = readFileSync(fileURLToPath(new URL('../src/main.js', import.meta.url)), 'utf8');
  assert.ok(panelsSrc.includes('resolveSafeBridgeUrl('), 'panels.js must validate ?bridge= via resolveSafeBridgeUrl');
  assert.ok(mainSrc.includes('resolveSafeWsUrl('), 'main.js must validate ?ws= via resolveSafeWsUrl');
});

test('SEC-APP-04: index.html has no hardcoded credentials, admin tab does not auto-login, logout clears #op-pass, window.open uses noopener,noreferrer', () => {
  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');

  assert.equal(html.includes('admin-demo-secret'), false, 'index.html must NOT embed hardcoded admin-demo-secret');
  assert.match(html, /id="op-pass"[^>]*value=""/, '#op-pass must default to empty value');
  assert.equal(panelsSrc.includes("if (!adminState.busy) adminLoadAll();"), false, 'Admin tab enter must NOT auto-login without an active token');
  assert.ok(panelsSrc.includes('if (!adminState.busy && adminClient.hasToken()) adminLoadAll();'), 'Admin tab enter should only auto-refresh when already authenticated');

  // Logout handlers clear #op-pass
  assert.ok(panelsSrc.includes("if ($('op-pass')) $('op-pass').value = '';"), 'logout must scrub #op-pass DOM value');

  // All window.open calls pass noopener,noreferrer
  const openCalls = [...panelsSrc.matchAll(/window\.open\([^)]*\)/g)].map((m) => m[0]);
  assert.ok(openCalls.length >= 2, 'expected window.open calls in panels.js');
  for (const call of openCalls) {
    assert.ok(call.includes('noopener,noreferrer'), `window.open must include noopener,noreferrer: ${call}`);
  }
});

test('SEC-APP-12: toCSV neutralizes spreadsheet formula injection prefixes while preserving plain numbers', () => {
  const csv = toCSV(
    [
      {
        eq: '=CMD|\' /C calc\'!A0',
        plus: '+SUM(A1:A2)',
        minus: '-2+3',
        at: '@SUM(1,2)',
        tab: '\t=1+1',
        cr: '\r=1+1',
        num: -47,
        safe: 'Normal text',
      },
    ],
    [
      { key: 'eq' },
      { key: 'plus' },
      { key: 'minus' },
      { key: 'at' },
      { key: 'tab' },
      { key: 'cr' },
      { key: 'num' },
      { key: 'safe' },
    ],
  );
  const lines = csv.split('\r\n');
  assert.equal(lines[0], 'eq,plus,minus,at,tab,cr,num,safe');
  assert.ok(lines[1].startsWith("'=CMD|"), `expected neutralized '=' cell, got: ${lines[1]}`);
  assert.ok(lines[1].includes(",'+SUM(A1:A2),'-2+3,\"'@SUM(1,2)\","), `expected neutralized +,-,@ cells, got: ${lines[1]}`);
  assert.ok(lines[1].includes(",'\t=1+1,"), `expected neutralized tab cell, got: ${lines[1]}`);
  assert.ok(lines[1].includes(',"\'\r=1+1",'), `expected neutralized CR cell, got: ${lines[1]}`);
  assert.ok(lines[1].endsWith(',-47,Normal text'), `plain numeric -47 and safe text must stay intact, got: ${lines[1]}`);
});

test('SEC-Pass2-1: panels.js authenticates /api/fleet/stats & prefers adminClient for /api/fleet/start|stop', () => {
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');

  const statsStart = panelsSrc.indexOf('async function opShowStats()');
  const statsEnd = panelsSrc.indexOf('function opRenderTemplateOptions()');
  assert.ok(statsStart > 0 && statsEnd > statsStart, 'expected opShowStats() in panels.js');
  const statsBlock = panelsSrc.slice(statsStart, statsEnd);

  assert.equal(
    statsBlock.includes("await opFetch('/api/fleet/stats')"),
    false,
    'opShowStats() must NEVER make an unauthenticated GET /api/fleet/stats call',
  );
  assert.ok(
    statsBlock.includes('adminClient.getToken()') && statsBlock.includes('operatorClient.getToken()'),
    'opShowStats() must check adminClient/operatorClient token before fetching',
  );
  assert.ok(
    statsBlock.includes('Authorization: `Bearer ${token}`'),
    'opShowStats() must send Bearer Authorization header',
  );

  // Fleet start/stop prefer adminFetch when adminClient has a token, falling back to opRequest
  assert.ok(
    panelsSrc.includes("adminFetch('/api/fleet/start'"),
    '#op-fleet-start must use adminFetch when adminClient is authenticated',
  );
  assert.ok(
    panelsSrc.includes("adminFetch('/api/fleet/stop'"),
    '#op-fleet-stop must use adminFetch when adminClient is authenticated',
  );
});

// --- Unified Audit Log Filters & Off-LAN Notifications Tests ----------------

test('Audit-1: computeDatePresetRange computes exact local 00:00:00.000..23:59:59.999 UTC ISO bounds for all 7 presets', () => {
  assert.deepEqual(AUDIT_TIME_PRESETS, ['all', 'today', 'this_week', 'this_month', 'last_7d', 'last_30d', 'custom']);

  // Wednesday 2026-12-23 14:35:12 local time
  const wed = new Date(2026, 11, 23, 14, 35, 12, 500);
  const expStart = (y, m, d) => new Date(y, m, d, 0, 0, 0, 0).toISOString();
  const expEnd = (y, m, d) => new Date(y, m, d, 23, 59, 59, 999).toISOString();

  assert.deepEqual(computeDatePresetRange('all', wed), { from: null, to: null });
  assert.deepEqual(computeDatePresetRange('unknown', wed), { from: null, to: null });

  assert.deepEqual(computeDatePresetRange('today', wed), {
    from: expStart(2026, 11, 23),
    to: expEnd(2026, 11, 23),
  });

  // ISO week: Wed Dec 23 -> Monday Dec 21
  assert.deepEqual(computeDatePresetRange('this_week', wed), {
    from: expStart(2026, 11, 21),
    to: expEnd(2026, 11, 23),
  });

  // Sunday edge case: Sun Dec 27 -> Monday Dec 21 (not next Monday)
  const sun = new Date(2026, 11, 27, 9, 0, 0, 0);
  assert.deepEqual(computeDatePresetRange('this_week', sun), {
    from: expStart(2026, 11, 21),
    to: expEnd(2026, 11, 27),
  });

  // This month: Dec 1..23
  assert.deepEqual(computeDatePresetRange('this_month', wed), {
    from: expStart(2026, 11, 1),
    to: expEnd(2026, 11, 23),
  });

  // Last 7 days inclusive: Dec 17..23 (7 calendar days)
  assert.deepEqual(computeDatePresetRange('last_7d', wed), {
    from: expStart(2026, 11, 17),
    to: expEnd(2026, 11, 23),
  });

  // Last 30 days inclusive: Nov 24..Dec 23 (30 calendar days across month boundary)
  assert.deepEqual(computeDatePresetRange('last_30d', wed), {
    from: expStart(2026, 10, 24),
    to: expEnd(2026, 11, 23),
  });

  // Custom range: both dates, single side, reversed range swap, invalid calendar date rejected
  assert.deepEqual(computeDatePresetRange('custom', wed, '2026-12-01', '2026-12-15'), {
    from: expStart(2026, 11, 1),
    to: expEnd(2026, 11, 15),
  });
  assert.deepEqual(computeDatePresetRange('custom', wed, '2026-12-15', '2026-12-01'), {
    from: expStart(2026, 11, 1),
    to: expEnd(2026, 11, 15),
  });
  assert.deepEqual(computeDatePresetRange('custom', wed, '2026-12-10', ''), {
    from: expStart(2026, 11, 10),
    to: null,
  });
  assert.deepEqual(computeDatePresetRange('custom', wed, '', '2026-12-10'), {
    from: null,
    to: expEnd(2026, 11, 10),
  });
  assert.deepEqual(computeDatePresetRange('custom', wed, '2026-02-31', 'invalid'), {
    from: null,
    to: null,
  });
});

test('Audit-2: buildAuditQueryParams serializes all unified filters cleanly and omits pagination for CSV export', () => {
  assert.deepEqual(AUDIT_INCIDENT_TYPES, [
    'ALL', 'FIRE', 'GAS_LEAK', 'EVAC_SOS', 'SECURITY', 'INFRASTRUCTURE', 'ALL_CLEAR', 'OFFSITE', 'ADMIN_SECURITY',
  ]);
  assert.deepEqual(AUDIT_SEVERITIES, ['ALL', 'CRITICAL', 'EMERGENCY', 'WARNING', 'INFO']);

  const wed = new Date(2026, 11, 23, 12, 0, 0, 0);
  const full = buildAuditQueryParams({
    limit: 120,
    offset: 40,
    action: 'OFFSITE_DISPATCH',
    outcome: 'PARTIAL',
    query: '  F05-A fire  ',
    excludeDuplicates: true,
    preset: 'today',
    nowDate: wed,
    incidentType: 'FIRE',
    severity: 'CRITICAL',
    floorNumber: 5,
  });
  assert.equal(full.get('limit'), '120');
  assert.equal(full.get('offset'), '40');
  assert.equal(full.get('action'), 'OFFSITE_DISPATCH');
  assert.equal(full.get('outcome'), 'PARTIAL');
  assert.equal(full.get('query'), 'F05-A fire');
  assert.equal(full.get('excludeDuplicates'), 'true');
  assert.equal(full.get('from'), new Date(2026, 11, 23, 0, 0, 0, 0).toISOString());
  assert.equal(full.get('to'), new Date(2026, 11, 23, 23, 59, 59, 999).toISOString());
  assert.equal(full.get('incidentType'), 'FIRE');
  assert.equal(full.get('severity'), 'CRITICAL');
  assert.equal(full.get('floorNumber'), '5');

  // ALL / blank / out-of-range values are omitted cleanly
  const minimal = buildAuditQueryParams({
    limit: 999,
    offset: 0,
    action: 'ALL',
    outcome: 'ALL',
    query: '   ',
    excludeDuplicates: false,
    preset: 'all',
    incidentType: 'ALL',
    severity: 'ALL',
    floorNumber: 'ALL',
  });
  assert.equal(minimal.get('limit'), '500'); // clamped
  assert.equal(minimal.has('offset'), false);
  assert.equal(minimal.has('action'), false);
  assert.equal(minimal.has('outcome'), false);
  assert.equal(minimal.has('query'), false);
  assert.equal(minimal.get('excludeDuplicates'), 'false');
  assert.equal(minimal.has('from'), false);
  assert.equal(minimal.has('to'), false);
  assert.equal(minimal.has('incidentType'), false);
  assert.equal(minimal.has('severity'), false);
  assert.equal(minimal.has('floorNumber'), false);

  // CSV export omits limit/offset while keeping all filter criteria
  const exp = buildAuditQueryParams({
    limit: 50,
    offset: 100,
    incidentType: 'GAS_LEAK',
    severity: 'EMERGENCY',
    floorNumber: '3',
    forExport: true,
  });
  assert.equal(exp.has('limit'), false);
  assert.equal(exp.has('offset'), false);
  assert.equal(exp.get('incidentType'), 'GAS_LEAK');
  assert.equal(exp.get('severity'), 'EMERGENCY');
  assert.equal(exp.get('floorNumber'), '3');

  // Invalid floorNumber ignored
  assert.equal(buildAuditQueryParams({ floorNumber: 15 }).has('floorNumber'), false);
  assert.equal(buildAuditQueryParams({ floorNumber: 0 }).has('floorNumber'), false);
});

test('Audit-3: computeAuditSeverityCounts and fetchAdminAuditCsv enforce Bearer auth & CSV download safety', async () => {
  assert.deepEqual(
    computeAuditSeverityCounts({ severityCounts: { CRITICAL: 3, EMERGENCY: 1, WARNING: 4, INFO: 22 } }),
    { CRITICAL: 3, EMERGENCY: 1, WARNING: 4, INFO: 22 },
  );
  assert.deepEqual(
    computeAuditSeverityCounts({
      audit: [
        { severity: 'CRITICAL' },
        { severity: 'WARNING' },
        { severity: 'WARNING' },
        { severity: 'INFO' },
        {},
      ],
    }),
    { CRITICAL: 1, EMERGENCY: 0, WARNING: 2, INFO: 2 },
  );

  // Missing token rejects with 401 and makes zero network requests
  let calls = 0;
  await assert.rejects(
    () => fetchAdminAuditCsv({
      bridgeBase: 'http://localhost:9445',
      filters: { severity: 'CRITICAL' },
      token: '',
      fetchFn: async () => { calls += 1; },
    }),
    (err) => err.status === 401 && err.code === 'NOT_AUTHENTICATED',
  );
  assert.equal(calls, 0);

  // Authorized fetch sends Bearer header, never places token in URL, honors filename
  let captured = null;
  const csvRes = await fetchAdminAuditCsv({
    bridgeBase: 'http://localhost:9445/',
    filters: { severity: 'CRITICAL', incidentType: 'FIRE', limit: 50 },
    token: 'admin-bearer-xyz',
    fetchFn: async (url, init) => {
      captured = { url, init };
      return {
        ok: true,
        status: 200,
        headers: new Headers({ 'Content-Disposition': 'attachment; filename="audit-filtered.csv"' }),
        blob: async () => new Blob(['seq_no,severity\r\n1,CRITICAL\r\n'], { type: 'text/csv' }),
      };
    },
  });
  assert.equal(csvRes.ok, true);
  assert.equal(csvRes.filename, 'audit-filtered.csv');
  assert.equal(captured.init.headers.Authorization, 'Bearer admin-bearer-xyz');
  assert.equal(captured.url.includes('admin-bearer-xyz'), false);
  assert.equal(captured.url.includes('limit='), false);
  assert.ok(captured.url.includes('severity=CRITICAL'));
  assert.ok(captured.url.includes('incidentType=FIRE'));
});

test('Offsite-1: parseOffsiteList & buildOffsiteConfigPayload omit blank secrets and support key rotation / clear flags', () => {
  assert.deepEqual(OFFSITE_CHANNELS, ['ALL', 'RELAY', 'TELEGRAM', 'EMAIL', 'WEBHOOK']);
  assert.deepEqual(parseOffsiteList('-100123, 456;\n789\r\n-100123'), ['-100123', '456', '789']);

  // Leaving secret fields blank MUST omit botToken, smtp.password, webhook.secret so server preserves stored values
  const preserved = buildOffsiteConfigPayload({
    enabled: true,
    minPriority: 'WARNING',
    includeSos: true,
    includeFacility: false,
    includeCancelAndAllClear: true,
    allowInDrill: false,
    wanPublicUrl: ' https://aegis.example.com:9443 ',
    relay: { enabled: true, baseUrl: 'https://ntfy.sh', topic: 'aegis-b01-abc', audience: 'ADMIN_OPERATOR_ONLY' },
    telegram: { enabled: true, botToken: '   ', chatIds: '-1001, 2002' },
    smtp: { enabled: true, host: 'smtp.gmail.com', port: '465', startTls: false, username: 'a@b.com', password: '', from: 'a@b.com', recipients: 'boss@b.com; ops@b.com' },
    webhook: { enabled: true, url: 'https://hooks.example.com/aegis', secret: '  ' },
  });
  assert.equal(preserved.enabled, true);
  assert.equal(preserved.minPriority, 'WARNING');
  assert.equal(preserved.includeFacility, false);
  assert.equal(preserved.allowInDrill, false);
  assert.equal(preserved.wanPublicUrl, 'https://aegis.example.com:9443');
  assert.equal(preserved.relay.audience, 'ADMIN_OPERATOR_ONLY');
  assert.equal(Object.hasOwn(preserved.telegram, 'botToken'), false, 'blank botToken must be omitted');
  assert.deepEqual(preserved.telegram.chatIds, ['-1001', '2002']);
  assert.equal(preserved.smtp.port, 465);
  assert.equal(preserved.smtp.startTls, false);
  assert.equal(Object.hasOwn(preserved.smtp, 'password'), false, 'blank smtp password must be omitted');
  assert.deepEqual(preserved.smtp.recipients, ['boss@b.com', 'ops@b.com']);
  assert.equal(Object.hasOwn(preserved.webhook, 'secret'), false, 'blank webhook secret must be omitted');
  assert.equal(Object.hasOwn(preserved, 'rotateRelayKey'), false);

  // Explicit new secrets + rotateRelayKey + clear flags
  const withSecrets = buildOffsiteConfigPayload({
    enabled: true,
    telegram: { enabled: true, botToken: '123456:NEWTOKEN', chatIds: '100' },
    smtp: { enabled: true, host: 'smtp.example.com', port: 99999, password: 'app-password-1', recipients: 'x@y.z' },
    webhook: { enabled: true, url: 'https://hooks.example.com', secret: 'whsec_123' },
  }, { rotateRelayKey: true });
  assert.equal(withSecrets.telegram.botToken, '123456:NEWTOKEN');
  assert.equal(withSecrets.smtp.port, 587); // out-of-range port falls back to 587
  assert.equal(withSecrets.smtp.password, 'app-password-1');
  assert.equal(withSecrets.webhook.secret, 'whsec_123');
  assert.equal(withSecrets.rotateRelayKey, true);

  const cleared = buildOffsiteConfigPayload({
    telegram: { botToken: 'ignored-when-cleared' },
    smtp: { password: 'ignored-when-cleared' },
    webhook: { secret: 'ignored-when-cleared' },
    clearTelegramToken: true,
    clearSmtpPassword: true,
    clearWebhookSecret: true,
  });
  assert.equal(cleared.clearTelegramToken, true);
  assert.equal(cleared.clearSmtpPassword, true);
  assert.equal(cleared.clearWebhookSecret, true);
  assert.equal(Object.hasOwn(cleared.telegram, 'botToken'), false);
  assert.equal(Object.hasOwn(cleared.smtp, 'password'), false);
  assert.equal(Object.hasOwn(cleared.webhook, 'secret'), false);
});

test('Audit & Off-LAN Wiring: index.html, panels.js, and styles.css wire upgraded Audit filters and Off-LAN panel', () => {
  const html = readFileSync(fileURLToPath(new URL('../index.html', import.meta.url)), 'utf8');
  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');
  const css = readFileSync(fileURLToPath(new URL('../src/styles.css', import.meta.url)), 'utf8');

  for (const id of [
    'admin-audit-presets',
    'admin-audit-custom-dates',
    'admin-audit-from',
    'admin-audit-to',
    'admin-audit-search',
    'admin-audit-exclude-dups',
    'admin-audit-reset',
    'admin-audit-export-csv',
    'admin-audit-incident-type',
    'admin-audit-severity',
    'admin-audit-floor',
    'admin-audit-sev-chips',
    'admin-offsite-panel',
    'offsite-enabled',
    'offsite-min-priority',
    'offsite-wan-url',
    'offsite-relay-audience',
    'offsite-rotate-key',
    'offsite-save',
    'offsite-test',
    'admin-offsite-dispatches-table',
  ]) {
    assert.ok(html.includes(`id="${id}"`), `index.html must include #${id}`);
  }

  for (const preset of AUDIT_TIME_PRESETS) {
    assert.ok(html.includes(`data-audit-preset="${preset}"`), `index.html must include preset button ${preset}`);
  }

  const actionSelect = html.match(/<select\s+id="admin-audit-action"[^>]*>([\s\S]*?)<\/select>/);
  assert.ok(actionSelect, 'expected #admin-audit-action');
  for (const act of [
    'OFFSITE_DISPATCH',
    'OFFSITE_CONFIG_UPDATED',
    'SENSOR_AUTO_ESCALATED',
    'MANUAL_EVAC_BROADCAST',
    'REPORT_STATUS_UPDATE',
    'SYSTEM_MODE_UPDATE',
    'SENSOR_POLICY_UPDATE',
  ]) {
    assert.ok(actionSelect[1].includes(`value="${act}"`), `#admin-audit-action must include ${act}`);
  }

  assert.ok(panelsSrc.includes('/api/admin/offsite/config'), 'panels.js must wire /api/admin/offsite/config');
  assert.ok(panelsSrc.includes('/api/admin/offsite/test'), 'panels.js must wire /api/admin/offsite/test');
  assert.ok(panelsSrc.includes('buildAuditQueryParams('), 'panels.js must build audit queries via buildAuditQueryParams');
  assert.ok(panelsSrc.includes('fetchAdminAuditCsv('), 'panels.js must export audit CSV via fetchAdminAuditCsv');
  assert.ok(panelsSrc.includes('buildOffsiteConfigPayload('), 'panels.js must build offsite payload via buildOffsiteConfigPayload');
  assert.ok(css.includes('.offsite-channels-grid'), 'styles.css must style .offsite-channels-grid');
  assert.ok(css.includes('.audit-sev-chips'), 'styles.css must style .audit-sev-chips');
});
