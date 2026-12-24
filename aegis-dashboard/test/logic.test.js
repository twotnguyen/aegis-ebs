// Unit tests for the dashboard's pure logic (node --test).
// Run: npm test  — no DOM, no network, no Java modules involved.

import test from 'node:test';
import assert from 'node:assert/strict';
import * as THREE from 'three';

import { makeMockSnapshot, makeMockDelta, applyDelta, deriveSeverity } from '../src/data.js';
import { build as buildStatusViz } from '../src/three/statusViz.js';
import { build as buildSafety } from '../src/three/safety.js';
import { build as buildUi } from '../src/three/ui.js';
import { STATUS_COLORS } from '../src/three/config.js';
import {
  makeEvent,
  createEventStore,
  eventsFromDelta,
  makeMockIncident,
  EVENT_KINDS,
} from '../src/events.js';
import { applyEventToState, createReplay } from '../src/replay.js';
import { createChaosEngine } from '../src/chaos.js';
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
