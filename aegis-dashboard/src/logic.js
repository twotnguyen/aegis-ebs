// ---------------------------------------------------------------------------
// Aegis EBS — pure dashboard logic helpers (headless / node --test safe).
//
// Exports:
//  - ZONE_LABELS / zoneLabelFor / parseZoneCode (40 real office room names)
//  - alertCoversZone / alertVisualKind / isAlertPending / resolveZoneVisualState
//  - alertScopeLabel
//  - createAdminSessionClient / classifyBridgeError (single-flight login + 401 retry)
//  - buildAdminGrantPayload
//  - shouldPollRollCall / classifyRollCallStatus
//  - computeTargetFps / computePixelRatio / readEcoGpuPref / writeEcoGpuPref
//  - createOperatorSessionClient
//  - extractHealthBadges / formatAuditChainStatus
// ---------------------------------------------------------------------------

import { SEVERITIES, deriveSeverity } from './data.js';

const ZONE_CODE_RE = /^F(\d{1,2})-([A-D])$/i;
const SINGLE_ZONE_RE = /^([A-D])$/i;

/** 40 real office room labels matching ServerStore.officeZoneLabel() verbatim. */
export const ZONE_LABELS = Object.freeze({
  'F01-A': 'Sảnh lễ tân & Cửa chính',
  'F01-B': 'Phòng trực An ninh',
  'F01-C': 'Phòng Kỹ thuật điện & UPS',
  'F01-D': 'Khu thang máy & Hầm xe',
  'F02-A': 'Khu Dịch vụ khách hàng',
  'F02-B': 'Phòng Hành chính & Pháp lý',
  'F02-C': 'Phòng họp lớn 2C',
  'F02-D': 'Khu tiếp khách & Thang bộ B',
  'F03-A': 'Phòng Kế toán & Tài chính',
  'F03-B': 'Phòng Nhân sự (HR)',
  'F03-C': 'Phòng lưu trữ hồ sơ',
  'F03-D': 'Khu Pantry tầng 3',
  'F04-A': 'Phòng Marketing & Truyền thông',
  'F04-B': 'Phòng Thiết kế sáng tạo',
  'F04-C': 'Studio & Phòng họp 4C',
  'F04-D': 'Khu nghỉ giải lao tầng 4',
  'F05-A': 'Phòng Kỹ thuật & Hành lang A',
  'F05-B': 'Văn phòng Kinh doanh',
  'F05-C': 'Phòng họp 5C',
  'F05-D': 'Khu Pantry & Thang bộ B',
  'F06-A': 'Phòng Phát triển Phần mềm A',
  'F06-B': 'Phòng Kiểm thử (QA/QC)',
  'F06-C': 'Phòng Lab Thiết bị IoT',
  'F06-D': 'Khu sinh hoạt chung tầng 6',
  'F07-A': 'Phòng Vận hành Hệ thống (IT Ops)',
  'F07-B': 'Phòng An ninh mạng (SOC)',
  'F07-C': 'Phòng họp kỹ thuật 7C',
  'F07-D': 'Khu hành lang & Thang bộ B',
  'F08-A': 'Khối Nghiên cứu & Phát triển (R&D)',
  'F08-B': 'Phòng Phân tích Dữ liệu',
  'F08-C': 'Phòng Đào tạo nội bộ',
  'F08-D': 'Khu Pantry tầng 8',
  'F09-A': 'Hội trường lớn tầng 9',
  'F09-B': 'Phòng Hội thảo & Tiếp đón',
  'F09-C': 'Phòng Điều khiển Âm thanh',
  'F09-D': 'Sảnh chờ & Lối thoát hiểm B',
  'F10-A': 'Văn phòng Ban Giám đốc',
  'F10-B': 'Phòng họp Hội đồng',
  'F10-C': 'Trung tâm Dữ liệu (Server Room)',
  'F10-D': 'Lối lên sân thượng & Kỹ thuật',
});

export function parseZoneCode(zoneCode) {
  if (typeof zoneCode !== 'string') return null;
  const m = ZONE_CODE_RE.exec(zoneCode.trim());
  if (!m) return null;
  return { floorNumber: Number(m[1]), zoneLetter: m[2].toUpperCase() };
}

export function zoneLabelFor(zoneCode, explicitLabel) {
  if (typeof explicitLabel === 'string' && explicitLabel.trim()) return explicitLabel.trim();
  if (typeof zoneCode !== 'string') return '';
  return ZONE_LABELS[zoneCode.trim().toUpperCase()] ?? '';
}

// --- V-P0-3: alert scope + 3D zone visual state resolution -------------------

const ALERT_KIND_RANK = { all_clear: 0, info: 1, warning: 2, critical: 3 };

function normalizeScopeZone(rawZone, scopeFloor) {
  const s = typeof rawZone === 'string' ? rawZone.trim().toUpperCase() : '';
  if (!s || s === 'ALL') return '';
  if (ZONE_CODE_RE.test(s)) return s;
  if (SINGLE_ZONE_RE.test(s) && Number.isFinite(scopeFloor) && scopeFloor > 0) {
    return `F${String(scopeFloor).padStart(2, '0')}-${s}`;
  }
  return s;
}

/**
 * Returns true if `alert` covers `zone`.
 * Scope rules (with safe fallback for legacy/mock alerts):
 *   scopeFloor = alert.scopeFloorNumber ?? alert.floorNumber
 *   scopeZone  = alert.scopeZoneCode ?? alert.zoneCode
 *   covers iff scopeFloor === 0, or (scopeFloor === zone.floorNumber && !scopeZone),
 *   or scopeZone === zone.zoneCode.
 */
export function alertCoversZone(alert, zone) {
  if (!alert || !zone) return false;
  const zCode = typeof zone.zoneCode === 'string' ? zone.zoneCode.trim().toUpperCase() : '';
  const parsed = parseZoneCode(zCode);
  const zFloor = Number.isFinite(zone.floorNumber) ? zone.floorNumber : (parsed?.floorNumber ?? null);

  const rawFloor = alert.scopeFloorNumber ?? alert.floorNumber;
  const scopeFloor = typeof rawFloor === 'number' && Number.isFinite(rawFloor) ? rawFloor : null;
  const rawZone = alert.scopeZoneCode ?? alert.zoneCode;
  const scopeZone = normalizeScopeZone(rawZone, scopeFloor);

  if (scopeZone && zCode && scopeZone === zCode) return true;
  if (scopeFloor === 0 && !scopeZone) return true;
  if (scopeFloor !== null && scopeFloor > 0 && !scopeZone && zFloor !== null && scopeFloor === zFloor) {
    return true;
  }
  return false;
}

/** Visual tier for an active alert: 'all_clear' | 'critical' | 'warning' | 'info'. */
export function alertVisualKind(alert) {
  if (!alert) return 'info';
  const cat = String(alert.category ?? '').trim().toUpperCase();
  if (cat === 'ALL_CLEAR') return 'all_clear';
  const prio = String(alert.priority ?? '').trim().toUpperCase();
  if (prio === 'CRITICAL' || prio === 'EMERGENCY') return 'critical';
  if (prio === 'WARNING') return 'warning';
  if (prio === 'INFO') return 'info';
  // Legacy / mock fallback when priority is absent
  const sev = String(alert.severity ?? '').trim().toLowerCase();
  if (sev === 'critical') return 'critical';
  if (sev === 'warning') return 'warning';
  if (sev === 'info') return 'info';
  return 'warning';
}

/**
 * True when an alert has NOT yet finished human confirmation (or still has failures).
 * ALL_CLEAR is always calm (never pending alarm).
 * Legacy/mock alerts lacking targeted/userAcknowledged counts are treated as pending.
 */
export function isAlertPending(alert) {
  if (!alert) return false;
  if (alertVisualKind(alert) === 'all_clear') return false;
  const hasTargeted = typeof alert.targeted === 'number' && Number.isFinite(alert.targeted);
  const hasUserAck = typeof alert.userAcknowledged === 'number' && Number.isFinite(alert.userAcknowledged);
  if (!hasTargeted || !hasUserAck) return true;
  const targeted = alert.targeted;
  const userAck = alert.userAcknowledged;
  const failed = typeof alert.failed === 'number' && Number.isFinite(alert.failed) ? alert.failed : 0;
  if (targeted <= 0) return true;
  return userAck < targeted || failed > 0;
}

/**
 * Combine base status/1 zone counters with activeAlerts[] to determine the 3D
 * visual severity, strobe/pulse/beacon flags, and covering alert metadata.
 */
export function resolveZoneVisualState(zone, activeAlerts) {
  const z = zone || {};
  const baseSeverity = SEVERITIES.includes(z.severity) ? z.severity : deriveSeverity(z);
  const list = Array.isArray(activeAlerts) ? activeAlerts : [];
  const coveringAlerts = list.filter((a) => alertCoversZone(a, z));

  const allClearAlerts = [];
  const pendingAlerts = [];
  const confirmedAlerts = [];
  for (const a of coveringAlerts) {
    const kind = alertVisualKind(a);
    if (kind === 'all_clear') allClearAlerts.push(a);
    else if (isAlertPending(a)) pendingAlerts.push(a);
    else confirmedAlerts.push(a);
  }

  let primaryPending = null;
  let pendingRank = 0;
  for (const a of pendingAlerts) {
    const r = ALERT_KIND_RANK[alertVisualKind(a)] ?? 1;
    if (r > pendingRank) {
      pendingRank = r;
      primaryPending = a;
    }
  }
  const pendingKind = primaryPending ? alertVisualKind(primaryPending) : null;

  let severity = baseSeverity;
  let pulse = baseSeverity === 'critical';
  let strobe = baseSeverity === 'critical';
  let beacon = baseSeverity === 'warning' || baseSeverity === 'critical';
  let beaconSeverity = baseSeverity;
  let allClear = false;

  if (pendingKind === 'critical') {
    severity = 'critical';
    pulse = true;
    strobe = true;
    beacon = true;
    beaconSeverity = 'critical';
  } else if (pendingKind === 'warning') {
    if (baseSeverity === 'critical') {
      severity = 'critical';
      pulse = true;
      strobe = true;
      beacon = true;
      beaconSeverity = 'critical';
    } else {
      severity = 'warning';
      pulse = false;
      strobe = false;
      beacon = true;
      beaconSeverity = 'warning';
    }
  } else if (pendingKind === 'info') {
    if (baseSeverity === 'critical') {
      severity = 'critical';
      pulse = true;
      strobe = true;
      beacon = true;
      beaconSeverity = 'critical';
    } else if (baseSeverity === 'warning') {
      severity = 'warning';
      pulse = false;
      strobe = false;
      beacon = true;
      beaconSeverity = 'warning';
    } else {
      severity = 'info';
      pulse = false;
      strobe = false;
      beacon = true;
      beaconSeverity = 'info';
    }
  } else if (allClearAlerts.length > 0 || confirmedAlerts.length > 0) {
    // All active alerts covering this zone are confirmed (ACK_USER >= targeted && failed === 0)
    // or ALL_CLEAR → calm safe green for online zones; offline stays offline.
    allClear = allClearAlerts.length > 0;
    const isOnline = (Number(z.online) || 0) > 0 || baseSeverity !== 'offline';
    severity = isOnline ? 'online' : 'offline';
    pulse = false;
    strobe = false;
    beacon = false;
    beaconSeverity = severity;
  }

  return {
    severity,
    baseSeverity,
    pulse,
    strobe,
    beacon,
    beaconSeverity,
    allClear,
    hasPendingAlert: Boolean(primaryPending),
    primaryAlert: primaryPending ?? allClearAlerts[0] ?? confirmedAlerts[0] ?? null,
    coveringAlerts,
    pendingAlerts,
  };
}

/** Human-readable scope label for an alert (building / floor / zone). */
export function alertScopeLabel(alert) {
  if (!alert) return '–';
  const rawFloor = alert.scopeFloorNumber ?? alert.floorNumber;
  const scopeFloor = typeof rawFloor === 'number' && Number.isFinite(rawFloor) ? rawFloor : null;
  const scopeZone = normalizeScopeZone(alert.scopeZoneCode ?? alert.zoneCode, scopeFloor);
  if (scopeZone) return scopeZone;
  if (scopeFloor === 0) return 'ALL';
  if (scopeFloor != null && scopeFloor > 0) return `F${String(scopeFloor).padStart(2, '0')}`;
  return alert.zoneCode || 'ALL';
}

// --- V-P1-7: Admin single-flight login + 401 retry + error classification ----

/**
 * Classify fetch / bridge errors without misreporting HTTP 4xx/5xx as "Bridge offline".
 */
export function classifyBridgeError(err) {
  if (!err) return { kind: 'unknown', status: null, code: null, detail: '', message: '' };
  if (err.name === 'AbortError' || err.isTimeout) {
    return {
      kind: 'timeout',
      status: null,
      code: 'TIMEOUT',
      detail: err.message || 'timeout',
      message: err.message || 'timeout',
    };
  }
  if (typeof err.status === 'number' && Number.isFinite(err.status)) {
    return {
      kind: 'http',
      status: err.status,
      code: err.code ?? null,
      detail: err.detail ?? err.message ?? `HTTP ${err.status}`,
      retryAfterSeconds: err.retryAfterSeconds ?? null,
      message: err.message ?? `HTTP ${err.status}`,
    };
  }
  if (err instanceof TypeError || err.name === 'NetworkError') {
    return {
      kind: 'offline',
      status: null,
      code: 'NETWORK_ERROR',
      detail: err.message ?? '',
      message: err.message ?? 'Network error',
    };
  }
  return {
    kind: 'unknown',
    status: null,
    code: err.code ?? null,
    detail: err.message ?? String(err),
    message: err.message ?? String(err),
  };
}

/**
 * Coalesces concurrent admin logins behind one shared in-flight promise (`loginInFlight`)
 * and performs at most 1 clean re-login retry on HTTP 401.
 */
export function createAdminSessionClient({
  fetchFn,
  getCredentials,
  loginPath = '/api/admin/login',
  logoutPath = '/api/admin/logout',
  onSessionChange,
}) {
  let token = null;
  let loginInFlight = null;
  let sessionGen = 0;

  function notify() {
    try {
      onSessionChange?.(Boolean(token));
    } catch { /* listener errors must not break requests */ }
  }

  function invalidateToken(expectedToken) {
    if (expectedToken === undefined || token === expectedToken) {
      const changed = token !== null;
      token = null;
      if (changed) notify();
    }
  }

  async function ensureLogin() {
    if (token) return token;
    if (!loginInFlight) {
      const gen = sessionGen;
      loginInFlight = (async () => {
        const creds = getCredentials?.() ?? {};
        const username = String(creds.username ?? '').trim();
        const password = String(creds.password ?? '');
        if (!username || !password) {
          const err = new Error('SYSTEM_ADMIN credentials required');
          err.status = 401;
          err.code = 'MISSING_CREDENTIALS';
          err.detail = 'SYSTEM_ADMIN credentials required';
          throw err;
        }
        const data = await fetchFn(loginPath, { username, password }, {});
        if (!data?.token) {
          const err = new Error('Admin login returned no session token');
          err.status = 401;
          err.code = 'NO_TOKEN';
          err.detail = 'Admin login returned no session token';
          throw err;
        }
        if (gen !== sessionGen) {
          try { await fetchFn(logoutPath, {}, { Authorization: `Bearer ${data.token}` }); } catch { /* best-effort */ }
          const err = new Error('Admin session cancelled');
          err.status = 401;
          err.code = 'SESSION_CANCELLED';
          throw err;
        }
        token = data.token;
        notify();
        return token;
      })().finally(() => {
        loginInFlight = null;
      });
    }
    return loginInFlight;
  }

  async function request(path, body, retry = true) {
    const usedToken = await ensureLogin();
    try {
      return await fetchFn(path, body, { Authorization: `Bearer ${usedToken}` });
    } catch (err) {
      if (err?.status === 401) {
        invalidateToken(usedToken);
        if (retry) {
          await ensureLogin();
          return request(path, body, false);
        }
      }
      throw err;
    }
  }

  async function logout() {
    const prevToken = token;
    sessionGen += 1;
    const changed = token !== null;
    token = null;
    if (changed) notify();
    if (!prevToken) return false;
    try {
      await fetchFn(logoutPath, {}, { Authorization: `Bearer ${prevToken}` });
    } catch { /* best-effort logout */ }
    return true;
  }

  return {
    request,
    ensureLogin,
    invalidateToken,
    logout,
    getToken: () => token,
    hasToken: () => Boolean(token),
  };
}

// --- V-P1-9 + P2: Admin Grant payload & Roll-Call helpers --------------------

/**
 * Build POST /api/admin/grants/approve payload from the dropdown selection.
 * Sends floorNumber (1..10) and also attaches floorId if known from /api/templates.
 */
export function buildAdminGrantPayload({ username, buildingId, floorValue, floors = [], scope = 'PUBLISH' }) {
  const payload = {
    username: String(username ?? '').trim(),
    buildingId: String(buildingId ?? '').trim(),
    scope: scope || 'PUBLISH',
  };
  const raw = String(floorValue ?? '').trim();
  if (!raw || raw.toUpperCase() === 'ALL') return payload;
  const num = Number(raw);
  if (Number.isInteger(num) && num >= 1 && num <= 100) {
    payload.floorNumber = num;
    if (Array.isArray(floors)) {
      const match = floors.find((f) => Number(f?.floorNumber) === num);
      const fid = match?.floorId ?? match?.id;
      if (typeof fid === 'string' && fid.trim()) payload.floorId = fid.trim();
    }
  } else {
    // Fallback if a raw floorId string is ever passed directly (e.g. table row re-approve)
    payload.floorId = raw;
  }
  return payload;
}

const TERMINAL_ALERT_STATES = new Set(['CANCELLED', 'EXPIRED', 'RESOLVED', 'CLOSED', 'ALL_CLEAR']);

/** Roll-Call auto-poll cadence (ms). 5 s keeps /api/alert-status load low. */
export const ROLLCALL_POLL_MS = 5000;

const ROLLCALL_TERMINAL_HTTP = new Set([401, 403, 404, 429]);

/** True iff a Roll-Call poll error must stop the timer (auth, not-found, rate-limit). */
export function isRollCallTerminalError(err) {
  return ROLLCALL_TERMINAL_HTTP.has(err?.status);
}

/**
 * Wipe every cached admin view when the operator account changes, so switching
 * from `admin` to `secops` never shows the previous devices/overview/fleet.
 */
export function resetAdminStateForAccountChange(state) {
  state.token = null;
  state.loaded = false;
  state.overview = null;
  state.fleet = null;
  state.users = [];
  state.grants = [];
  state.devices = [];
  state.devicesTotal = 0;
  state.devicesTruncated = false;
  state.audit = [];
  state.auditTotal = 0;
  state.auditSeverityCounts = { CRITICAL: 0, EMERGENCY: 0, WARNING: 0, INFO: 0 };
  state.auditVerify = null;
  state.offsiteConfig = null;
  state.offsiteDispatches = [];
  state.offsiteTestResult = null;
  state.offsiteFeedback = null;
  return state;
}

/**
 * Build GET /api/admin/devices URL with optional search query and floor filter.
 */
export function buildAdminDevicesUrl(
  basePath = '/api/admin/devices',
  { onlyEnabled = true, limit = 200, query = '', floor = '' } = {},
) {
  const params = new URLSearchParams();
  params.set('onlyEnabled', onlyEnabled ? 'true' : 'false');
  const safeLimit = Number.isFinite(Number(limit)) ? Math.max(1, Math.min(500, Math.trunc(Number(limit)))) : 200;
  params.set('limit', String(safeLimit));
  const q = String(query ?? '').trim();
  if (q) params.set('query', q);
  const f = String(floor ?? '').trim();
  if (f && f.toUpperCase() !== 'ALL') {
    const fn = Number(f);
    if (Number.isInteger(fn) && fn >= 1 && fn <= 100) params.set('floor', String(fn));
    else params.set('floor', f);
  }
  return `${basePath}?${params.toString()}`;
}

/**
 * Format Admin Devices count / truncation summary cleanly for VI & EN.
 */
export function formatAdminDevicesSummary(
  { returnedCount = 0, totalCount, truncated = false } = {},
  translate,
) {
  const shown = Number.isFinite(Number(returnedCount)) ? Math.max(0, Math.trunc(Number(returnedCount))) : 0;
  const rawTotal = totalCount != null && Number.isFinite(Number(totalCount))
    ? Math.max(0, Math.trunc(Number(totalCount)))
    : shown;
  const total = Math.max(rawTotal, shown);
  const isTruncated = Boolean(truncated) || shown < total;
  const text = translate(
    isTruncated ? 'admin.devices.summaryTruncated' : 'admin.devices.summary',
    { shown, total },
  );
  return { text, isTruncated, shown, total };
}

/** True iff the Roll-Call auto-poller (every ROLLCALL_POLL_MS) should run. */
export function shouldPollRollCall({ activeTab, alertId, alertState, isAllClear } = {}) {
  if (activeTab !== 'operator') return false;
  if (typeof alertId !== 'string' || !alertId.trim()) return false;
  if (isAllClear) return false;
  const state = String(alertState ?? 'ACTIVE').trim().toUpperCase();
  if (TERMINAL_ALERT_STATES.has(state)) return false;
  return true;
}

/**
 * Separate CANCELLED/EXPIRED/ALL_CLEAR roll-call state from genuinely unconfirmed
 * devices so CANCELLED or ALL_CLEAR devices are never listed under "unconfirmed".
 */
export function classifyRollCallStatus(st) {
  const state = String(st?.state ?? 'ACTIVE').trim().toUpperCase();
  const isAllClear = Boolean(st?.allClear)
    || state === 'ALL_CLEAR'
    || String(st?.category ?? '').trim().toUpperCase() === 'ALL_CLEAR';
  const isCancelled = !isAllClear && state === 'CANCELLED';
  const isExpired = !isAllClear && state === 'EXPIRED';
  const raw = Array.isArray(st?.unconfirmed) ? st.unconfirmed : [];
  const cancelledDevices = isAllClear
    ? []
    : raw.filter((d) => String(d?.state ?? '').trim().toUpperCase() === 'CANCELLED');
  const unconfirmed = (isAllClear || isCancelled)
    ? []
    : raw.filter((d) => String(d?.state ?? '').trim().toUpperCase() !== 'CANCELLED');
  return {
    state: isAllClear ? 'ALL_CLEAR' : (state || 'ACTIVE'),
    isAllClear,
    isCancelled,
    isExpired,
    shouldStopPolling: isAllClear || TERMINAL_ALERT_STATES.has(state),
    unconfirmed,
    cancelledDevices,
  };
}

/** Pick localized SOP template title & body for lang ('vi' | 'en') with safe fallback. */
export function pickTemplateTexts(tpl, lang = 'vi') {
  if (!tpl || typeof tpl !== 'object') return { title: '', body: '' };
  const isEn = lang === 'en';
  const title = (isEn
    ? (tpl.titleEn || tpl.titleVi)
    : (tpl.titleVi || tpl.titleEn)) || tpl.code || '';
  const body = (isEn
    ? (tpl.bodyEn || tpl.bodyVi)
    : (tpl.bodyVi || tpl.bodyEn)) || '';
  return { title: String(title), body: String(body) };
}

/** Build localized SOS escalation prefill strings via i18n translate function `t`. */
export function buildSosEscalation(report, translate) {
  const zc = String(report?.zoneCode ?? '').trim();
  const label = zoneLabelFor(zc, report?.zoneLabel);
  const room = zc && label ? `${zc} (${label})` : (zc || label || '–');
  const device = String(report?.deviceCode ?? '–');
  const note = typeof report?.note === 'string' ? report.note.trim() : '';
  return {
    room,
    title: translate('sos.escalateTitle', { room }),
    instruction: note
      ? translate('sos.escalateInstructionNote', { device, note })
      : translate('sos.escalateInstruction', { device }),
    log: translate('sos.escalateLog', { device, room }),
  };
}

const FLOOR_PREFIX_RE = /^F\d{1,2}-/i;

/**
 * Format the Room / Zone table column concisely without duplicating the floor
 * prefix when `zoneCode` already begins with `F05-` (e.g. `F05-A · Room`).
 */
export function formatRoomColumn({ floorNumber, zoneCode, zoneLabel } = {}) {
  const zc = typeof zoneCode === 'string' ? zoneCode.trim() : '';
  const label = zoneLabelFor(zc, zoneLabel);
  if (zc && FLOOR_PREFIX_RE.test(zc)) {
    return label ? `${zc} · ${label}` : zc;
  }
  const hasFloor = Number.isFinite(Number(floorNumber)) && Number(floorNumber) > 0;
  const parts = [];
  if (hasFloor) parts.push(`F${Number(floorNumber)}`);
  if (zc) parts.push(zc);
  if (label) parts.push(label);
  return parts.length ? parts.join(' · ') : '–';
}

// --- Tier-2: Eco GPU adaptive frame pacing & pixel ratio ---------------------

export const ECO_GPU_STORAGE_KEY = 'aegis.ecoGpu';

/**
 * Pure frame-budget selector for the 3D digital twin render loop.
 *  - hidden=true -> 0 FPS (pause completely, skip renderer.render())
 *  - eco=false   -> 60 FPS (full native rAF rate)
 *  - eco=true:
 *      - panelOpen && !replaying && !interacting -> 2 FPS (overlay tab covers 3D)
 *      - interacting || activeAlerts || replaying -> 30 FPS
 *      - otherwise (idle Twin view, no active alerts) -> 10 FPS
 */
export function computeTargetFps({
  eco = true,
  hidden = false,
  panelOpen = false,
  activeAlerts = false,
  interacting = false,
  replaying = false,
} = {}) {
  if (hidden) return 0;
  if (!eco) return 60;
  if (replaying || interacting) return 30;
  if (panelOpen) return 2;
  const hasAlerts = Array.isArray(activeAlerts) ? activeAlerts.length > 0 : Boolean(activeAlerts);
  if (hasAlerts) return 30;
  return 10;
}

/** Cap renderer pixel ratio: max 1.5 in Eco GPU mode, max 2 when Eco is off. */
export function computePixelRatio(dpr, eco = true) {
  const safeDpr = typeof dpr === 'number' && Number.isFinite(dpr) && dpr > 0 ? dpr : 1;
  return Math.min(safeDpr, eco ? 1.5 : 2);
}

/** Read Eco GPU preference (defaults to true = ON; headless/storage-safe). */
export function readEcoGpuPref(storage) {
  try {
    const store = storage === undefined ? globalThis.localStorage : storage;
    const raw = store?.getItem?.(ECO_GPU_STORAGE_KEY);
    if (raw === '0' || raw === 'false') return false;
    if (raw === '1' || raw === 'true') return true;
  } catch { /* storage disabled / unavailable */ }
  return true;
}

/** Persist Eco GPU preference (best-effort; headless/storage-safe). */
export function writeEcoGpuPref(enabled, storage) {
  const value = Boolean(enabled);
  try {
    const store = storage === undefined ? globalThis.localStorage : storage;
    store?.setItem?.(ECO_GPU_STORAGE_KEY, value ? '1' : '0');
  } catch { /* storage disabled / unavailable */ }
  return value;
}

// --- Tier-2: Operator Bearer session client (strictly in-memory) -------------

function stripPasswordField(body) {
  if (!body || typeof body !== 'object') return body;
  if (!Object.hasOwn(body, 'password')) return body;
  const copy = { ...body };
  delete copy.password;
  return copy;
}

/**
 * In-memory Operator Bearer session manager:
 *  - Never writes tokens to localStorage/sessionStorage.
 *  - Coalesces concurrent logins behind a single in-flight POST /api/operator/login.
 *  - Attaches `Authorization: Bearer <token>` and strips `password` from JSON body.
 *  - Clears token on HTTP 401 (with optional single re-login retry for interactive actions,
 *    or zero retry when `{ retry: false }` for background Roll-Call polling).
 *  - Calls POST /api/operator/logout (best-effort) on logout/account switch.
 *  - Backward-compatible fallback to body credentials if an older server returns 404/405
 *    on /api/operator/login.
 */
export function createOperatorSessionClient({
  fetchFn,
  getCredentials,
  loginPath = '/api/operator/login',
  logoutPath = '/api/operator/logout',
  onSessionChange,
}) {
  let token = null;
  let session = null;
  let loginInFlight = null;
  let legacyBodyAuth = false;
  let sessionGen = 0;

  function notify() {
    try {
      onSessionChange?.({ token, session });
    } catch { /* listener errors must not break requests */ }
  }

  function invalidateToken(expectedToken) {
    if (expectedToken === undefined || token === expectedToken) {
      const changed = token !== null || session !== null;
      token = null;
      session = null;
      if (changed) notify();
    }
  }

  async function ensureLogin() {
    if (token) return token;
    if (legacyBodyAuth) return null;
    if (!loginInFlight) {
      const gen = sessionGen;
      loginInFlight = (async () => {
        const creds = getCredentials?.() ?? {};
        const username = String(creds.username ?? '').trim();
        const password = String(creds.password ?? '');
        if (!username || !password) {
          const err = new Error('Operator credentials required');
          err.status = 401;
          err.code = 'MISSING_CREDENTIALS';
          err.detail = 'Operator credentials required';
          throw err;
        }
        try {
          const data = await fetchFn(loginPath, { username, password }, {});
          if (!data?.token) {
            const err = new Error('Operator login returned no session token');
            err.status = 401;
            err.code = 'NO_TOKEN';
            err.detail = 'Operator login returned no session token';
            throw err;
          }
          if (gen !== sessionGen) {
            // Account changed or logout occurred while login was in flight — revoke stale token.
            try { await fetchFn(logoutPath, {}, { Authorization: `Bearer ${data.token}` }); } catch { /* best-effort */ }
            return null;
          }
          token = data.token;
          session = {
            username: String(data.username || username),
            role: String(data.role || ''),
          };
          notify();
          return token;
        } catch (err) {
          if (err?.status === 404 || err?.status === 405) {
            // Legacy Wave-1 bridge without /api/operator/login: fall back to body credentials.
            legacyBodyAuth = true;
            return null;
          }
          throw err;
        }
      })().finally(() => {
        loginInFlight = null;
      });
    }
    return loginInFlight;
  }

  async function request(path, body = {}, opts = {}) {
    const retry = opts.retry !== undefined ? Boolean(opts.retry) : true;
    const usedToken = await ensureLogin();
    if (!usedToken && legacyBodyAuth) {
      const creds = getCredentials?.() ?? {};
      return fetchFn(path, { ...creds, ...(body && typeof body === 'object' ? body : {}) }, {});
    }
    if (!usedToken) {
      // Login was invalidated mid-flight by account switch; try once more if retry enabled.
      if (retry) return request(path, body, { retry: false });
      const err = new Error('Operator session cancelled');
      err.status = 401;
      err.code = 'SESSION_CANCELLED';
      throw err;
    }
    const cleanBody = stripPasswordField(body);
    try {
      return await fetchFn(path, cleanBody, { Authorization: `Bearer ${usedToken}` });
    } catch (err) {
      if (err?.status === 401) {
        invalidateToken(usedToken);
        if (retry) {
          await ensureLogin();
          return request(path, body, { retry: false });
        }
      }
      throw err;
    }
  }

  async function logout() {
    const prevToken = token;
    sessionGen += 1;
    legacyBodyAuth = false;
    const changed = token !== null || session !== null;
    token = null;
    session = null;
    if (changed) notify();
    if (!prevToken) return false;
    try {
      await fetchFn(logoutPath, {}, { Authorization: `Bearer ${prevToken}` });
    } catch { /* best-effort logout */ }
    return true;
  }

  return {
    login: ensureLogin,
    request,
    logout,
    invalidateToken,
    getToken: () => token,
    getSession: () => (session ? { ...session } : null),
  };
}

// --- Tier-2: Health cluster/DB/TLS badges & Audit SHA-256 chain verify -------

const HA_ROLES = new Set(['STANDALONE', 'PRIMARY', 'STANDBY', 'PROMOTED']);
const DB_DIALECTS = new Set(['SQLITE', 'POSTGRESQL']);

/**
 * Extract compact status pills from optional Wave-2 GET /api/health fields:
 * `{ haRole, dbDialect, wsTls, mtlsRequired, auditHeadHash }`.
 * Gracefully returns [] when an older server omits these fields.
 */
export function extractHealthBadges(health) {
  if (!health || typeof health !== 'object') return [];
  const badges = [];

  if (typeof health.haRole === 'string' && health.haRole.trim()) {
    const role = health.haRole.trim().toUpperCase();
    if (HA_ROLES.has(role)) {
      const tone = role === 'PRIMARY' ? 'ok'
        : role === 'PROMOTED' ? 'warn'
          : role === 'STANDBY' ? 'info'
            : 'muted';
      badges.push({
        id: 'ha',
        tone,
        labelKey: `health.ha.${role}`,
        shortKey: `health.haShort.${role}`,
        topBar: true,
      });
    }
  }

  if (typeof health.dbDialect === 'string' && health.dbDialect.trim()) {
    const dialect = health.dbDialect.trim().toUpperCase();
    if (DB_DIALECTS.has(dialect)) {
      badges.push({
        id: 'db',
        tone: dialect === 'POSTGRESQL' ? 'info' : 'muted',
        labelKey: `health.db.${dialect}`,
        shortKey: `health.dbShort.${dialect}`,
        topBar: true,
      });
    }
  }

  if (typeof health.wsTls === 'boolean') {
    badges.push({
      id: 'wsTls',
      tone: health.wsTls ? 'ok' : 'muted',
      labelKey: health.wsTls ? 'health.wsTlsOn' : 'health.wsTlsOff',
      shortKey: health.wsTls ? 'health.wsTlsShortOn' : 'health.wsTlsShortOff',
      topBar: true,
    });
  }

  if (typeof health.mtlsRequired === 'boolean') {
    badges.push({
      id: 'mtls',
      tone: health.mtlsRequired ? 'ok' : 'muted',
      labelKey: health.mtlsRequired ? 'health.mtlsOn' : 'health.mtlsOff',
      shortKey: health.mtlsRequired ? 'health.mtlsShortOn' : 'health.mtlsShortOff',
      topBar: health.mtlsRequired,
    });
  }

  if (typeof health.auditHeadHash === 'string' && health.auditHeadHash.trim()) {
    const full = health.auditHeadHash.trim();
    badges.push({
      id: 'auditHead',
      tone: 'info',
      labelKey: 'health.auditHead',
      shortKey: 'health.auditHead',
      vars: { head: full.slice(0, 12) },
      fullTitle: full,
      topBar: false,
    });
  }

  return badges;
}

/**
 * Format GET /api/admin/audit/verify response into a localized integrity badge
 * or red tamper alert banner.
 */
export function formatAuditChainStatus(result, translate) {
  if (!result || typeof result !== 'object' || typeof result.valid !== 'boolean') {
    return { status: 'unknown', kind: 'muted', text: '', headShort: '', fullHead: '' };
  }
  const fullHead = typeof result.headHash === 'string' ? result.headHash.trim() : '';
  const headShort = fullHead ? fullHead.slice(0, 12) : '–';
  const totalRows = Number.isFinite(Number(result.totalRows)) ? Number(result.totalRows) : null;
  const chainedRows = Number.isFinite(Number(result.chainedRows)) ? Number(result.chainedRows) : null;

  if (result.valid) {
    const count = totalRows ?? chainedRows ?? 0;
    const hasLegacy = totalRows !== null && chainedRows !== null && chainedRows < totalRows;
    const text = hasLegacy
      ? translate('admin.audit.verifyIntactLegacy', { count, chained: chainedRows, head: headShort })
      : translate('admin.audit.verifyIntact', { count, head: headShort });
    return {
      status: 'valid',
      kind: 'ok',
      text,
      headShort,
      fullHead,
      totalRows: count,
      chainedRows: chainedRows ?? count,
    };
  }

  const seq = result.firstBrokenSeq != null && result.firstBrokenSeq !== ''
    ? String(result.firstBrokenSeq)
    : '?';
  const idPart = result.firstBrokenId ? ` (${result.firstBrokenId})` : '';
  const reasonPart = result.reason ? ` — ${result.reason}` : '';
  const text = translate('admin.audit.verifyTampered', { seq, id: idPart, reason: reasonPart });
  return {
    status: 'tampered',
    kind: 'error',
    text,
    headShort,
    fullHead,
    firstBrokenSeq: result.firstBrokenSeq ?? null,
    firstBrokenId: result.firstBrokenId ?? null,
    reason: result.reason ?? '',
  };
}

// --- Phase 3: Post-Incident Report export & Sensor SOS classification --------

/**
 * Build GET /api/reports/post-incident URL cleanly.
 * NEVER embeds credentials or Bearer tokens in the URL; returns null if alertId is empty.
 */
export function buildPostIncidentReportUrl(bridgeBase, alertId, format = 'html') {
  const id = String(alertId ?? '').trim();
  if (!id) return null;
  const base = String(bridgeBase ?? '').trim().replace(/\/+$/, '');
  const fmt = String(format ?? 'html').trim().toLowerCase() === 'csv' ? 'csv' : 'html';
  return `${base}/api/reports/post-incident?alertId=${encodeURIComponent(id)}&format=${fmt}`;
}

/** Build a safe download filename for a post-incident report. */
export function postIncidentReportFilename(alertId, format = 'csv') {
  const ext = String(format ?? 'csv').trim().toLowerCase() === 'html' ? 'html' : 'csv';
  const safeId = String(alertId ?? '')
    .trim()
    .replace(/[^a-zA-Z0-9._-]+/g, '-')
    .replace(/^-+|-+$/g, '')
    || 'alert';
  return `aegis-post-incident-${safeId}.${ext}`;
}

function parseContentDispositionFilename(header) {
  if (typeof header !== 'string' || !header.trim()) return null;
  const match = /filename\*?=(?:UTF-8''|")?([^";\r\n]+)"?/i.exec(header);
  if (!match) return null;
  let name = match[1].trim();
  try { name = decodeURIComponent(name); } catch { /* keep raw */ }
  name = name.replace(/[/\\]+/g, '-').trim();
  return name || null;
}

/**
 * Fetch a Post-Incident Report (`html` or `csv`) using an active Operator/Admin
 * Bearer Authorization header (never putting credentials in URLs).
 */
export async function fetchPostIncidentReport({
  bridgeBase,
  alertId,
  format = 'html',
  token,
  fetchFn = globalThis.fetch,
  timeoutMs = 15000,
} = {}) {
  const id = String(alertId ?? '').trim();
  if (!id) {
    const err = new Error('Alert ID is required');
    err.code = 'NO_ALERT_ID';
    throw err;
  }
  const tok = String(token ?? '').trim();
  if (!tok) {
    const err = new Error('Active Operator or Admin Bearer session is required');
    err.status = 401;
    err.code = 'NOT_AUTHENTICATED';
    err.detail = 'Active Operator or Admin Bearer session is required';
    throw err;
  }
  const fmt = String(format ?? 'html').trim().toLowerCase() === 'csv' ? 'csv' : 'html';
  const url = buildPostIncidentReportUrl(bridgeBase, id, fmt);
  const mime = fmt === 'csv' ? 'text/csv;charset=utf-8' : 'text/html;charset=utf-8';

  const controller = typeof AbortController === 'function' ? new AbortController() : null;
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;
  try {
    const res = await fetchFn(url, {
      method: 'GET',
      signal: controller?.signal,
      headers: {
        Authorization: `Bearer ${tok}`,
        Accept: fmt === 'csv' ? 'text/csv, application/json' : 'text/html, application/json',
      },
    });
    if (!res?.ok) {
      const raw = typeof res?.text === 'function' ? await res.text() : '';
      let data = null;
      try { data = raw ? JSON.parse(raw) : null; } catch { /* non-JSON error body */ }
      const detail = data?.error ?? data?.message ?? raw?.slice(0, 200) ?? '';
      const status = typeof res?.status === 'number' ? res.status : 500;
      const err = new Error(`/api/reports/post-incident → HTTP ${status}${detail ? ` · ${detail}` : ''}`);
      err.status = status;
      err.code = data?.code ?? null;
      err.detail = detail;
      err.data = data;
      if (typeof data?.retryAfterSeconds === 'number') err.retryAfterSeconds = data.retryAfterSeconds;
      throw err;
    }

    let blob;
    if (typeof res.blob === 'function') {
      const rawBlob = await res.blob();
      blob = new Blob([rawBlob], { type: mime });
    } else if (typeof res.arrayBuffer === 'function') {
      blob = new Blob([await res.arrayBuffer()], { type: mime });
    } else {
      const text = typeof res.text === 'function' ? await res.text() : '';
      blob = new Blob([text], { type: mime });
    }

    const cdHeader = typeof res.headers?.get === 'function' ? res.headers.get('content-disposition') : null;
    const filename = parseContentDispositionFilename(cdHeader) || postIncidentReportFilename(id, fmt);
    return { ok: true, alertId: id, format: fmt, url, mime, filename, blob };
  } catch (err) {
    if (err?.name === 'AbortError') {
      const timeoutErr = new Error('/api/reports/post-incident timeout');
      timeoutErr.name = 'AbortError';
      timeoutErr.isTimeout = true;
      throw timeoutErr;
    }
    throw err;
  } finally {
    if (timer !== null) clearTimeout(timer);
  }
}

/**
 * Present a fetched Post-Incident Report Blob safely as an isolated file download.
 * Never opens fetched HTML in a same-origin `blob:` browser tab (mitigates same-origin XSS).
 */
export function presentPostIncidentBlob({
  blob,
  format = 'html',
  filename,
  doc = globalThis.document,
  urlApi = globalThis.URL,
  scheduleRevoke = (fn, ms) => setTimeout(fn, ms),
} = {}) {
  if (!blob || typeof urlApi?.createObjectURL !== 'function') {
    return { ok: false, mode: 'unsupported' };
  }
  const fmt = String(format ?? 'html').trim().toLowerCase() === 'csv' ? 'csv' : 'html';
  const resolvedFilename = filename || postIncidentReportFilename('alert', fmt);
  const objectUrl = urlApi.createObjectURL(blob);

  const triggerDownload = (mode) => {
    if (!doc?.createElement || !doc?.body) {
      scheduleRevoke(() => urlApi.revokeObjectURL?.(objectUrl), 1000);
      return { ok: false, mode: 'unsupported', filename: resolvedFilename, objectUrl };
    }
    const a = doc.createElement('a');
    a.href = objectUrl;
    a.download = resolvedFilename;
    doc.body.append(a);
    a.click();
    a.remove();
    scheduleRevoke(() => urlApi.revokeObjectURL?.(objectUrl), 5000);
    return { ok: true, mode, filename: resolvedFilename, objectUrl };
  };

  return triggerDownload('download');
}

/**
 * Classify an SOS report into sensor-originated (`SENSOR_FIRE` / `SENSOR_GAS`)
 * vs manual SOS metadata for bilingual badge rendering and escalation category.
 */
export function classifySosSource(report) {
  const raw = String(report?.kind ?? report?.category ?? '').trim().toUpperCase();
  if (raw === 'SENSOR_FIRE') {
    return {
      isSensor: true,
      kind: 'SENSOR_FIRE',
      badgeKey: 'sos.badge.sensorFire',
      badgeClass: 'sos-badge-fire',
      cardClass: 'alert-sos-sensor-fire',
      suggestedCategory: 'FIRE',
    };
  }
  if (raw === 'SENSOR_GAS') {
    return {
      isSensor: true,
      kind: 'SENSOR_GAS',
      badgeKey: 'sos.badge.sensorGas',
      badgeClass: 'sos-badge-gas',
      cardClass: 'alert-sos-sensor-gas',
      suggestedCategory: 'GAS_LEAK',
    };
  }
  return {
    isSensor: false,
    kind: raw || 'SOS',
    badgeKey: null,
    badgeClass: '',
    cardClass: '',
    suggestedCategory: 'FIRE',
  };
}

/**
 * Detect read-only SOC Wallboard mode from URL query parameters:
 * `?mode=wallboard` or `?wallboard=1` / `?wallboard=true`.
 */
export function parseWallboardFromSearch(search = '') {
  const params = new URLSearchParams(String(search ?? ''));
  const mode = String(params.get('mode') ?? '').trim().toLowerCase();
  if (mode === 'wallboard' || mode === 'kiosk') return true;
  const wb = String(params.get('wallboard') ?? '').trim().toLowerCase();
  return wb === '1' || wb === 'true' || wb === 'yes';
}

/**
 * Toggle `?mode=wallboard` on a URL while preserving unrelated query params
 * (such as `?ws=...` or `?bridge=...`) and hash fragments.
 */
export function buildWallboardUrl(href, enabled) {
  try {
    const u = new URL(String(href));
    if (enabled) {
      u.searchParams.set('mode', 'wallboard');
      u.searchParams.delete('wallboard');
    } else {
      if (String(u.searchParams.get('mode') ?? '').toLowerCase() === 'wallboard'
          || String(u.searchParams.get('mode') ?? '').toLowerCase() === 'kiosk') {
        u.searchParams.delete('mode');
      }
      u.searchParams.delete('wallboard');
    }
    return u.toString();
  } catch {
    return String(href ?? '');
  }
}

// --- Web Client LAN QR, Magic Link, Panel Theme & Admin Lifecycle Helpers ----

export const PANEL_THEME_STORAGE_KEY = 'aegis.panelTheme';
export const ADMIN_USER_ROLES = Object.freeze([
  'SYSTEM_ADMIN',
  'SECURITY_OPERATOR',
  'FLOOR_MANAGER',
  'EMPLOYEE',
]);
const ADMIN_USERNAME_RE = /^[A-Za-z0-9._-]{3,48}$/;
const VALID_ZONES = new Set(['A', 'B', 'C', 'D']);

function isLoopbackUrl(urlStr) {
  try {
    const host = new URL(urlStr).hostname.toLowerCase();
    return host === 'localhost' || host === '127.0.0.1' || host === '::1' || host === '[::1]';
  } catch {
    return false;
  }
}

function normalizeClientUrl(raw) {
  if (typeof raw !== 'string') return '';
  const trimmed = raw.trim();
  if (!/^https?:\/\//i.test(trimmed)) return '';
  return trimmed.replace(/#.*$/, '').replace(/\/+$/, '');
}

/**
 * Resolve live Web Client LAN URLs from `/api/health` (`lanUrls`), preferring
 * non-loopback LAN addresses first, with safe fallback to `bridgeBase/client`
 * or `http://${locationHostname}:9445/client`.
 */
export function resolveWebClientUrls(health, { bridgeBase = '', locationHostname = '' } = {}) {
  const rawList = Array.isArray(health?.lanUrls) ? health.lanUrls : [];
  const unique = [];
  const seen = new Set();
  for (const item of rawList) {
    const clean = normalizeClientUrl(item);
    if (clean && !seen.has(clean)) {
      seen.add(clean);
      unique.push(clean);
    }
  }
  const lanFirst = [
    ...unique.filter((u) => !isLoopbackUrl(u)),
    ...unique.filter((u) => isLoopbackUrl(u)),
  ];
  if (lanFirst.length > 0) {
    return { primary: lanFirst[0], urls: lanFirst };
  }
  const cleanBridge = normalizeClientUrl(bridgeBase);
  if (cleanBridge) {
    const url = cleanBridge.endsWith('/client') ? cleanBridge : `${cleanBridge}/client`;
    return { primary: url, urls: [url] };
  }
  const host = String(locationHostname || globalThis.location?.hostname || 'localhost').trim() || 'localhost';
  const fallback = `http://${host}:9445/client`;
  return { primary: fallback, urls: [fallback] };
}

/**
 * Build an offline Web Client Magic Link with credentials strictly in the
 * URL fragment (`#device=...&secret=...`), never in query parameters.
 */
export function buildWebClientMagicLink(clientUrl, deviceCode, secret) {
  const base = normalizeClientUrl(clientUrl);
  const code = String(deviceCode ?? '').trim();
  const sec = String(secret ?? '').trim();
  if (!base || !code || !sec) return null;
  return `${base}#device=${encodeURIComponent(code)}&secret=${encodeURIComponent(sec)}`;
}

function resolveFloorMeta(floorNumber, floors) {
  const raw = String(floorNumber ?? '').trim();
  if (!raw) return null;
  const num = Number(raw);
  if (!Number.isInteger(num) || num < 1 || num > 100) return null;
  const out = { floorNumber: num };
  if (Array.isArray(floors)) {
    const match = floors.find((f) => Number(f?.floorNumber) === num);
    const fid = match?.floorId ?? match?.id;
    if (typeof fid === 'string' && fid.trim()) out.floorId = fid.trim();
  }
  return out;
}

/**
 * Validate and build POST /api/admin/users/create payload.
 */
export function buildAdminCreateUserPayload({
  username,
  role,
  password = '',
  autoGrant = false,
  buildingId = '',
  floorNumber = '',
  floors = [],
} = {}) {
  const uname = String(username ?? '').trim();
  if (!ADMIN_USERNAME_RE.test(uname)) {
    return { ok: false, errorKey: 'admin.validation.username' };
  }
  const cleanRole = String(role ?? '').trim().toUpperCase();
  if (!ADMIN_USER_ROLES.includes(cleanRole)) {
    return { ok: false, errorKey: 'admin.validation.role' };
  }
  const rawPass = String(password ?? '');
  const trimmedPass = rawPass.trim();
  if (trimmedPass.length > 0 && (rawPass.length < 8 || rawPass.length > 128)) {
    return { ok: false, errorKey: 'admin.validation.passwordLen' };
  }

  const payload = { username: uname, role: cleanRole };
  if (trimmedPass.length > 0) payload.password = rawPass;

  const wantGrant = Boolean(autoGrant);
  if (wantGrant && (cleanRole === 'SECURITY_OPERATOR' || cleanRole === 'FLOOR_MANAGER')) {
    payload.autoGrant = true;
    const bId = String(buildingId ?? '').trim();
    if (bId) payload.buildingId = bId;
    if (cleanRole === 'FLOOR_MANAGER') {
      const floor = resolveFloorMeta(floorNumber, floors);
      if (!floor) return { ok: false, errorKey: 'admin.validation.floorRequired' };
      payload.floorNumber = floor.floorNumber;
      if (floor.floorId) payload.floorId = floor.floorId;
    }
  }
  return { ok: true, payload };
}

/**
 * Validate and build POST /api/admin/users/role payload.
 */
export function buildAdminUpdateRolePayload({
  username,
  role,
  autoGrant = false,
  buildingId = '',
  floorNumber = '',
  floors = [],
} = {}) {
  const uname = String(username ?? '').trim();
  if (!uname) return { ok: false, errorKey: 'admin.validation.username' };
  const cleanRole = String(role ?? '').trim().toUpperCase();
  if (!ADMIN_USER_ROLES.includes(cleanRole)) {
    return { ok: false, errorKey: 'admin.validation.role' };
  }
  const payload = { username: uname, role: cleanRole };
  const wantGrant = Boolean(autoGrant);
  if (wantGrant && (cleanRole === 'SECURITY_OPERATOR' || cleanRole === 'FLOOR_MANAGER')) {
    payload.autoGrant = true;
    const bId = String(buildingId ?? '').trim();
    if (bId) payload.buildingId = bId;
    if (cleanRole === 'FLOOR_MANAGER') {
      const floor = resolveFloorMeta(floorNumber, floors);
      if (!floor) return { ok: false, errorKey: 'admin.validation.floorRequired' };
      payload.floorNumber = floor.floorNumber;
      if (floor.floorId) payload.floorId = floor.floorId;
    }
  }
  return { ok: true, payload };
}

/**
 * Validate and build POST /api/admin/users/reset-password payload.
 */
export function buildAdminResetPasswordPayload({ username, password = '' } = {}) {
  const uname = String(username ?? '').trim();
  if (!uname) return { ok: false, errorKey: 'admin.validation.username' };
  const rawPass = String(password ?? '');
  const trimmedPass = rawPass.trim();
  if (trimmedPass.length > 0 && (rawPass.length < 8 || rawPass.length > 128)) {
    return { ok: false, errorKey: 'admin.validation.passwordLen' };
  }
  const payload = { username: uname };
  if (trimmedPass.length > 0) payload.password = rawPass;
  return { ok: true, payload };
}

/**
 * Validate and build POST /api/admin/devices/enroll payload (with optional custom secret).
 */
export function buildAdminEnrollDevicePayload({
  deviceCode,
  floorNumber,
  zoneCode,
  secret = '',
  buildingId = '',
} = {}) {
  const code = String(deviceCode ?? '').trim();
  if (!code) return { ok: false, errorKey: 'admin.validation.deviceCode' };
  const floor = Number(floorNumber);
  if (!Number.isInteger(floor) || floor < 1 || floor > 100) {
    return { ok: false, errorKey: 'admin.validation.floorRequired' };
  }
  const zone = String(zoneCode ?? '').trim().toUpperCase();
  if (!VALID_ZONES.has(zone)) {
    return { ok: false, errorKey: 'admin.validation.deviceCode' };
  }
  const rawSec = String(secret ?? '');
  const trimmedSec = rawSec.trim();
  if (trimmedSec.length > 0 && (rawSec.length < 8 || rawSec.length > 128)) {
    return { ok: false, errorKey: 'admin.validation.secretLen' };
  }
  const payload = { deviceCode: code, floorNumber: floor, zoneCode: zone };
  const bId = String(buildingId ?? '').trim();
  if (bId) payload.buildingId = bId;
  if (trimmedSec.length > 0) payload.secret = rawSec;
  return { ok: true, payload };
}

/**
 * Validate and build POST /api/admin/devices/rotate-secret payload.
 */
export function buildAdminRotateDeviceSecretPayload({ deviceCode, secret = '' } = {}) {
  const code = String(deviceCode ?? '').trim();
  if (!code) return { ok: false, errorKey: 'admin.validation.deviceCode' };
  const rawSec = String(secret ?? '');
  const trimmedSec = rawSec.trim();
  if (trimmedSec.length > 0 && (rawSec.length < 8 || rawSec.length > 128)) {
    return { ok: false, errorKey: 'admin.validation.secretLen' };
  }
  const payload = { deviceCode: code };
  if (trimmedSec.length > 0) payload.secret = rawSec;
  return { ok: true, payload };
}

/** Read dashboard panel surface theme ('light' | 'dark'; default 'dark'). */
export function readPanelThemePref(storage) {
  try {
    const store = storage === undefined ? globalThis.localStorage : storage;
    const raw = store?.getItem?.(PANEL_THEME_STORAGE_KEY);
    if (raw === 'light' || raw === 'dark') return raw;
  } catch { /* storage unavailable */ }
  return 'dark';
}

/** Persist dashboard panel surface theme ('light' | 'dark'). */
export function writePanelThemePref(theme, storage) {
  const next = theme === 'light' ? 'light' : 'dark';
  try {
    const store = storage === undefined ? globalThis.localStorage : storage;
    store?.setItem?.(PANEL_THEME_STORAGE_KEY, next);
  } catch { /* storage unavailable */ }
  return next;
}

// --- Phase 2: Clean DB Reset & ESP32-S3 Board Hardware Self-Test Helpers -----

export const ADMIN_DB_RESET_MODES = Object.freeze(['FACTORY', 'HISTORY_ONLY']);

export const HW_TEST_COMPONENTS = Object.freeze([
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
]);

/**
 * Validate and build POST /api/admin/db/reset payload.
 * Requires exact case-sensitive `confirm === 'RESET'`.
 */
export function buildAdminDbResetPayload({ mode = 'FACTORY', confirm = '' } = {}) {
  const cleanMode = String(mode ?? 'FACTORY').trim().toUpperCase();
  if (!ADMIN_DB_RESET_MODES.includes(cleanMode)) {
    return { ok: false, errorKey: 'admin.dbReset.errMode' };
  }
  if (String(confirm ?? '') !== 'RESET') {
    return { ok: false, errorKey: 'admin.dbReset.errConfirm' };
  }
  return { ok: true, payload: { mode: cleanMode, confirm: 'RESET' } };
}

/**
 * Validate and build POST /api/admin/devices/hw-test payload.
 */
export function buildDeviceHwTestPayload({ deviceCode = '', component = '', durationMs } = {}) {
  const code = String(deviceCode ?? '').trim();
  if (!code) return { ok: false, errorKey: 'admin.validation.deviceCode' };
  const comp = String(component ?? '').trim().toUpperCase();
  if (!HW_TEST_COMPONENTS.includes(comp)) {
    return { ok: false, errorKey: 'admin.hwtest.errComponent' };
  }
  const payload = { deviceCode: code, component: comp };
  if (durationMs !== undefined && durationMs !== null && durationMs !== '') {
    const num = Number(durationMs);
    if (Number.isFinite(num) && num > 0) {
      payload.durationMs = Math.max(200, Math.min(10000, Math.trunc(num)));
    }
  }
  return { ok: true, payload };
}

/**
 * Normalize a resolved POST /api/admin/devices/hw-test response or caught error
 * into a deterministic UI view model (`pass` | `fail` | `offline` | `timeout`).
 */
export function classifyHwTestOutcome(result, err = null) {
  const data = (result && typeof result === 'object')
    ? result
    : (err?.data && typeof err.data === 'object' ? err.data : null);
  const code = String(data?.code ?? err?.code ?? '').trim().toUpperCase();
  const isTimeout = Boolean(err?.isTimeout || err?.name === 'AbortError' || code === 'TIMEOUT' || err?.status === 504);
  const isOffline = code === 'DEVICE_OFFLINE';
  const details = data?.details && typeof data.details === 'object' ? data.details : null;
  const items = Array.isArray(details?.items) ? details.items : [];
  const durationMs = Number.isFinite(Number(data?.durationMs)) ? Number(data.durationMs) : null;
  const summary = String(
    data?.summary ?? data?.message ?? data?.error ?? err?.detail ?? err?.message ?? '',
  ).trim();

  if (isOffline) {
    return {
      status: 'offline',
      badgeKey: 'admin.hwtest.badge.offline',
      summary,
      durationMs,
      details,
      items,
    };
  }
  if (isTimeout) {
    return {
      status: 'timeout',
      badgeKey: 'admin.hwtest.badge.timeout',
      summary,
      durationMs,
      details,
      items,
    };
  }
  if (data && data.ok !== false && data.passed === true) {
    return {
      status: 'pass',
      badgeKey: 'admin.hwtest.badge.pass',
      summary,
      durationMs,
      details,
      items,
    };
  }
  return {
    status: 'fail',
    badgeKey: 'admin.hwtest.badge.fail',
    summary,
    durationMs,
    details,
    items,
  };
}

function formatKy026DoLabel(raw) {
  if (raw === undefined || raw === null || raw === '') return null;
  if (raw === 0 || raw === false) return 'LOW (FLAME)';
  if (raw === 1 || raw === true) return 'HIGH';
  if (typeof raw === 'string') {
    const up = raw.trim().toUpperCase();
    if (!up) return null;
    if (up === 'LOW' || up === '0' || up === 'FALSE' || up === 'FLAME') return 'LOW (FLAME)';
    if (up === 'HIGH' || up === '1' || up === 'TRUE') return 'HIGH';
    return up;
  }
  return String(raw);
}

/**
 * Format ESP32-S3 hardware self-test `details` into concise telemetry chip strings.
 * Handles string ("LOW"/"HIGH"), numeric (0/1), boolean, and omitted `ky026Do`.
 */
export function formatHwTelemetryChips(details, translate = (k) => k) {
  if (!details || typeof details !== 'object') return [];
  const chips = [];

  const doLabel = formatKy026DoLabel(details.ky026Do);
  const hasAo = details.ky026AoMv !== undefined && details.ky026AoMv !== null;
  if (doLabel !== null || hasAo) {
    const parts = [];
    if (doLabel !== null) parts.push(`DO ${doLabel}`);
    if (hasAo) parts.push(`AO ${details.ky026AoMv} mV`);
    chips.push(`KY-026: ${parts.join(' · ')}`);
  }

  if (details.mq2AoMv !== undefined || details.mq2Available === false) {
    if (details.mq2Available === false) {
      chips.push('MQ-2: N/A');
    } else {
      const basePart = details.mq2BaselineMv != null ? ` / base ${details.mq2BaselineMv}` : '';
      const deltaPart = details.mq2DeltaMv != null ? ` (Δ ${details.mq2DeltaMv} mV)` : '';
      chips.push(`MQ-2: ${details.mq2AoMv ?? '–'}${basePart} mV${deltaPart}`);
    }
  }

  if (details.flashTotalBytes != null || details.flashOk !== undefined) {
    const usedKb = details.flashUsedBytes != null ? `${Math.round(Number(details.flashUsedBytes) / 1024)} KB` : '–';
    const totalKb = details.flashTotalBytes != null ? `${Math.round(Number(details.flashTotalBytes) / 1024)} KB` : '–';
    const inboxPart = details.inboxCount != null ? ` · inbox ${details.inboxCount}` : '';
    chips.push(`Flash: ${usedKb}/${totalKb}${inboxPart}`);
  }

  if (details.rssiDbm != null) chips.push(`Wi-Fi RSSI: ${details.rssiDbm} dBm`);

  if (details.freeHeap != null) {
    const psram = details.freePsram != null ? ` · PSRAM ${Math.round(Number(details.freePsram) / 1024)} KB` : '';
    chips.push(`Heap: ${Math.round(Number(details.freeHeap) / 1024)} KB${psram}`);
  }

  if (details.touchCalibrated !== undefined) {
    chips.push(`Touch Cal: ${details.touchCalibrated ? translate('admin.yes') : translate('admin.no')}`);
  }

  if (details.btnAck !== undefined || details.btnSos !== undefined || details.btnBoot !== undefined) {
    chips.push(`BTN: ACK=${details.btnAck ?? '–'} · SOS=${details.btnSos ?? '–'} · BOOT=${details.btnBoot ?? '–'}`);
  }

  return chips;
}

// --- Safe URL validation for ?bridge= and ?ws= query overrides (APP-03) ---

function normalizeDashboardHostname(hostname) {
  return String(hostname ?? '').trim().toLowerCase().replace(/^\[|\]$/g, '');
}

/**
 * Allowlist check for dashboard endpoint overrides (`?bridge=` and `?ws=`):
 * permits loopback (`localhost`, `127.0.0.1`, `::1`) or exact match with the
 * page's own hostname so query parameters cannot redirect credentials or status
 * feeds to an attacker-controlled origin.
 */
export function isAllowedDashboardHost(hostname, locHostname = '') {
  const host = normalizeDashboardHostname(hostname);
  if (!host) return false;
  if (host === 'localhost' || host === '127.0.0.1' || host === '::1') return true;
  const pageHost = normalizeDashboardHostname(locHostname);
  return Boolean(pageHost) && host === pageHost;
}

/**
 * Resolve the HTTP(S) Operator/Admin bridge base URL safely.
 * Derives scheme from `loc.protocol` (`https:` -> `https:`, otherwise `http:`)
 * and validates any `?bridge=` override against `isAllowedDashboardHost`.
 */
export function resolveSafeBridgeUrl(search = '', loc = globalThis.location) {
  const isHttps = loc?.protocol === 'https:';
  const defaultProto = isHttps ? 'https:' : 'http:';
  const pageHost = normalizeDashboardHostname(loc?.hostname);
  const hostForUrl = pageHost
    ? (pageHost.includes(':') ? `[${pageHost}]` : pageHost)
    : 'localhost';
  const fallback = `${defaultProto}//${hostForUrl}:9445`;

  let override = '';
  try {
    override = new URLSearchParams(search ?? '').get('bridge')?.trim() ?? '';
  } catch {
    return fallback;
  }
  if (!override) return fallback;

  try {
    const parsed = new URL(override);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return fallback;
    if (parsed.username || parsed.password) return fallback;
    if (isHttps && parsed.protocol !== 'https:') return fallback;
    const sameOrigin = Boolean(loc?.origin) && parsed.origin === loc.origin;
    if (!sameOrigin && !isAllowedDashboardHost(parsed.hostname, loc?.hostname)) {
      return fallback;
    }
    const cleanPath = parsed.pathname.replace(/\/+$/, '');
    return `${parsed.origin}${cleanPath}`;
  } catch {
    return fallback;
  }
}

/**
 * Resolve the WebSocket status feed URL safely.
 * Upgrades default `ws:` to `wss:` when the page is served over HTTPS, and
 * validates any `?ws=` override against `isAllowedDashboardHost`.
 */
export function resolveSafeWsUrl(search = '', loc = globalThis.location, fallbackWsUrl = 'ws://localhost:9444') {
  const isHttps = loc?.protocol === 'https:';
  let defaultUrl = String(fallbackWsUrl || 'ws://localhost:9444').replace(/\/+$/, '');
  if (isHttps) {
    try {
      const u = new URL(defaultUrl);
      u.protocol = 'wss:';
      const pageHost = normalizeDashboardHostname(loc?.hostname);
      if (pageHost) u.hostname = pageHost.includes(':') ? `[${pageHost}]` : pageHost;
      defaultUrl = `${u.protocol}//${u.host}${u.pathname.replace(/\/+$/, '')}`;
    } catch {
      defaultUrl = 'wss://localhost:9444';
    }
  }

  let override = '';
  try {
    override = new URLSearchParams(search ?? '').get('ws')?.trim() ?? '';
  } catch {
    return defaultUrl;
  }
  if (!override) return defaultUrl;

  try {
    const parsed = new URL(override);
    if (parsed.protocol !== 'ws:' && parsed.protocol !== 'wss:') return defaultUrl;
    if (parsed.username || parsed.password) return defaultUrl;
    if (isHttps && parsed.protocol !== 'wss:') return defaultUrl;
    if (!isAllowedDashboardHost(parsed.hostname, loc?.hostname)) return defaultUrl;
    const cleanPath = parsed.pathname.replace(/\/+$/, '');
    return `${parsed.protocol}//${parsed.host}${cleanPath}${parsed.search}`;
  } catch {
    return defaultUrl;
  }
}

// --- Unified Audit Filter & Off-LAN Notification Helpers --------------------

export const AUDIT_TIME_PRESETS = Object.freeze([
  'all',
  'today',
  'this_week',
  'this_month',
  'last_7d',
  'last_30d',
  'custom',
]);

export const AUDIT_INCIDENT_TYPES = Object.freeze([
  'ALL',
  'FIRE',
  'GAS_LEAK',
  'EVAC_SOS',
  'SECURITY',
  'INFRASTRUCTURE',
  'ALL_CLEAR',
  'OFFSITE',
  'ADMIN_SECURITY',
]);

export const AUDIT_SEVERITIES = Object.freeze([
  'ALL',
  'CRITICAL',
  'EMERGENCY',
  'WARNING',
  'INFO',
]);

export const OFFSITE_CHANNELS = Object.freeze([
  'ALL',
  'RELAY',
  'TELEGRAM',
  'EMAIL',
  'WEBHOOK',
]);

export const OFFSITE_PRIORITIES = Object.freeze([
  'INFO',
  'WARNING',
  'EMERGENCY',
  'CRITICAL',
]);

export const OFFSITE_AUDIENCES = Object.freeze([
  'ALL',
  'ADMIN_OPERATOR_ONLY',
]);

const YMD_RE = /^(\d{4})-(\d{2})-(\d{2})$/;

function parseLocalYmd(value) {
  if (value instanceof Date && !Number.isNaN(value.getTime())) {
    return { y: value.getFullYear(), m: value.getMonth(), d: value.getDate() };
  }
  const s = String(value ?? '').trim();
  if (!s) return null;
  const m = YMD_RE.exec(s);
  if (!m) return null;
  const y = Number(m[1]);
  const mo = Number(m[2]) - 1;
  const d = Number(m[3]);
  const check = new Date(y, mo, d, 0, 0, 0, 0);
  if (check.getFullYear() !== y || check.getMonth() !== mo || check.getDate() !== d) {
    return null;
  }
  return { y, m: mo, d };
}

function localDayStart(y, m, d) {
  return new Date(y, m, d, 0, 0, 0, 0);
}

function localDayEnd(y, m, d) {
  return new Date(y, m, d, 23, 59, 59, 999);
}

/**
 * Compute exact local day boundaries (00:00:00.000 .. 23:59:59.999) converted
 * to UTC ISO-8601 strings for audit log time presets:
 * `all | today | this_week | this_month | last_7d | last_30d | custom`.
 */
export function computeDatePresetRange(preset, nowDate = new Date(), customFrom = '', customTo = '') {
  const key = String(preset ?? 'all').trim().toLowerCase();
  if (!key || key === 'all') return { from: null, to: null };

  const base = nowDate instanceof Date && !Number.isNaN(nowDate.getTime())
    ? nowDate
    : new Date(nowDate ?? Date.now());
  const safeNow = Number.isNaN(base.getTime()) ? new Date() : base;
  const y = safeNow.getFullYear();
  const m = safeNow.getMonth();
  const d = safeNow.getDate();

  if (key === 'today') {
    return {
      from: localDayStart(y, m, d).toISOString(),
      to: localDayEnd(y, m, d).toISOString(),
    };
  }
  if (key === 'this_week') {
    // ISO week: Monday 00:00:00.000 local through today 23:59:59.999 local
    const daysSinceMonday = (safeNow.getDay() + 6) % 7;
    return {
      from: localDayStart(y, m, d - daysSinceMonday).toISOString(),
      to: localDayEnd(y, m, d).toISOString(),
    };
  }
  if (key === 'this_month') {
    return {
      from: localDayStart(y, m, 1).toISOString(),
      to: localDayEnd(y, m, d).toISOString(),
    };
  }
  if (key === 'last_7d') {
    return {
      from: localDayStart(y, m, d - 6).toISOString(),
      to: localDayEnd(y, m, d).toISOString(),
    };
  }
  if (key === 'last_30d') {
    return {
      from: localDayStart(y, m, d - 29).toISOString(),
      to: localDayEnd(y, m, d).toISOString(),
    };
  }
  if (key === 'custom') {
    const f = parseLocalYmd(customFrom);
    const tEnd = parseLocalYmd(customTo);
    if (!f && !tEnd) return { from: null, to: null };
    let start = f ? localDayStart(f.y, f.m, f.d) : null;
    let end = tEnd ? localDayEnd(tEnd.y, tEnd.m, tEnd.d) : null;
    if (start && end && start.getTime() > end.getTime()) {
      // Swap reversed custom date range cleanly so boundaries remain valid
      start = localDayStart(tEnd.y, tEnd.m, tEnd.d);
      end = localDayEnd(f.y, f.m, f.d);
    }
    return {
      from: start ? start.toISOString() : null,
      to: end ? end.toISOString() : null,
    };
  }
  return { from: null, to: null };
}

/**
 * Build URLSearchParams for `GET /api/admin/audit` and `GET /api/admin/audit/export.csv`.
 * Omits `ALL`/blank values cleanly and resolves `preset` when explicit `from`/`to` are absent.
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
      if (Number.isFinite(off) && off > 0) {
        params.set('offset', String(Math.trunc(off)));
      }
    }
  }

  const action = String(f.action ?? '').trim().toUpperCase();
  if (action && action !== 'ALL') params.set('action', action);

  const outcome = String(f.outcome ?? '').trim().toUpperCase();
  if (outcome && outcome !== 'ALL') params.set('outcome', outcome);

  const query = String(f.query ?? '').trim();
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

  const incidentType = String(f.incidentType ?? '').trim().toUpperCase();
  if (incidentType && incidentType !== 'ALL') params.set('incidentType', incidentType);

  const severity = String(f.severity ?? '').trim().toUpperCase();
  if (severity && severity !== 'ALL') params.set('severity', severity);

  const floorRaw = String(f.floorNumber ?? '').trim();
  if (floorRaw && floorRaw.toUpperCase() !== 'ALL') {
    const fn = Number(floorRaw);
    if (Number.isInteger(fn) && fn >= 1 && fn <= 10) {
      params.set('floorNumber', String(fn));
    }
  }

  return params;
}

/**
 * Extract `severityCounts` from `/api/admin/audit` response with safe fallback
 * computation when connected to an older bridge that omits `severityCounts`.
 */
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
  const rows = Array.isArray(data?.audit) ? data.audit : (Array.isArray(data) ? data : []);
  for (const row of rows) {
    const sev = String(row?.severity ?? 'INFO').trim().toUpperCase();
    if (Object.hasOwn(counts, sev)) counts[sev] += 1;
    else counts.INFO += 1;
  }
  return counts;
}

/**
 * Fetch filtered Audit CSV from `GET /api/admin/audit/export.csv` using Admin
 * Bearer Authorization header (never embedding credentials in URLs).
 */
export async function fetchAdminAuditCsv({
  bridgeBase,
  filters = {},
  token,
  fetchFn = globalThis.fetch,
  timeoutMs = 15000,
} = {}) {
  const tok = String(token ?? '').trim();
  if (!tok) {
    const err = new Error('Active Admin Bearer session is required');
    err.status = 401;
    err.code = 'NOT_AUTHENTICATED';
    err.detail = 'Active Admin Bearer session is required';
    throw err;
  }
  const base = String(bridgeBase ?? '').trim().replace(/\/+$/, '');
  const params = buildAuditQueryParams({ ...filters, forExport: true });
  const qs = params.toString();
  const url = `${base}/api/admin/audit/export.csv${qs ? `?${qs}` : ''}`;

  const controller = typeof AbortController === 'function' ? new AbortController() : null;
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;
  try {
    const res = await fetchFn(url, {
      method: 'GET',
      signal: controller?.signal,
      headers: {
        Authorization: `Bearer ${tok}`,
        Accept: 'text/csv, application/json',
      },
    });
    if (!res?.ok) {
      const raw = typeof res?.text === 'function' ? await res.text() : '';
      let data = null;
      try { data = raw ? JSON.parse(raw) : null; } catch { /* non-JSON */ }
      const detail = data?.error ?? data?.message ?? raw?.slice(0, 200) ?? '';
      const status = typeof res?.status === 'number' ? res.status : 500;
      const err = new Error(`/api/admin/audit/export.csv → HTTP ${status}${detail ? ` · ${detail}` : ''}`);
      err.status = status;
      err.code = data?.code ?? null;
      err.detail = detail;
      err.data = data;
      if (typeof data?.retryAfterSeconds === 'number') err.retryAfterSeconds = data.retryAfterSeconds;
      throw err;
    }

    let blob;
    if (typeof res.blob === 'function') {
      const rawBlob = await res.blob();
      blob = new Blob([rawBlob], { type: 'text/csv;charset=utf-8' });
    } else if (typeof res.arrayBuffer === 'function') {
      blob = new Blob([await res.arrayBuffer()], { type: 'text/csv;charset=utf-8' });
    } else {
      const text = typeof res.text === 'function' ? await res.text() : '';
      blob = new Blob([text], { type: 'text/csv;charset=utf-8' });
    }

    const cdHeader = typeof res.headers?.get === 'function' ? res.headers.get('content-disposition') : null;
    const stamp = new Date().toISOString().slice(0, 10);
    const filename = parseContentDispositionFilename(cdHeader) || `aegis-audit-${stamp}.csv`;
    return { ok: true, url, filename, blob };
  } catch (err) {
    if (err?.name === 'AbortError') {
      const timeoutErr = new Error('/api/admin/audit/export.csv timeout');
      timeoutErr.name = 'AbortError';
      timeoutErr.isTimeout = true;
      throw timeoutErr;
    }
    throw err;
  } finally {
    if (timer !== null) clearTimeout(timer);
  }
}

/** Parse comma-, semicolon-, or newline-delimited identifiers (chatIds / emails) cleanly. */
export function parseOffsiteList(raw) {
  if (Array.isArray(raw)) {
    return [...new Set(raw.map((x) => String(x ?? '').trim()).filter(Boolean))];
  }
  return [...new Set(
    String(raw ?? '')
      .split(/[\r\n,;]+/)
      .map((s) => s.trim())
      .filter(Boolean),
  )];
}

/**
 * Build POST /api/admin/offsite/config payload cleanly.
 * Blank secret inputs are OMITTED so the server preserves stored secrets;
 * explicit `clear*` flags or `rotateRelayKey` are attached only when set.
 */
export function buildOffsiteConfigPayload(form = {}, { rotateRelayKey = false } = {}) {
  const f = form && typeof form === 'object' ? form : {};
  const minPrio = String(f.minPriority ?? 'INFO').trim().toUpperCase();
  const safeMinPrio = OFFSITE_PRIORITIES.includes(minPrio) ? minPrio : 'INFO';
  const rawAud = String(f.relay?.audience ?? 'ALL').trim().toUpperCase();
  const safeAud = OFFSITE_AUDIENCES.includes(rawAud) ? rawAud : 'ALL';
  const rawPort = Number(f.smtp?.port);
  const safePort = Number.isInteger(rawPort) && rawPort >= 1 && rawPort <= 65535 ? rawPort : 587;

  const relay = {
    enabled: Boolean(f.relay?.enabled),
    baseUrl: String(f.relay?.baseUrl ?? '').trim() || 'https://ntfy.sh',
    topic: String(f.relay?.topic ?? '').trim(),
    audience: safeAud,
  };

  const telegram = {
    enabled: Boolean(f.telegram?.enabled),
    chatIds: parseOffsiteList(f.telegram?.chatIds),
  };
  const tgToken = String(f.telegram?.botToken ?? '').trim();
  if (tgToken && !f.clearTelegramToken) {
    telegram.botToken = tgToken;
  }

  const smtp = {
    enabled: Boolean(f.smtp?.enabled),
    host: String(f.smtp?.host ?? '').trim(),
    port: safePort,
    startTls: f.smtp?.startTls !== false,
    username: String(f.smtp?.username ?? '').trim(),
    from: String(f.smtp?.from ?? '').trim(),
    recipients: parseOffsiteList(f.smtp?.recipients),
  };
  const smtpPass = String(f.smtp?.password ?? '');
  if (smtpPass.trim() && !f.clearSmtpPassword) {
    smtp.password = smtpPass;
  }

  const webhook = {
    enabled: Boolean(f.webhook?.enabled),
    url: String(f.webhook?.url ?? '').trim(),
  };
  const whSecret = String(f.webhook?.secret ?? '');
  if (whSecret.trim() && !f.clearWebhookSecret) {
    webhook.secret = whSecret;
  }

  const payload = {
    enabled: Boolean(f.enabled),
    minPriority: safeMinPrio,
    includeSos: f.includeSos !== false,
    includeFacility: f.includeFacility !== false,
    includeCancelAndAllClear: f.includeCancelAndAllClear !== false,
    allowInDrill: f.allowInDrill !== false,
    wanPublicUrl: String(f.wanPublicUrl ?? '').trim(),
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
