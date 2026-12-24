// ---------------------------------------------------------------------------
// Aegis EBS — per-alert delivery funnel (targeted/received/acknowledged/failed).
//
// Uses exact per-alert server counters (targeted, received, userAcknowledged,
// failed, unacked) whenever the status/1 activeAlerts[] entry supplies them so real
// alerts (including whole-floor / whole-building alerts or alerts ACKed in the
// same tick they open) never falsely drop to 0%.
//
// Falls back cleanly to baseline-delta zone counters for legacy/mock alerts
// without per-alert counts (using the previous observed zone counters as the
// baseline when a brand-new alert arrives mid-session).
// ---------------------------------------------------------------------------

import { alertScopeLabel } from './logic.js';

const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
const SEVERITY_RANK = { info: 0, warning: 1, critical: 2 };

export function createFunnelTracker({ limit = 100 } = {}) {
  const records = new Map(); // alertId -> record
  const prevZones = new Map(); // zoneCode -> last observed zone counters

  function zoneOf(state, zoneCode) {
    for (const f of state?.floors ?? []) {
      const z = f.zones.find((x) => x.zoneCode === zoneCode);
      if (z) return z;
    }
    return null;
  }

  function exactFromAlert(a) {
    if (typeof a?.targeted !== 'number' || !Number.isFinite(a.targeted)) return null;
    const targeted = Math.max(0, Math.floor(a.targeted));
    const failed = clamp(Math.floor(a.failed ?? 0), 0, targeted);
    const unacked = clamp(Math.floor(a.unacked ?? 0), 0, Math.max(0, targeted - failed));
    // `received` = devices that actually got the push (server StatusFeedService).
    // Fallback: everything targeted that is neither still unacked nor FAILED, so
    // offline/FAILED devices lower the funnel instead of showing 100% Received.
    const received = typeof a.received === 'number' && Number.isFinite(a.received)
      ? clamp(Math.floor(a.received), 0, targeted)
      : Math.max(0, targeted - unacked - failed);
    const acknowledged = typeof a.acknowledged === 'number' && Number.isFinite(a.acknowledged)
      ? clamp(Math.floor(a.acknowledged), 0, received)
      : clamp(targeted - failed - unacked, 0, received);
    const userAcknowledged = typeof a.userAcknowledged === 'number' && Number.isFinite(a.userAcknowledged)
      ? clamp(Math.floor(a.userAcknowledged), 0, targeted)
      : 0;
    return { targeted, received, acknowledged, userAcknowledged, failed, unacked };
  }

  /** Observe a full state (snapshot or merged delta). */
  function update(state) {
    if (!state) return;
    const ts = state.ts;
    const active = new Set();
    for (const a of state.activeAlerts ?? []) {
      active.add(a.alertId);
      const z = zoneOf(state, a.zoneCode);
      const prevZ = prevZones.get(a.zoneCode);
      const exact = exactFromAlert(a);
      let r = records.get(a.alertId);
      if (!r) {
        // When a legacy/mock alert opens mid-session on the same delta where counters
        // already rose, anchor baseline to the prior tick's counters so real deliveries
        // aren't subtracted away to 0%. On the very first snapshot (prevZones empty),
        // anchor to the current zone counters as documented.
        const baseZ = prevZ ?? z;
        r = {
          alertId: a.alertId,
          zoneCode: a.zoneCode,
          floorNumber: a.floorNumber,
          scopeLabel: alertScopeLabel(a),
          openedTs: a.ts ?? ts,
          baseline: {
            received: baseZ?.received ?? 0,
            acknowledged: baseZ?.acknowledged ?? 0,
            failed: baseZ?.failed ?? 0,
            userAcknowledged: baseZ?.userAcknowledged ?? 0,
          },
          targeted: exact ? exact.targeted : (z?.devicesTotal ?? 0),
          exact,
          closedTs: null,
        };
        records.set(a.alertId, r);
      }
      r.severity = a.severity;
      r.priority = a.priority ?? null;
      r.category = a.category ?? null;
      r.scopeLabel = alertScopeLabel(a);
      r.message = a.message;
      r.lastSeenTs = ts;
      r.active = true;
      r.closedTs = null;
      if (exact) {
        r.exact = exact;
        r.targeted = Math.max(r.targeted, exact.targeted);
      } else if (z) {
        r.targeted = Math.max(r.targeted, z.devicesTotal);
      }
    }
    for (const r of records.values()) {
      if (r.active && !active.has(r.alertId)) {
        r.active = false;
        r.closedTs = ts;
      }
    }
    if (records.size > limit) {
      const closed = [...records.values()]
        .filter((r) => !r.active)
        .sort((a, b) => String(a.closedTs).localeCompare(String(b.closedTs)));
      while (records.size > limit && closed.length) records.delete(closed.shift().alertId);
    }
    // Snapshot zone counters after processing this frame for future alert baselines.
    for (const f of state.floors ?? []) {
      for (const z of f.zones ?? []) {
        if (!z?.zoneCode) continue;
        prevZones.set(z.zoneCode, {
          received: z.received ?? 0,
          acknowledged: z.acknowledged ?? 0,
          failed: z.failed ?? 0,
          userAcknowledged: z.userAcknowledged ?? 0,
        });
      }
    }
  }

  /** Compute funnel stages for one alert against the current state. */
  function funnelFor(alertId, state) {
    const r = records.get(alertId);
    if (!r) return null;
    const z = zoneOf(state, r.zoneCode);

    if (r.exact) {
      const { targeted, received, acknowledged, userAcknowledged, failed, unacked } = r.exact;
      const denom = targeted > 0 ? targeted : 0;
      return {
        alertId: r.alertId,
        zoneCode: r.zoneCode,
        scopeLabel: r.scopeLabel ?? r.zoneCode,
        floorNumber: r.floorNumber,
        severity: r.severity ?? 'warning',
        priority: r.priority,
        category: r.category,
        message: r.message ?? '',
        active: !!r.active,
        openedTs: r.openedTs,
        closedTs: r.closedTs,
        targeted,
        received,
        acknowledged,
        userAcknowledged,
        failed,
        pending: Math.max(0, targeted - received),
        unacked,
        reachRate: denom > 0 ? received / denom : 0,
        ackRate: received > 0 ? acknowledged / received : 0,
        userAckRate: denom > 0 ? userAcknowledged / denom : 0,
        failRate: received > 0 ? failed / received : 0,
        zoneTotals: z
          ? {
              received: z.received,
              acknowledged: z.acknowledged,
              userAcknowledged: z.userAcknowledged ?? 0,
              failed: z.failed,
              online: z.online,
              devicesTotal: z.devicesTotal,
            }
          : null,
      };
    }

    const targeted = Math.max(r.targeted, z?.devicesTotal ?? 0, 1);
    const received = clamp((z?.received ?? r.baseline.received) - r.baseline.received, 0, targeted);
    const acknowledged = clamp(
      (z?.acknowledged ?? r.baseline.acknowledged) - r.baseline.acknowledged,
      0,
      received,
    );
    const userAcknowledged = clamp(
      (z?.userAcknowledged ?? r.baseline.userAcknowledged ?? 0) - (r.baseline.userAcknowledged ?? 0),
      0,
      acknowledged,
    );
    const failed = clamp((z?.failed ?? r.baseline.failed) - r.baseline.failed, 0, received - acknowledged);
    return {
      alertId: r.alertId,
      zoneCode: r.zoneCode,
      scopeLabel: r.scopeLabel ?? r.zoneCode,
      floorNumber: r.floorNumber,
      severity: r.severity ?? 'warning',
      priority: r.priority,
      category: r.category,
      message: r.message ?? '',
      active: !!r.active,
      openedTs: r.openedTs,
      closedTs: r.closedTs,
      targeted,
      received,
      acknowledged,
      userAcknowledged,
      failed,
      pending: targeted - received,
      unacked: received - acknowledged - failed,
      reachRate: received / targeted,
      ackRate: received > 0 ? acknowledged / received : 0,
      userAckRate: targeted > 0 ? userAcknowledged / targeted : 0,
      failRate: received > 0 ? failed / received : 0,
      // cumulative zone counters (current window) — reconcile with alert headline
      zoneTotals: z
        ? {
            received: z.received,
            acknowledged: z.acknowledged,
            userAcknowledged: z.userAcknowledged ?? 0,
            failed: z.failed,
            online: z.online,
            devicesTotal: z.devicesTotal,
          }
        : null,
    };
  }

  /** All funnels: active first (critical before warning), then closed history. */
  function all(state) {
    return [...records.values()]
      .map((r) => funnelFor(r.alertId, state))
      .filter(Boolean)
      .sort(
        (a, b) =>
          Number(b.active) - Number(a.active) ||
          (SEVERITY_RANK[b.severity] ?? 0) - (SEVERITY_RANK[a.severity] ?? 0) ||
          String(b.openedTs).localeCompare(String(a.openedTs)),
      );
  }

  return {
    update,
    funnelFor,
    all,
    get size() {
      return records.size;
    },
  };
}
