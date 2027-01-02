/**
 * Pure, DOM-free business logic for AEGIS Web Client.
 * Shared between browser app (`app.js`) and Node unit tests (`webclient.test.js`).
 */

export const USERNAME_RE = /^[A-Za-z0-9._-]{3,48}$/;
export const DEVICE_CODE_RE = /^[A-Za-z0-9._-]{3,48}$/;
export const VALID_ROLES = ['SYSTEM_ADMIN', 'SECURITY_OPERATOR', 'FLOOR_MANAGER', 'EMPLOYEE'];

export const PRIORITY_ORDER = {
  CRITICAL: 4,
  EMERGENCY: 3,
  WARNING: 2,
  INFO: 1,
};

// ---- URL, Fragment & WebSocket helpers -------------------------------------

/**
 * Parses Magic Link URL fragment `#device=<code>&secret=<sec>` (or `#device=<code>`).
 * Returns null if no `device` parameter is present.
 */
export function parseMagicFragment(hash) {
  if (typeof hash !== 'string' || !hash) return null;
  const raw = hash.startsWith('#') ? hash.slice(1) : hash;
  if (!raw.trim()) return null;
  const params = new URLSearchParams(raw);
  const deviceCode = (params.get('device') || '').trim();
  const secret = (params.get('secret') || '').trim();
  if (!deviceCode) return null;
  return { deviceCode, secret };
}

/**
 * Strips any `#...` fragment from a URL so secrets never persist in browser history/address bar.
 */
export function buildRedactedUrl(href) {
  if (typeof href !== 'string' || !href) return '/client';
  const idx = href.indexOf('#');
  return idx >= 0 ? href.slice(0, idx) : href;
}

/**
 * Builds a Magic Link URL pointing at `/client#device=...&secret=...`.
 * Accepts either a bare origin (`http://192.168.1.10:9445`) or full `/client` URL.
 */
export function buildMagicLink(baseUrl, deviceCode, secret = '') {
  const cleanBase = normalizeClientBaseUrl(baseUrl);
  const parts = [`device=${encodeURIComponent(String(deviceCode || '').trim())}`];
  if (secret && String(secret).trim()) {
    parts.push(`secret=${encodeURIComponent(String(secret).trim())}`);
  }
  return `${cleanBase}#${parts.join('&')}`;
}

/**
 * Normalizes a bridge URL or origin to `http(s)://host:port/client`.
 */
export function normalizeClientBaseUrl(rawUrl) {
  const trimmed = String(rawUrl || '').trim().replace(/\/+$/, '');
  if (!trimmed) return '/client';
  if (/\/client$/i.test(trimmed)) return trimmed;
  return `${trimmed}/client`;
}

/**
 * Selects the best shareable LAN Web Client URL from `/api/health` (`lanUrls`),
 * preferring non-loopback LAN addresses and falling back to current origin.
 */
export function selectPrimaryLanUrl(health, fallbackOrigin = '') {
  const urls = Array.isArray(health?.lanUrls) ? health.lanUrls.filter(Boolean) : [];
  const nonLoopback = urls.find((u) => !/^https?:\/\/(127\.0\.0\.1|localhost|\[::1\])(?::|\/|$)/i.test(u));
  if (nonLoopback) return normalizeClientBaseUrl(nonLoopback);
  if (urls.length > 0) return normalizeClientBaseUrl(urls[0]);
  return normalizeClientBaseUrl(fallbackOrigin);
}

/**
 * Builds the Device WebSocket endpoint URL (`ws(s)://<hostname>:<wsPort>/device`).
 * Token is NEVER placed in the URL; it is sent in the first AUTH text frame.
 */
export function buildDeviceWsUrl({ hostname, wsPort = 9444, wsTls = false }) {
  const scheme = wsTls ? 'wss' : 'ws';
  let host = String(hostname || '127.0.0.1').trim();
  if (host.includes(':') && !host.startsWith('[')) {
    host = `[${host}]`;
  }
  const port = Number(wsPort) || 9444;
  return `${scheme}://${host}:${port}/device`;
}

/**
 * Suggests the seeded device code convention `DEV-A-FXX-Y-01` from floorNumber & zoneCode.
 */
export function suggestDeviceCode(floorNumber, zoneCode) {
  const f = Number(floorNumber);
  if (!Number.isInteger(f) || f < 1 || f > 99) return '';
  const z = String(zoneCode || 'A').trim().toUpperCase();
  const letter = z.includes('-') ? z.slice(z.lastIndexOf('-') + 1) : z;
  const cleanLetter = /^[A-Z]$/.test(letter) ? letter : 'A';
  return `DEV-A-F${String(f).padStart(2, '0')}-${cleanLetter}-01`;
}

// ---- Alert Durable Inbox, Dedup & Revision Guard ---------------------------

export function priorityRank(priority) {
  return PRIORITY_ORDER[String(priority || '').toUpperCase()] || 0;
}

export function isFullScreenPriority(priority) {
  const p = String(priority || '').toUpperCase();
  return p === 'CRITICAL' || p === 'EMERGENCY';
}

/**
 * Merges an incoming `ALERT_PUSH` or `SYNC_RESULT` alert into a per-device Map<alertId, record>.
 * Enforces monotonic revision guard, tombstone immunity, and duplicate-retry suppression.
 *
 * Returns `{ action: 'UPSERT' | 'DUPLICATE' | 'IGNORE_STALE', alert, shouldPopup }`.
 */
export function mergeIncomingAlert(storeMap, incoming, nowIso = new Date().toISOString()) {
  if (!incoming || !incoming.alertId) {
    return { action: 'IGNORE_STALE', alert: null, shouldPopup: false };
  }
  const alertId = String(incoming.alertId);
  const rev = Number(incoming.revision || 1);
  const existing = storeMap.get(alertId);

  if (existing) {
    // Tombstoned at same or newer revision: never resurrect!
    if (existing.cancelled && existing.revision >= rev) {
      return { action: 'IGNORE_STALE', alert: existing, shouldPopup: false };
    }
    if (existing.revision > rev) {
      return { action: 'IGNORE_STALE', alert: existing, shouldPopup: false };
    }
    if (existing.revision === rev) {
      const merged = {
        ...existing,
        deliveryId: incoming.deliveryId || existing.deliveryId || null,
        title: incoming.title ?? existing.title,
        instruction: incoming.instruction ?? existing.instruction,
        expiresAt: incoming.expiresAt ?? existing.expiresAt ?? null,
      };
      storeMap.set(alertId, merged);
      return { action: 'DUPLICATE', alert: merged, shouldPopup: false };
    }
  }

  const next = {
    alertId,
    revision: rev,
    deliveryId: incoming.deliveryId || null,
    priority: String(incoming.priority || 'INFO').toUpperCase(),
    category: String(incoming.category || 'OTHER').toUpperCase(),
    title: String(incoming.title || ''),
    instruction: String(incoming.instruction || ''),
    simulation: incoming.simulation !== false,
    floorNumber: incoming.floorNumber ?? null,
    zoneCode: incoming.zoneCode ?? null,
    createdAt: incoming.createdAt || nowIso,
    expiresAt: incoming.expiresAt || null,
    receivedAt: nowIso,
    receivedAcked: false,
    userAcked: false,
    cancelled: false,
    cancelReason: null,
  };
  storeMap.set(alertId, next);
  return { action: 'UPSERT', alert: next, shouldPopup: true };
}

/**
 * Applies a `CANCEL_PUSH` or `SYNC_RESULT` tombstone to the per-device alert store.
 * Returns `{ changed, hadActive, alertId, revision, deliveryId, record }`.
 */
export function applyCancelOrTombstone(storeMap, tombstone, nowIso = new Date().toISOString()) {
  if (!tombstone || !tombstone.alertId) {
    return { changed: false, hadActive: false, alertId: null, revision: 0, deliveryId: null, record: null };
  }
  const alertId = String(tombstone.alertId);
  const rev = Number(tombstone.revision || 1);
  const existing = storeMap.get(alertId);

  if (existing && existing.revision > rev && !existing.cancelled) {
    return {
      changed: false,
      hadActive: false,
      alertId,
      revision: existing.revision,
      deliveryId: existing.deliveryId || null,
      record: existing,
    };
  }

  const hadActive = Boolean(existing && !existing.cancelled);
  const deliveryId = tombstone.deliveryId || existing?.deliveryId || null;
  const record = {
    ...(existing || {
      alertId,
      priority: 'INFO',
      category: 'OTHER',
      title: '',
      instruction: '',
      simulation: true,
      createdAt: nowIso,
      receivedAt: nowIso,
      receivedAcked: true,
      userAcked: false,
    }),
    alertId,
    revision: Math.max(rev, existing?.revision || 0),
    deliveryId,
    cancelled: true,
    cancelState: tombstone.state || 'CANCELLED',
    cancelReason: tombstone.reason || '',
    cancelledAt: nowIso,
  };
  storeMap.set(alertId, record);
  return {
    changed: true,
    hadActive,
    alertId,
    revision: record.revision,
    deliveryId,
    record,
  };
}

/**
 * Builds `{ [alertId]: latestRevision }` for `SYNC` (`knownLatestRevisionByAlert`).
 */
export function buildKnownLatestRevisionMap(storeMap) {
  const out = {};
  if (!storeMap) return out;
  for (const [alertId, rec] of storeMap.entries()) {
    if (rec && Number.isFinite(rec.revision)) {
      out[alertId] = rec.revision;
    }
  }
  return out;
}

/**
 * Returns active, non-cancelled, non-expired alerts sorted by priority desc then newest first.
 */
export function selectActiveAlerts(storeMap, nowMs = Date.now()) {
  const list = [];
  if (!storeMap) return list;
  for (const rec of storeMap.values()) {
    if (!rec || rec.cancelled) continue;
    if (rec.expiresAt) {
      const exp = Date.parse(rec.expiresAt);
      if (Number.isFinite(exp) && exp <= nowMs) continue;
    }
    list.push(rec);
  }
  list.sort((a, b) => {
    const pDiff = priorityRank(b.priority) - priorityRank(a.priority);
    if (pDiff !== 0) return pDiff;
    const tA = Date.parse(a.createdAt || a.receivedAt || 0) || 0;
    const tB = Date.parse(b.createdAt || b.receivedAt || 0) || 0;
    if (tB !== tA) return tB - tA;
    return String(a.alertId).localeCompare(String(b.alertId));
  });
  return list;
}

/**
 * Picks the highest-priority unconfirmed CRITICAL/EMERGENCY alert for full-screen takeover.
 */
export function selectBlockingEmergencyAlert(storeMap, dismissedIds = new Set(), nowMs = Date.now()) {
  const active = selectActiveAlerts(storeMap, nowMs);
  return (
    active.find(
      (a) => isFullScreenPriority(a.priority) && !a.userAcked && !dismissedIds.has(`${a.alertId}:${a.revision}`)
    ) || null
  );
}

// ---- Reconnect & Session Guards --------------------------------------------

/**
 * Determines whether the Device WS client may attempt automatic reconnect.
 * MUST return false when `replacedByNewSession`, `sessionClosedByServer`,
 * `manualDisconnect`, or credentials are absent.
 */
export function shouldAutoReconnectDevice({
  manualDisconnect = false,
  replacedByNewSession = false,
  sessionClosedByServer = false,
  hasCredentials = false,
}) {
  if (manualDisconnect || replacedByNewSession || sessionClosedByServer || !hasCredentials) {
    return false;
  }
  return true;
}

/**
 * Exponential backoff delay (ms) capped at 30s.
 */
export function computeReconnectDelayMs(attempt, jitterRatio = 0) {
  const exp = Math.min(Math.max(0, Number(attempt) || 0), 5);
  const base = Math.min(30_000, 1000 * Math.pow(2, exp));
  const jitter = Math.round(base * 0.15 * Math.min(1, Math.max(0, jitterRatio)));
  return base + jitter;
}

// ---- Admin Validation, Role Grant Rules & Payload Builders -----------------

export function validateUsername(username) {
  return USERNAME_RE.test(String(username || '').trim());
}

export function validateDeviceCode(deviceCode) {
  return DEVICE_CODE_RE.test(String(deviceCode || '').trim());
}

export function validateOptionalSecret(secret) {
  const s = String(secret || '').trim();
  if (!s) return true; // blank => auto-generate
  return s.length >= 8 && s.length <= 128;
}

/**
 * Evaluates role grant rules matching `AdminService.java`:
 * - SECURITY_OPERATOR: building-wide grant only (`floorNumber` must be null)
 * - FLOOR_MANAGER: floor-scoped grant (`floorNumber` 1..10 required when granting)
 * - SYSTEM_ADMIN / EMPLOYEE: no separate grant needed/allowed
 */
export function evaluateRoleGrantRules(role, { autoGrant = false, floorNumber = null, forGrantApprove = false } = {}) {
  const r = String(role || '').toUpperCase();
  const parsedFloor = floorNumber === '' || floorNumber === null || floorNumber === undefined
    ? null
    : Number(floorNumber);
  const validFloor = parsedFloor !== null && Number.isInteger(parsedFloor) && parsedFloor >= 1 && parsedFloor <= 10;

  if (r === 'SECURITY_OPERATOR') {
    return {
      supportsAutoGrant: true,
      requiresFloor: false,
      canApproveGrant: true,
      effectiveFloorNumber: null,
      valid: true,
      errorKey: null,
    };
  }
  if (r === 'FLOOR_MANAGER') {
    const needsFloor = Boolean(autoGrant || forGrantApprove);
    return {
      supportsAutoGrant: true,
      requiresFloor: true,
      canApproveGrant: true,
      effectiveFloorNumber: validFloor ? parsedFloor : null,
      valid: !needsFloor || validFloor,
      errorKey: needsFloor && !validFloor ? 'errFloorRequired' : null,
    };
  }
  if (r === 'SYSTEM_ADMIN' || r === 'EMPLOYEE') {
    return {
      supportsAutoGrant: false,
      requiresFloor: false,
      canApproveGrant: false,
      effectiveFloorNumber: null,
      valid: !forGrantApprove,
      errorKey: forGrantApprove ? 'errRoleCannotGrant' : null,
    };
  }
  return {
    supportsAutoGrant: false,
    requiresFloor: false,
    canApproveGrant: false,
    effectiveFloorNumber: null,
    valid: false,
    errorKey: 'errRequiredFields',
  };
}

export function buildAdminUserCreatePayload({ username, role, password = '', autoGrant = false, floorNumber = null }) {
  const u = String(username || '').trim();
  if (!validateUsername(u)) throw new Error('errInvalidUsername');
  const r = String(role || '').toUpperCase();
  if (!VALID_ROLES.includes(r)) throw new Error('errRequiredFields');
  const pw = String(password || '').trim();
  if (!validateOptionalSecret(pw)) throw new Error('errInvalidSecret');

  const rules = evaluateRoleGrantRules(r, { autoGrant, floorNumber });
  if (!rules.valid) throw new Error(rules.errorKey || 'errRequiredFields');

  const payload = { username: u, role: r };
  if (pw) payload.password = pw;
  if (rules.supportsAutoGrant && autoGrant) {
    payload.autoGrant = true;
    if (rules.effectiveFloorNumber !== null) {
      payload.floorNumber = rules.effectiveFloorNumber;
    }
  }
  return payload;
}

export function buildAdminUserRolePayload({ username, role, autoGrant = false, floorNumber = null }) {
  const u = String(username || '').trim();
  if (!u) throw new Error('errRequiredFields');
  const r = String(role || '').toUpperCase();
  if (!VALID_ROLES.includes(r)) throw new Error('errRequiredFields');
  const rules = evaluateRoleGrantRules(r, { autoGrant, floorNumber });
  if (!rules.valid) throw new Error(rules.errorKey || 'errRequiredFields');

  const payload = { username: u, role: r };
  if (rules.supportsAutoGrant && autoGrant) {
    payload.autoGrant = true;
    if (rules.effectiveFloorNumber !== null) {
      payload.floorNumber = rules.effectiveFloorNumber;
    }
  }
  return payload;
}

export function buildAdminUserResetPayload({ username, password = '' }) {
  const u = String(username || '').trim();
  if (!u) throw new Error('errRequiredFields');
  const pw = String(password || '').trim();
  if (!validateOptionalSecret(pw)) throw new Error('errInvalidSecret');
  const payload = { username: u };
  if (pw) payload.password = pw;
  return payload;
}

export function buildAdminDeviceEnrollPayload({ deviceCode, floorNumber, zoneCode, secret = '' }) {
  const code = String(deviceCode || '').trim();
  if (!validateDeviceCode(code)) throw new Error('errInvalidDeviceCode');
  const floor = Number(floorNumber);
  if (!Number.isInteger(floor) || floor < 1 || floor > 10) throw new Error('errFloorRequired');
  const zone = String(zoneCode || '').trim().toUpperCase();
  if (!zone) throw new Error('errRequiredFields');
  const sec = String(secret || '').trim();
  if (!validateOptionalSecret(sec)) throw new Error('errInvalidSecret');

  const payload = { deviceCode: code, floorNumber: floor, zoneCode: zone };
  if (sec) payload.secret = sec;
  return payload;
}

export function buildAdminDeviceRotatePayload({ deviceCode, secret = '' }) {
  const code = String(deviceCode || '').trim();
  if (!code) throw new Error('errRequiredFields');
  const sec = String(secret || '').trim();
  if (!validateOptionalSecret(sec)) throw new Error('errInvalidSecret');
  const payload = { deviceCode: code };
  if (sec) payload.secret = sec;
  return payload;
}

export function buildAdminDevicesQueryUrl({ query = '', floor = '', onlyEnabled = false, limit = 200 } = {}) {
  const params = new URLSearchParams();
  const q = String(query || '').trim();
  if (q) params.set('query', q);
  if (floor !== '' && floor !== null && floor !== undefined && String(floor).toUpperCase() !== 'ALL') {
    params.set('floor', String(floor));
  }
  if (onlyEnabled) params.set('onlyEnabled', 'true');
  params.set('limit', String(limit || 200));
  return `/api/admin/devices?${params.toString()}`;
}

export function computeRollCallPercent(status) {
  const targeted = Number(status?.targeted || 0);
  const acked = Number(status?.userAcked || 0);
  if (targeted <= 0) return 0;
  return Math.min(100, Math.max(0, Math.round((acked / targeted) * 100)));
}

// ---- Phase 2: DB Reset & Remote Hardware Self-Test -------------------------

export const DB_RESET_MODES = ['FACTORY', 'HISTORY_ONLY'];

export const HW_TEST_COMPONENTS = [
  'ALL',
  'LED_RED',
  'LED_YELLOW',
  'LED_GREEN',
  'LED_ALL',
  'RGB',
  'BUZZER',
  'TFT',
  'TOUCH',
  'BUTTONS',
  'SENSORS',
  'FLASH',
  'EXIT',
];

/**
 * Validates and builds `POST /api/admin/db/reset` payload.
 * Requires exact case-sensitive `confirm === 'RESET'`.
 */
export function buildAdminDbResetPayload({ mode = 'FACTORY', confirm = '' } = {}) {
  const normMode = String(mode || 'FACTORY').trim().toUpperCase();
  if (!DB_RESET_MODES.includes(normMode)) {
    throw new Error('errInvalidResetMode');
  }
  if (confirm !== 'RESET') {
    throw new Error('errResetConfirmMismatch');
  }
  return { mode: normMode, confirm: 'RESET' };
}

/**
 * Validates and builds `POST /api/admin/devices/hw-test` payload.
 */
export function buildDeviceHwTestPayload({ deviceCode, component, durationMs = null } = {}) {
  const code = String(deviceCode || '').trim();
  if (!validateDeviceCode(code)) {
    throw new Error('errInvalidDeviceCode');
  }
  const comp = String(component || '').trim().toUpperCase();
  if (!HW_TEST_COMPONENTS.includes(comp)) {
    throw new Error('errInvalidHwComponent');
  }
  const payload = { deviceCode: code, component: comp };
  if (durationMs !== null && durationMs !== undefined && durationMs !== '') {
    const dur = Number(durationMs);
    if (Number.isFinite(dur) && dur > 0) {
      payload.durationMs = Math.min(10_000, Math.max(100, Math.round(dur)));
    }
  }
  return payload;
}

/**
 * Classifies a `POST /api/admin/devices/hw-test` response or error into a UI outcome.
 * Returns `{ badge: 'PASS'|'FAIL'|'OFFLINE'|'TIMEOUT', tone: 'ok'|'danger'|'warn', summary, durationMs, details }`.
 */
export function classifyHwTestOutcome(resultOrErr) {
  const code = String(resultOrErr?.code || resultOrErr?.data?.code || '').toUpperCase();
  const data = resultOrErr?.data || resultOrErr || {};
  const details = data?.details && typeof data.details === 'object' ? data.details : null;
  const durationMs = Number.isFinite(Number(data?.durationMs)) ? Number(data.durationMs) : null;

  if (code === 'DEVICE_OFFLINE') {
    return {
      badge: 'OFFLINE',
      tone: 'warn',
      summary: data.summary || resultOrErr?.message || 'Device is offline',
      durationMs,
      details,
    };
  }
  if (code === 'TIMEOUT') {
    return {
      badge: 'TIMEOUT',
      tone: 'warn',
      summary: data.summary || resultOrErr?.message || 'Device did not respond within 12s',
      durationMs,
      details,
    };
  }
  if (data.ok === true && data.passed === true) {
    return {
      badge: 'PASS',
      tone: 'ok',
      summary: data.summary || 'OK',
      durationMs,
      details,
    };
  }
  return {
    badge: 'FAIL',
    tone: 'danger',
    summary: data.summary || data.error || resultOrErr?.message || 'Hardware test failed',
    durationMs,
    details,
  };
}

/**
 * Extracts structured telemetry chips from `DEVICE_HW_TEST_RESULT.details`.
 */
export function extractHwTelemetryChips(details) {
  if (!details || typeof details !== 'object') return [];
  const chips = [];
  if (details.ky026Do !== undefined || details.ky026AoMv !== undefined) {
    let doStr = '';
    if (details.ky026Do !== undefined) {
      if (typeof details.ky026Do === 'string') {
        doStr = `DO=${details.ky026Do.trim().toUpperCase()}`;
      } else if (typeof details.ky026Do === 'number') {
        doStr = details.ky026Do === 0 ? 'DO=LOW (FLAME)' : 'DO=HIGH';
      } else {
        doStr = details.ky026Do ? 'DO=HIGH' : 'DO=LOW (FLAME)';
      }
    }
    const aoStr = details.ky026AoMv === undefined ? '' : `${details.ky026AoMv} mV`;
    chips.push({ key: 'KY-026', value: [doStr, aoStr].filter(Boolean).join(' / ') });
  }
  if (details.mq2AoMv !== undefined) {
    const parts = [`${details.mq2AoMv} mV`];
    if (details.mq2BaselineMv !== undefined) parts.push(`base ${details.mq2BaselineMv}`);
    if (details.mq2DeltaMv !== undefined) parts.push(`Δ${details.mq2DeltaMv}`);
    chips.push({ key: 'MQ-2', value: parts.join(' / ') });
  }
  if (details.flashUsedBytes !== undefined && details.flashTotalBytes !== undefined) {
    const usedKb = Math.round(Number(details.flashUsedBytes) / 1024);
    const totalKb = Math.round(Number(details.flashTotalBytes) / 1024);
    const okMark = details.flashOk === false ? 'FAIL' : 'OK';
    chips.push({ key: 'Flash', value: `${okMark} (${usedKb}/${totalKb} KB)` });
  } else if (details.flashOk !== undefined) {
    chips.push({ key: 'Flash', value: details.flashOk ? 'OK' : 'FAIL' });
  }
  if (details.inboxCount !== undefined) {
    chips.push({ key: 'Inbox', value: String(details.inboxCount) });
  }
  if (details.rssiDbm !== undefined) {
    chips.push({ key: 'Wi-Fi RSSI', value: `${details.rssiDbm} dBm` });
  }
  if (details.freeHeap !== undefined) {
    const heapKb = Math.round(Number(details.freeHeap) / 1024);
    const psramPart = details.freePsram !== undefined ? ` / PSRAM ${Math.round(Number(details.freePsram) / 1024)} KB` : '';
    chips.push({ key: 'Heap', value: `${heapKb} KB${psramPart}` });
  }
  if (details.touchCalibrated !== undefined) {
    chips.push({ key: 'Touch Cal', value: details.touchCalibrated ? 'NVS OK' : 'Default' });
  }
  if (details.btnAck !== undefined || details.btnSos !== undefined || details.btnBoot !== undefined) {
    chips.push({
      key: 'Buttons',
      value: `ACK:${details.btnAck ? 1 : 0} SOS:${details.btnSos ? 1 : 0} BOOT:${details.btnBoot ? 1 : 0}`,
    });
  }
  return chips;
}

// ---- Unified Audit Filters & Off-LAN Notification Helpers ------------------

export const AUDIT_TIME_PRESETS = ['all', 'today', 'this_week', 'this_month', 'last_7d', 'last_30d', 'custom'];
export const AUDIT_INCIDENT_TYPES = [
  'ALL',
  'FIRE',
  'GAS_LEAK',
  'EVAC_SOS',
  'SECURITY',
  'INFRASTRUCTURE',
  'ALL_CLEAR',
  'OFFSITE',
  'ADMIN_SECURITY',
];
export const AUDIT_SEVERITIES = ['ALL', 'CRITICAL', 'EMERGENCY', 'WARNING', 'INFO'];
export const OFFSITE_CHANNELS = ['ALL', 'RELAY', 'TELEGRAM', 'EMAIL', 'WEBHOOK'];
export const OFFSITE_PRIORITIES = ['INFO', 'WARNING', 'EMERGENCY', 'CRITICAL'];
export const OFFSITE_AUDIENCES = ['ALL', 'ADMIN_OPERATOR_ONLY'];

const YMD_RE = /^(\d{4})-(\d{2})-(\d{2})$/;

function parseLocalYmd(value) {
  if (value instanceof Date && !Number.isNaN(value.getTime())) {
    return { y: value.getFullYear(), m: value.getMonth(), d: value.getDate() };
  }
  const s = String(value ?? '').trim();
  const m = YMD_RE.exec(s);
  if (!m) return null;
  const y = Number(m[1]);
  const mo = Number(m[2]) - 1;
  const d = Number(m[3]);
  const check = new Date(y, mo, d, 0, 0, 0, 0);
  if (check.getFullYear() !== y || check.getMonth() !== mo || check.getDate() !== d) return null;
  return { y, m: mo, d };
}

/**
 * Computes exact local day boundaries (`00:00:00.000` .. `23:59:59.999`) converted
 * to UTC ISO-8601 strings for `all | today | this_week | this_month | last_7d | last_30d | custom`.
 */
export function computeDatePresetRange(preset, nowDate = new Date(), customFrom = '', customTo = '') {
  const key = String(preset || 'all').trim().toLowerCase();
  if (!key || key === 'all') return { from: null, to: null };

  const base = nowDate instanceof Date && !Number.isNaN(nowDate.getTime())
    ? nowDate
    : new Date(nowDate ?? Date.now());
  const safeNow = Number.isNaN(base.getTime()) ? new Date() : base;
  const y = safeNow.getFullYear();
  const m = safeNow.getMonth();
  const d = safeNow.getDate();

  const dayStart = (yy, mm, dd) => new Date(yy, mm, dd, 0, 0, 0, 0);
  const dayEnd = (yy, mm, dd) => new Date(yy, mm, dd, 23, 59, 59, 999);

  if (key === 'today') {
    return { from: dayStart(y, m, d).toISOString(), to: dayEnd(y, m, d).toISOString() };
  }
  if (key === 'this_week') {
    const daysSinceMonday = (safeNow.getDay() + 6) % 7;
    return { from: dayStart(y, m, d - daysSinceMonday).toISOString(), to: dayEnd(y, m, d).toISOString() };
  }
  if (key === 'this_month') {
    return { from: dayStart(y, m, 1).toISOString(), to: dayEnd(y, m, d).toISOString() };
  }
  if (key === 'last_7d') {
    return { from: dayStart(y, m, d - 6).toISOString(), to: dayEnd(y, m, d).toISOString() };
  }
  if (key === 'last_30d') {
    return { from: dayStart(y, m, d - 29).toISOString(), to: dayEnd(y, m, d).toISOString() };
  }
  if (key === 'custom') {
    const f = parseLocalYmd(customFrom);
    const tEnd = parseLocalYmd(customTo);
    if (!f && !tEnd) return { from: null, to: null };
    let start = f ? dayStart(f.y, f.m, f.d) : null;
    let end = tEnd ? dayEnd(tEnd.y, tEnd.m, tEnd.d) : null;
    if (start && end && start.getTime() > end.getTime()) {
      start = dayStart(tEnd.y, tEnd.m, tEnd.d);
      end = dayEnd(f.y, f.m, f.d);
    }
    return { from: start ? start.toISOString() : null, to: end ? end.toISOString() : null };
  }
  return { from: null, to: null };
}

/**
 * Builds URLSearchParams for `GET /api/admin/audit` and `GET /api/admin/audit/export.csv`.
 */
export function buildAuditQueryParams(filters = {}) {
  const f = filters && typeof filters === 'object' ? filters : {};
  const params = new URLSearchParams();
  const forExport = Boolean(f.forExport);

  if (!forExport) {
    if (f.limit !== undefined && f.limit !== null && f.limit !== '') {
      const n = Number(f.limit);
      if (Number.isFinite(n)) {
        params.set('limit', String(Math.max(1, Math.min(500, Math.trunc(n)))));
      }
    }
    if (f.offset !== undefined && f.offset !== null && f.offset !== '') {
      const off = Number(f.offset);
      if (Number.isFinite(off) && off > 0) params.set('offset', String(Math.trunc(off)));
    }
  }

  const action = String(f.action || '').trim().toUpperCase();
  if (action && action !== 'ALL') params.set('action', action);

  const outcome = String(f.outcome || '').trim().toUpperCase();
  if (outcome && outcome !== 'ALL') params.set('outcome', outcome);

  const query = String(f.query || '').trim();
  if (query) params.set('query', query);

  if (typeof f.excludeDuplicates === 'boolean') {
    params.set('excludeDuplicates', f.excludeDuplicates ? 'true' : 'false');
  }

  let fromIso = typeof f.from === 'string' && f.from.trim() ? f.from.trim() : null;
  let toIso = typeof f.to === 'string' && f.to.trim() ? f.to.trim() : null;
  if (!fromIso && !toIso && f.preset && String(f.preset).toLowerCase() !== 'all') {
    const range = computeDatePresetRange(f.preset, f.nowDate, f.customFrom, f.customTo);
    fromIso = range.from;
    toIso = range.to;
  }
  if (fromIso) params.set('from', fromIso);
  if (toIso) params.set('to', toIso);

  const incidentType = String(f.incidentType || '').trim().toUpperCase();
  if (incidentType && incidentType !== 'ALL') params.set('incidentType', incidentType);

  const severity = String(f.severity || '').trim().toUpperCase();
  if (severity && severity !== 'ALL') params.set('severity', severity);

  const floorRaw = String(f.floorNumber ?? '').trim();
  if (floorRaw && floorRaw.toUpperCase() !== 'ALL') {
    const fn = Number(floorRaw);
    if (Number.isInteger(fn) && fn >= 1 && fn <= 10) params.set('floorNumber', String(fn));
  }

  return params;
}

export function computeAuditSeverityCounts(data) {
  const counts = { CRITICAL: 0, EMERGENCY: 0, WARNING: 0, INFO: 0 };
  const raw = data?.severityCounts;
  if (raw && typeof raw === 'object') {
    for (const k of ['CRITICAL', 'EMERGENCY', 'WARNING', 'INFO']) {
      const n = Number(raw[k]);
      counts[k] = Number.isFinite(n) && n >= 0 ? Math.trunc(n) : 0;
    }
    return counts;
  }
  const rows = Array.isArray(data?.audit) ? data.audit : [];
  for (const row of rows) {
    const sev = String(row?.severity || 'INFO').trim().toUpperCase();
    if (Object.prototype.hasOwnProperty.call(counts, sev)) counts[sev] += 1;
    else counts.INFO += 1;
  }
  return counts;
}

export function parseOffsiteList(raw) {
  if (Array.isArray(raw)) {
    return [...new Set(raw.map((x) => String(x ?? '').trim()).filter(Boolean))];
  }
  return [...new Set(
    String(raw ?? '')
      .split(/[\r\n,;]+/)
      .map((s) => s.trim())
      .filter(Boolean)
  )];
}

/**
 * Builds POST /api/admin/offsite/config payload cleanly; omits blank secrets
 * so the server preserves stored credentials.
 */
export function buildOffsiteConfigPayload(form = {}, { rotateRelayKey = false } = {}) {
  const f = form && typeof form === 'object' ? form : {};
  const minPrio = String(f.minPriority || 'INFO').trim().toUpperCase();
  const safeMinPrio = OFFSITE_PRIORITIES.includes(minPrio) ? minPrio : 'INFO';
  const rawAud = String(f.relay?.audience || 'ALL').trim().toUpperCase();
  const safeAud = OFFSITE_AUDIENCES.includes(rawAud) ? rawAud : 'ALL';
  const rawPort = Number(f.smtp?.port);
  const safePort = Number.isInteger(rawPort) && rawPort >= 1 && rawPort <= 65535 ? rawPort : 587;

  const relay = {
    enabled: Boolean(f.relay?.enabled),
    baseUrl: String(f.relay?.baseUrl || '').trim() || 'https://ntfy.sh',
    topic: String(f.relay?.topic || '').trim(),
    audience: safeAud,
  };

  const telegram = {
    enabled: Boolean(f.telegram?.enabled),
    chatIds: parseOffsiteList(f.telegram?.chatIds),
  };
  const tgToken = String(f.telegram?.botToken || '').trim();
  if (tgToken && !f.clearTelegramToken) telegram.botToken = tgToken;

  const smtp = {
    enabled: Boolean(f.smtp?.enabled),
    host: String(f.smtp?.host || '').trim(),
    port: safePort,
    startTls: f.smtp?.startTls !== false,
    username: String(f.smtp?.username || '').trim(),
    from: String(f.smtp?.from || '').trim(),
    recipients: parseOffsiteList(f.smtp?.recipients),
  };
  const smtpPass = String(f.smtp?.password || '');
  if (smtpPass.trim() && !f.clearSmtpPassword) smtp.password = smtpPass;

  const webhook = {
    enabled: Boolean(f.webhook?.enabled),
    url: String(f.webhook?.url || '').trim(),
  };
  const whSecret = String(f.webhook?.secret || '');
  if (whSecret.trim() && !f.clearWebhookSecret) webhook.secret = whSecret;

  const payload = {
    enabled: Boolean(f.enabled),
    minPriority: safeMinPrio,
    includeSos: f.includeSos !== false,
    includeFacility: f.includeFacility !== false,
    includeCancelAndAllClear: f.includeCancelAndAllClear !== false,
    allowInDrill: f.allowInDrill !== false,
    wanPublicUrl: String(f.wanPublicUrl || '').trim(),
    relay,
    telegram,
    smtp,
    webhook,
  };

  if (rotateRelayKey || f.rotateRelayKey) payload.rotateRelayKey = true;
  if (f.clearTelegramToken) payload.clearTelegramToken = true;
  if (f.clearSmtpPassword) payload.clearSmtpPassword = true;
  if (f.clearWebhookSecret) payload.clearWebhookSecret = true;
  return payload;
}
