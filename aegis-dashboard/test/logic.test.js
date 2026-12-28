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
} from '../src/logic.js';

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

test('P3-3: presentPostIncidentBlob opens HTML blob in new tab, handles popup block fallback, and downloads CSV', () => {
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

  // HTML -> opens new tab and clears opener
  const openedTabs = [];
  const tabObj = { opener: 'parent-window' };
  const htmlBlob = new Blob(['<html></html>'], { type: 'text/html;charset=utf-8' });
  const rTab = presentPostIncidentBlob({
    blob: htmlBlob,
    format: 'html',
    filename: 'aegis-post-incident-AL-1.html',
    win: {
      open: (url, target) => {
        openedTabs.push({ url, target });
        return tabObj;
      },
    },
    urlApi: mockUrl,
    scheduleRevoke: immediateRevoke,
  });
  assert.equal(rTab.ok, true);
  assert.equal(rTab.mode, 'tab');
  assert.equal(openedTabs.length, 1);
  assert.equal(openedTabs[0].target, '_blank');
  assert.equal(tabObj.opener, null);
  assert.equal(revoked.length, 1);

  // HTML when popup is blocked -> falls back to anchor download
  withMockDom(({ body }) => {
    let clicked = 0;
    const origCreate = document.createElement;
    document.createElement = (tag) => {
      const el = origCreate(tag);
      if (tag === 'a') {
        el.click = () => { clicked += 1; };
      }
      return el;
    };
    const rFallback = presentPostIncidentBlob({
      blob: htmlBlob,
      format: 'html',
      filename: 'aegis-post-incident-AL-1.html',
      doc: document,
      win: { open: () => null },
      urlApi: mockUrl,
      scheduleRevoke: immediateRevoke,
    });
    assert.equal(rFallback.ok, true);
    assert.equal(rFallback.mode, 'fallback-download');
    assert.equal(clicked, 1);
    assert.equal(body.children.length, 0);

    // CSV -> anchor download with filename
    const csvBlob = new Blob(['a,b\r\n1,2\r\n'], { type: 'text/csv;charset=utf-8' });
    let capturedDownload = '';
    document.createElement = (tag) => {
      const el = origCreate(tag);
      if (tag === 'a') {
        el.click = () => { capturedDownload = el.download; };
      }
      return el;
    };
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
