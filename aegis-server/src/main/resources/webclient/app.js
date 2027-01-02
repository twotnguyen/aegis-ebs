/**
 * AEGIS-EBS Standalone Lightweight Web Client (`:9445/client`).
 * - Zero external dependencies, 100% offline LAN.
 * - Parallel Device (WS :9444/device + IndexedDB durable-first ACK) & Command/Admin sessions.
 * - All auth tokens & secrets stay strictly in JS memory (never written to localStorage/URL).
 */

import { renderQrSvg } from '/client/qr.js';
import {
  t,
  normalizeLang,
  formatRole,
  formatPriority,
  formatReportStatus,
  formatCategory,
  formatIncidentType,
  formatTime,
} from '/client/i18n.js';
import {
  parseMagicFragment,
  buildRedactedUrl,
  buildMagicLink,
  normalizeClientBaseUrl,
  selectPrimaryLanUrl,
  buildDeviceWsUrl,
  suggestDeviceCode,
  isFullScreenPriority,
  mergeIncomingAlert,
  applyCancelOrTombstone,
  buildKnownLatestRevisionMap,
  selectActiveAlerts,
  selectBlockingEmergencyAlert,
  shouldAutoReconnectDevice,
  computeReconnectDelayMs,
  evaluateRoleGrantRules,
  buildAdminUserCreatePayload,
  buildAdminUserRolePayload,
  buildAdminUserResetPayload,
  buildAdminDeviceEnrollPayload,
  buildAdminDeviceRotatePayload,
  buildAdminDevicesQueryUrl,
  computeRollCallPercent,
  HW_TEST_COMPONENTS,
  buildAdminDbResetPayload,
  buildDeviceHwTestPayload,
  classifyHwTestOutcome,
  extractHwTelemetryChips,
  buildAuditQueryParams,
  computeAuditSeverityCounts,
  buildOffsiteConfigPayload,
} from '/client/logic.js';

// ---- Constants & Storage Keys ----------------------------------------------

const THEME_KEY = 'aegis.webclient.theme';
const LANG_KEY = 'aegis.webclient.lang';
const TAB_MODE_KEY = 'aegis.webclient.tab.mode';
const TAB_DEV_CODE_KEY = 'aegis.webclient.tab.deviceCode';
const IDB_NAME = 'aegis_webclient_v1';
const IDB_STORE = 'alerts';

const SOS_CATEGORIES = ['FIRE', 'MEDICAL', 'SECURITY', 'GAS_LEAK', 'SOS'];
const FACILITY_CATEGORIES = [
  'POWER_OUTAGE',
  'WATER_LEAK',
  'NETWORK_OUTAGE',
  'HVAC',
  'ELEVATOR',
  'MAINTENANCE',
  'OTHER',
];

// ---- Application State (tokens & secrets RAM-only) -------------------------

const state = {
  lang: normalizeLang(safeLocalGet(LANG_KEY) || 'vi'),
  theme: safeLocalGet(THEME_KEY) === 'dark' ? 'dark' : 'light',
  mode: safeSessionGet(TAB_MODE_KEY) === 'command' ? 'command' : 'device',
  health: null,
  topology: { buildingId: '', floors: [], zones: [] },
  templates: [],

  // Device session (RAM-only credentials/token; tab-isolated)
  device: {
    connected: false,
    connecting: false,
    reconnecting: false,
    token: null,
    creds: null, // { deviceCode, secret } strictly in RAM while connected
    info: null,
    wsPort: 9444,
    wsTls: false,
    ws: null,
    wsState: 'CLOSED',
    pingTimer: null,
    reconnectTimer: null,
    expiryTimer: null,
    reconnectAttempts: 0,
    manualDisconnect: false,
    replacedByNewSession: false,
    sessionClosedByServer: false,
    disconnectBanner: null, // 'replaced' | 'closed' | null
    alerts: new Map(), // alertId -> record (synced with IndexedDB)
    minimizedOverlays: new Set(), // `${alertId}:${revision}`
    reports: [],
    soundEnabled: true,
    selectedDirFloor: 1,
  },

  // Command & Admin session (RAM-only tokens)
  cmd: {
    operatorToken: null,
    adminToken: null,
    username: null,
    role: null,
    subtab: 'broadcast', // 'broadcast' | 'reports' | 'admin'
    trackedAlertId: null,
    trackedAlertStatus: null,
    recentAlerts: [], // [{ alertId, title, priority }]
    rollCallTimer: null,
    reportsTimer: null,
    sensorPollTimer: null,
    sensorTickTimer: null,
    sensorCountdowns: [],
    systemMode: 'DRILL',
    pendingEscalationReportId: null,
    reportsFilterType: 'ALL',
    reportsFilterStatus: 'ALL',
    reports: [],
    adminTab: 'users', // 'users' | 'devices' | 'grants' | 'audit' | 'offsite'
    adminOverview: null,
    adminUsers: [],
    adminGrants: [],
    adminDevices: [],
    adminDevicesTotal: 0,
    adminAudit: [],
    adminAuditTotal: 0,
    adminAuditPreset: 'all',
    adminAuditSeverityCounts: { CRITICAL: 0, EMERGENCY: 0, WARNING: 0, INFO: 0 },
    auditVerify: null,
    auditSearchTimer: null,
    offsiteConfig: null,
    offsiteDispatches: [],
    offsiteTestResult: null,
    devSearchTimer: null,
  },
};

// ---- DOM Helpers -----------------------------------------------------------

const $ = (id) => document.getElementById(id);

function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function safeLocalGet(key) {
  try { return localStorage.getItem(key); } catch { return null; }
}
function safeLocalSet(key, val) {
  try { localStorage.setItem(key, val); } catch { /* ignore */ }
}
function safeSessionGet(key) {
  try { return sessionStorage.getItem(key); } catch { return null; }
}
function safeSessionSet(key, val) {
  try { sessionStorage.setItem(key, val); } catch { /* ignore */ }
}

function showToast(message, kind = 'default') {
  const region = $('toast-region');
  if (!region) return;
  const el = document.createElement('div');
  el.className = `toast${kind === 'ok' ? ' is-ok' : kind === 'error' ? ' is-error' : ''}`;
  el.textContent = message;
  region.appendChild(el);
  setTimeout(() => {
    el.remove();
  }, 3800);
}

async function copyText(text, btnEl = null) {
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      await navigator.clipboard.writeText(text);
    } else {
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      ta.remove();
    }
    if (btnEl) {
      const orig = btnEl.textContent;
      btnEl.textContent = t(state.lang, 'btnCopied');
      setTimeout(() => { btnEl.textContent = orig; }, 1600);
    } else {
      showToast(t(state.lang, 'btnCopied'), 'ok');
    }
  } catch {
    showToast(t(state.lang, 'btnCopy') + ' failed', 'error');
  }
}

// ---- IndexedDB Durable Inbox (per deviceCode) ------------------------------

let idbPromise = null;
const memoryIdbFallback = new Map();

function openIdb() {
  if (idbPromise) return idbPromise;
  idbPromise = new Promise((resolve) => {
    if (typeof indexedDB === 'undefined') {
      resolve(null);
      return;
    }
    try {
      const req = indexedDB.open(IDB_NAME, 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains(IDB_STORE)) {
          const store = db.createObjectStore(IDB_STORE, { keyPath: 'key' });
          store.createIndex('byDevice', 'deviceCode', { unique: false });
        }
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => resolve(null);
    } catch {
      resolve(null);
    }
  });
  return idbPromise;
}

async function idbLoadDeviceAlerts(deviceCode) {
  const db = await openIdb();
  const map = new Map();
  if (!db) {
    for (const rec of memoryIdbFallback.values()) {
      if (rec.deviceCode === deviceCode) map.set(rec.alertId, { ...rec });
    }
    return map;
  }
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(IDB_STORE, 'readonly');
      const idx = tx.objectStore(IDB_STORE).index('byDevice');
      const req = idx.getAll(IDBKeyRange.only(deviceCode));
      req.onsuccess = () => {
        for (const rec of req.result || []) {
          map.set(rec.alertId, rec);
        }
        resolve(map);
      };
      req.onerror = () => resolve(map);
    } catch {
      resolve(map);
    }
  });
}

async function idbPutDeviceAlert(deviceCode, record) {
  const stored = { ...record, deviceCode, key: `${deviceCode}::${record.alertId}` };
  memoryIdbFallback.set(stored.key, stored);
  const db = await openIdb();
  if (!db) return;
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(IDB_STORE, 'readwrite');
      tx.objectStore(IDB_STORE).put(stored);
      tx.oncomplete = () => resolve();
      tx.onerror = () => resolve();
    } catch {
      resolve();
    }
  });
}

async function idbDeleteDeviceAlert(deviceCode, alertId) {
  const key = `${deviceCode}::${alertId}`;
  memoryIdbFallback.delete(key);
  const db = await openIdb();
  if (!db) return;
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(IDB_STORE, 'readwrite');
      tx.objectStore(IDB_STORE).delete(key);
      tx.oncomplete = () => resolve();
      tx.onerror = () => resolve();
    } catch {
      resolve();
    }
  });
}

async function idbClearDeviceAlerts(deviceCode) {
  const prefix = `${deviceCode}::`;
  for (const key of Array.from(memoryIdbFallback.keys())) {
    if (key.startsWith(prefix)) memoryIdbFallback.delete(key);
  }
  const db = await openIdb();
  if (!db) return;
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(IDB_STORE, 'readwrite');
      const store = tx.objectStore(IDB_STORE);
      const idx = store.index('byDevice');
      const req = idx.openKeyCursor(IDBKeyRange.only(deviceCode));
      req.onsuccess = () => {
        const cursor = req.result;
        if (cursor) {
          store.delete(cursor.primaryKey);
          cursor.continue();
        }
      };
      tx.oncomplete = () => resolve();
      tx.onerror = () => resolve();
    } catch {
      resolve();
    }
  });
}

// ---- Web Audio Emergency Siren & Chime -------------------------------------

const audio = {
  ctx: null,
  sirenTimer: null,
  sirenActive: false,
  vibrating: false,
  toneStep: 0,
  autoplayBlocked: false,

  canActivateMedia() {
    return typeof navigator === 'undefined'
      || !navigator.userActivation
      || Boolean(navigator.userActivation.hasBeenActive);
  },

  ensureContext() {
    const AudioCtx = window.AudioContext || window.webkitAudioContext;
    if (!AudioCtx) return null;
    if (!this.ctx) {
      if (!this.canActivateMedia()) return null;
      try { this.ctx = new AudioCtx(); } catch { return null; }
    }
    return this.ctx;
  },

  async unlock() {
    const ctx = this.ensureContext();
    if (!ctx) return;
    if (ctx.state === 'suspended') {
      try {
        await ctx.resume();
      } catch {
        this.autoplayBlocked = true;
        return;
      }
    }
    this.autoplayBlocked = false;
    updateAudioHint();
    if (this.sirenActive && !this.sirenTimer && state.device.soundEnabled) {
      this._scheduleSirenLoop();
    }
  },

  playTone(freq, durationSec = 0.28, gainPeak = 0.14, type = 'triangle') {
    if (!state.device.soundEnabled) return;
    const ctx = this.ensureContext();
    if (!ctx) {
      this.autoplayBlocked = true;
      updateAudioHint();
      return;
    }
    if (ctx.state === 'suspended') {
      this.autoplayBlocked = true;
      updateAudioHint();
      return;
    }
    this.autoplayBlocked = false;
    const now = ctx.currentTime;
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = type;
    osc.frequency.setValueAtTime(freq, now);
    gain.gain.setValueAtTime(0.0001, now);
    gain.gain.exponentialRampToValueAtTime(gainPeak, now + 0.025);
    gain.gain.exponentialRampToValueAtTime(0.0001, now + durationSec);
    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start(now);
    osc.stop(now + durationSec + 0.02);
  },

  playChime() {
    if (!state.device.soundEnabled) return;
    if (!this.canActivateMedia()) return;
    this.playTone(660, 0.16, 0.1, 'sine');
    setTimeout(() => this.playTone(880, 0.22, 0.1, 'sine'), 170);
  },

  startSiren() {
    this.sirenActive = true;
    if (!state.device.soundEnabled) return;
    if (!this.canActivateMedia()) {
      this.autoplayBlocked = true;
      updateAudioHint();
      return;
    }
    const ctx = this.ensureContext();
    if (ctx && ctx.state === 'suspended') {
      ctx.resume().then(() => {
        this.autoplayBlocked = false;
        updateAudioHint();
        if (this.sirenActive && state.device.soundEnabled && !this.sirenTimer) {
          this._scheduleSirenLoop();
        }
      }).catch(() => {
        this.autoplayBlocked = true;
        updateAudioHint();
      });
    }
    if (!this.sirenTimer) {
      this._scheduleSirenLoop();
    }
    try {
      if (navigator.vibrate && this.canActivateMedia()) {
        navigator.vibrate([320, 140, 320, 140, 500]);
        this.vibrating = true;
      }
    } catch { /* ignore */ }
  },

  _scheduleSirenLoop() {
    if (this.sirenTimer) clearInterval(this.sirenTimer);
    const pulse = () => {
      if (!this.sirenActive || !state.device.soundEnabled) {
        this.stopSiren();
        return;
      }
      const freq = this.toneStep % 2 === 0 ? 880 : 660;
      this.toneStep++;
      this.playTone(freq, 0.36, 0.14, 'sawtooth');
    };
    pulse();
    this.sirenTimer = setInterval(pulse, 460);
  },

  stopSiren() {
    this.sirenActive = false;
    if (this.sirenTimer) {
      clearInterval(this.sirenTimer);
      this.sirenTimer = null;
    }
    if (this.vibrating) {
      this.vibrating = false;
      try {
        if (navigator.vibrate && this.canActivateMedia()) navigator.vibrate(0);
      } catch { /* ignore */ }
    }
  },
};

function updateAudioHint() {
  const el = $('ov-audio-hint');
  if (el) {
    el.hidden = !(audio.autoplayBlocked && audio.sirenActive && state.device.soundEnabled);
  }
}

// ---- HTTP API Helper -------------------------------------------------------

async function apiJson(path, { method = 'GET', body = null, token = null } = {}) {
  const headers = {};
  if (body !== null) headers['Content-Type'] = 'application/json';
  if (token) headers['Authorization'] = `Bearer ${token}`;

  let res;
  try {
    res = await fetch(path, {
      method,
      headers,
      body: body !== null ? JSON.stringify(body) : undefined,
      cache: 'no-store',
    });
  } catch {
    const err = new Error(t(state.lang, 'errNetwork'));
    err.network = true;
    throw err;
  }

  let data = null;
  try {
    data = await res.json();
  } catch {
    data = { ok: false, error: `HTTP ${res.status}` };
  }
  if (!res.ok || data?.ok === false) {
    const err = new Error(data?.error || data?.message || data?.code || `HTTP ${res.status}`);
    err.status = res.status;
    err.code = data?.code || '';
    err.data = data;
    throw err;
  }
  return data;
}

// ---- Theme & Language ------------------------------------------------------

function applyTheme() {
  document.documentElement.dataset.theme = state.theme;
  const icon = $('theme-icon');
  const label = $('theme-label');
  if (icon) icon.textContent = state.theme === 'dark' ? '☀' : '☾';
  if (label) {
    label.dataset.i18n = state.theme === 'dark' ? 'btnThemeLight' : 'btnThemeDark';
    label.textContent = t(state.lang, label.dataset.i18n);
  }
}

function applyI18n() {
  document.documentElement.lang = state.lang;
  document.title = t(state.lang, 'appTitle');
  for (const el of document.querySelectorAll('[data-i18n]')) {
    const key = el.dataset.i18n;
    if (key) el.textContent = t(state.lang, key);
  }
  for (const el of document.querySelectorAll('[data-i18n-placeholder]')) {
    const key = el.dataset.i18nPlaceholder;
    if (key) el.setAttribute('placeholder', t(state.lang, key));
  }
  const langBtn = $('btn-lang');
  if (langBtn) langBtn.title = t(state.lang, 'langSwitchTitle');

  applyTheme();
  renderTopologyControls();
  renderDeviceViews();
  renderEmergencyState();
  renderCommandHeader();
  populateTemplateSelect();
  localizeBroadcastSelects();
  renderRollCall();
  renderCommandReports();
  renderAdminTables();
}

function localizeBroadcastSelects() {
  const prioSel = $('bc-priority');
  if (prioSel) {
    for (const opt of prioSel.options) {
      opt.textContent = `${opt.value} — ${formatPriority(state.lang, opt.value)}`;
    }
  }
  const catSel = $('bc-category');
  if (catSel) {
    for (const opt of catSel.options) {
      opt.textContent = formatCategory(state.lang, opt.value);
    }
  }
  const repStatusSel = $('rep-status-filter');
  if (repStatusSel) {
    for (const opt of repStatusSel.options) {
      if (opt.value !== 'ALL') opt.textContent = formatReportStatus(state.lang, opt.value);
    }
  }
}

// ---- Mode Switching --------------------------------------------------------

function setMode(nextMode) {
  state.mode = nextMode === 'command' ? 'command' : 'device';
  safeSessionSet(TAB_MODE_KEY, state.mode);

  const isDevice = state.mode === 'device';
  $('view-device').hidden = !isDevice;
  $('view-command').hidden = isDevice;

  $('mode-btn-device').classList.toggle('is-active', isDevice);
  $('mode-btn-device').setAttribute('aria-selected', String(isDevice));
  $('mode-btn-command').classList.toggle('is-active', !isDevice);
  $('mode-btn-command').setAttribute('aria-selected', String(!isDevice));

  renderEmergencyState();
  syncCommandPolling();
}

// ---- Health & Topology Bootstrap -------------------------------------------

async function loadHealth() {
  try {
    state.health = await apiJson('/api/health');
    if (state.health?.wsPort) state.device.wsPort = state.health.wsPort;
    if (typeof state.health?.wsTls === 'boolean') state.device.wsTls = state.health.wsTls;
    renderTechDrawer();
  } catch {
    // Non-fatal on initial load
  }
}

async function loadTopology() {
  const statusEl = $('dir-status');
  if (statusEl) {
    statusEl.hidden = false;
    statusEl.textContent = t(state.lang, 'topologyLoading');
  }
  try {
    const data = await apiJson('/api/client/topology');
    state.topology = {
      buildingId: data.buildingId || '',
      floors: Array.isArray(data.floors) ? data.floors : [],
      zones: Array.isArray(data.zones) ? data.zones : [],
    };
    if (statusEl) statusEl.hidden = true;
    renderTopologyControls();
  } catch {
    if (statusEl) {
      statusEl.hidden = false;
      statusEl.textContent = t(state.lang, 'topologyUnavailable');
    }
  }
}

function renderTopologyControls() {
  const floors = state.topology.floors || [];
  const zones = state.topology.zones || [];

  // 1. Device login quick room directory
  const dirFloor = $('dir-floor-select');
  if (dirFloor && floors.length > 0) {
    const currentFloor = Number(dirFloor.value || state.device.selectedDirFloor || floors[0].floorNumber);
    state.device.selectedDirFloor = currentFloor;
    dirFloor.innerHTML = floors
      .map(
        (f) =>
          `<option value="${f.floorNumber}"${f.floorNumber === currentFloor ? ' selected' : ''}>${escapeHtml(
            t(state.lang, 'floorN', { n: f.floorNumber })
          )}</option>`
      )
      .join('');
    renderDirectoryRooms(currentFloor);
  }

  // 2. Broadcast floor & zone selects
  const bcFloor = $('bc-floor');
  if (bcFloor) {
    const prev = bcFloor.value;
    bcFloor.innerHTML =
      `<option value="">${escapeHtml(t(state.lang, 'scopeWholeBuilding'))}</option>` +
      floors
        .map(
          (f) =>
            `<option value="${f.floorNumber}">${escapeHtml(
              t(state.lang, 'floorN', { n: f.floorNumber })
            )}</option>`
        )
        .join('');
    if (prev) bcFloor.value = prev;
    renderBroadcastZoneOptions();
  }

  // 3. Admin devices & audit floor filters
  const floorList = floors.length > 0
    ? floors
    : Array.from({ length: 10 }, (_, i) => ({ floorNumber: i + 1 }));
  for (const selId of ['admin-dev-floor', 'admin-audit-floor']) {
    const floorSel = $(selId);
    if (floorSel) {
      const prev = floorSel.value;
      floorSel.innerHTML =
        `<option value="ALL">${escapeHtml(t(state.lang, 'allFloors'))}</option>` +
        floorList
          .map(
            (f) =>
              `<option value="${f.floorNumber}">${escapeHtml(
                t(state.lang, 'floorN', { n: f.floorNumber })
              )}</option>`
          )
          .join('');
      if (prev) floorSel.value = prev;
    }
  }
}

function renderDirectoryRooms(floorNumber) {
  const list = $('dir-room-list');
  if (!list) return;
  const zones = (state.topology.zones || []).filter((z) => Number(z.floorNumber) === Number(floorNumber));
  const currentCode = $('input-device-code')?.value?.trim() || '';
  list.innerHTML = zones
    .map((z) => {
      const code = suggestDeviceCode(z.floorNumber, z.zoneCode);
      const selected = currentCode === code ? ' is-selected' : '';
      return `
        <button type="button" class="room-btn${selected}" data-suggest-code="${escapeHtml(code)}">
          <span class="room-btn-code">${escapeHtml(code)}</span>
          <span class="room-btn-label">${escapeHtml(z.label || z.zoneCode)}</span>
        </button>`;
    })
    .join('');
}

function renderBroadcastZoneOptions() {
  const bcFloor = $('bc-floor');
  const bcZone = $('bc-zone');
  if (!bcFloor || !bcZone) return;
  const prev = bcZone.value;
  const floorNum = Number(bcFloor.value || 0);
  const matching = floorNum
    ? (state.topology.zones || []).filter((z) => Number(z.floorNumber) === floorNum)
    : [];
  bcZone.innerHTML =
    `<option value="">${escapeHtml(t(state.lang, 'scopeAllZonesInFloor'))}</option>` +
    matching
      .map(
        (z) =>
          `<option value="${escapeHtml(z.zoneCode)}">${escapeHtml(z.zoneCode)} — ${escapeHtml(z.label || '')}</option>`
      )
      .join('');
  bcZone.disabled = !floorNum;
  if (prev && matching.some((z) => z.zoneCode === prev)) bcZone.value = prev;
}

// ---- Device Authentication & WebSocket Lifecycle ---------------------------

async function connectDevice(deviceCode, secret, { isReconnect = false } = {}) {
  const code = String(deviceCode || '').trim();
  const sec = String(secret || '').trim();
  const errEl = $('device-login-error');
  const connectBtn = $('btn-device-connect');

  if (!code || !sec) {
    if (!isReconnect && errEl) {
      errEl.textContent = t(state.lang, 'errRequiredFields');
      errEl.hidden = false;
    }
    return;
  }

  state.device.connecting = true;
  state.device.manualDisconnect = false;
  state.device.replacedByNewSession = false;
  state.device.sessionClosedByServer = false;
  state.device.disconnectBanner = null;
  if (errEl) errEl.hidden = true;
  if (connectBtn && !isReconnect) {
    connectBtn.disabled = true;
    connectBtn.textContent = t(state.lang, 'btnDeviceConnecting');
  }

  try {
    const res = await apiJson('/api/device/login', {
      method: 'POST',
      body: { deviceCode: code, secret: sec },
    });
    state.device.token = res.token;
    state.device.creds = { deviceCode: code, secret: sec };
    state.device.info = res.device || { deviceCode: code };
    if (res.wsPort) state.device.wsPort = res.wsPort;
    if (typeof res.wsTls === 'boolean') state.device.wsTls = res.wsTls;
    state.device.connected = true;
    state.device.reconnecting = false;
    state.device.reconnectAttempts = 0;
    safeSessionSet(TAB_DEV_CODE_KEY, code);
    const secInput = $('input-device-secret');
    if (secInput) secInput.value = '';

    // Load durable IndexedDB inbox for this deviceCode BEFORE connecting WS
    state.device.alerts = await idbLoadDeviceAlerts(code);

    const magicBanner = $('magic-connecting-banner');
    if (magicBanner) magicBanner.hidden = true;

    renderDeviceViews();
    openDeviceWebSocket();
    startExpirySweep();
    loadDeviceReports();
  } catch (err) {
    if (isReconnect) {
      if (err.status === 401 || err.status === 403 || err.status === 429) {
        teardownDeviceToLogin('closed');
        showToast(err.message, 'error');
      } else {
        scheduleDeviceReconnect();
      }
    } else {
      const magicBanner = $('magic-connecting-banner');
      if (magicBanner) magicBanner.hidden = true;
      if (errEl) {
        errEl.textContent = err.message || t(state.lang, 'errNetwork');
        errEl.hidden = false;
      }
    }
  } finally {
    state.device.connecting = false;
    if (connectBtn) {
      connectBtn.disabled = false;
      connectBtn.textContent = t(state.lang, 'btnDeviceConnect');
    }
  }
}

function openDeviceWebSocket() {
  closeDeviceWsOnly();
  const wsUrl = buildDeviceWsUrl({
    hostname: location.hostname,
    wsPort: state.device.wsPort,
    wsTls: state.device.wsTls,
  });

  state.device.wsState = 'CONNECTING';
  renderTechDrawer();

  let ws;
  try {
    ws = new WebSocket(wsUrl);
  } catch {
    state.device.wsState = 'ERROR';
    scheduleDeviceReconnect();
    return;
  }
  state.device.ws = ws;

  ws.addEventListener('open', () => {
    if (state.device.ws !== ws) return;
    state.device.wsState = 'AUTHENTICATING';
    ws.send(JSON.stringify({ type: 'AUTH', token: state.device.token }));
    state.device.pingTimer = setInterval(() => {
      if (ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify({ type: 'PING' }));
      }
    }, 25_000);
    renderTechDrawer();
  });

  ws.addEventListener('message', (ev) => {
    if (state.device.ws !== ws) return;
    let msg;
    try {
      msg = JSON.parse(ev.data);
    } catch {
      return;
    }
    handleDeviceWsMessage(msg);
  });

  ws.addEventListener('close', () => {
    if (state.device.ws !== ws) return;
    clearInterval(state.device.pingTimer);
    state.device.pingTimer = null;
    state.device.ws = null;
    state.device.wsState = 'CLOSED';
    renderTechDrawer();

    if (
      shouldAutoReconnectDevice({
        manualDisconnect: state.device.manualDisconnect,
        replacedByNewSession: state.device.replacedByNewSession,
        sessionClosedByServer: state.device.sessionClosedByServer,
        hasCredentials: Boolean(state.device.creds),
      })
    ) {
      state.device.reconnecting = true;
      renderDeviceWorkstation();
      scheduleDeviceReconnect();
    }
  });

  ws.addEventListener('error', () => {
    // Close event handles reconnect
  });
}

function closeDeviceWsOnly() {
  if (state.device.pingTimer) {
    clearInterval(state.device.pingTimer);
    state.device.pingTimer = null;
  }
  if (state.device.reconnectTimer) {
    clearTimeout(state.device.reconnectTimer);
    state.device.reconnectTimer = null;
  }
  if (state.device.ws) {
    const old = state.device.ws;
    state.device.ws = null;
    try { old.close(); } catch { /* ignore */ }
  }
}

function scheduleDeviceReconnect() {
  if (
    !shouldAutoReconnectDevice({
      manualDisconnect: state.device.manualDisconnect,
      replacedByNewSession: state.device.replacedByNewSession,
      sessionClosedByServer: state.device.sessionClosedByServer,
      hasCredentials: Boolean(state.device.creds),
    })
  ) {
    return;
  }
  if (state.device.reconnectTimer) clearTimeout(state.device.reconnectTimer);
  const delay = computeReconnectDelayMs(state.device.reconnectAttempts++, Math.random());
  state.device.reconnectTimer = setTimeout(() => {
    if (!state.device.creds) return;
    connectDevice(state.device.creds.deviceCode, state.device.creds.secret, { isReconnect: true });
  }, delay);
}

function startExpirySweep() {
  if (state.device.expiryTimer) clearInterval(state.device.expiryTimer);
  state.device.expiryTimer = setInterval(() => {
    if (!state.device.connected) return;
    renderDeviceAlerts();
    renderEmergencyState();
  }, 10_000);
}

function teardownDeviceToLogin(bannerKind = null) {
  audio.stopSiren();
  closeDeviceWsOnly();
  closeModal();
  if (state.device.expiryTimer) {
    clearInterval(state.device.expiryTimer);
    state.device.expiryTimer = null;
  }
  state.device.connected = false;
  state.device.reconnecting = false;
  state.device.token = null;
  state.device.creds = null;
  state.device.wsState = 'CLOSED';
  state.device.disconnectBanner = bannerKind;
  renderDeviceViews();
  renderEmergencyState();
}

async function disconnectDeviceManual() {
  state.device.manualDisconnect = true;
  const tok = state.device.token;
  teardownDeviceToLogin(null);
  if (tok) {
    try {
      await apiJson('/api/device/logout', { method: 'POST', token: tok });
    } catch {
      // Best effort
    }
  }
}

function sendDeviceSync() {
  const ws = state.device.ws;
  if (!ws || ws.readyState !== WebSocket.OPEN) return;
  const knownLatestRevisionByAlert = buildKnownLatestRevisionMap(state.device.alerts);
  ws.send(JSON.stringify({ type: 'SYNC', knownLatestRevisionByAlert }));
}

async function sendDeviceAck({ kind, alertId, revision, deliveryId }) {
  const payload = { kind, alertId, revision };
  if (deliveryId) payload.deliveryId = deliveryId;

  const ws = state.device.ws;
  if (ws && ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify({ type: 'ACK', ...payload }));
    return;
  }
  if (state.device.token) {
    try {
      await apiJson('/api/device/ack', {
        method: 'POST',
        body: payload,
        token: state.device.token,
      });
    } catch {
      // Retry will happen on next SYNC
    }
  }
}

async function handleDeviceWsMessage(msg) {
  const type = msg?.type;
  const deviceCode = state.device.info?.deviceCode;

  if (type === 'CONNECTED') {
    const dev = msg.device || msg.payload?.device;
    if (dev) state.device.info = { ...state.device.info, ...dev };
    state.device.wsState = 'OPEN';
    state.device.reconnecting = false;
    state.device.reconnectAttempts = 0;
    renderDeviceWorkstation();
    renderTechDrawer();
    sendDeviceSync();
    return;
  }

  if (type === 'PONG') return;

  if (type === 'SYNC_RESULT') {
    const alerts = msg.alerts || msg.payload?.alerts || [];
    const tombstones = msg.tombstones || msg.payload?.tombstones || [];
    const fullReset = Boolean(msg.fullReset || msg.payload?.fullReset);

    if (fullReset) {
      state.device.alerts.clear();
      state.device.minimizedOverlays.clear();
      state.device.reports = [];
      if (deviceCode) await idbClearDeviceAlerts(deviceCode);
      audio.stopSiren();
      renderDeviceReports();
    }

    for (const tomb of tombstones) {
      const tombState = String(tomb?.state || '').toUpperCase();
      const tombReason = String(tomb?.reason || '').toLowerCase();
      if (tombState === 'PURGED' || tombReason === 'server_reset') {
        const pid = String(tomb?.alertId || '');
        if (pid) {
          state.device.alerts.delete(pid);
          if (deviceCode) await idbDeleteDeviceAlert(deviceCode, pid);
        }
        continue;
      }
      const res = applyCancelOrTombstone(state.device.alerts, tomb);
      if (res.changed && deviceCode) {
        await idbPutDeviceAlert(deviceCode, res.record);
        if (res.hadActive) {
          await sendDeviceAck({
            kind: 'CANCEL',
            alertId: res.alertId,
            revision: res.revision,
            deliveryId: res.deliveryId,
          });
        }
      }
    }

    let playEmergency = false;
    let playGentle = false;

    for (const item of alerts) {
      const res = mergeIncomingAlert(state.device.alerts, item);
      if (res.action === 'IGNORE_STALE' || !res.alert) continue;
      // Durable-first: persist to IndexedDB BEFORE sending ACK_RECEIVED!
      if (deviceCode) await idbPutDeviceAlert(deviceCode, res.alert);
      await sendDeviceAck({
        kind: 'RECEIVED',
        alertId: res.alert.alertId,
        revision: res.alert.revision,
        deliveryId: res.alert.deliveryId,
      });
      res.alert.receivedAcked = true;
      if (deviceCode) await idbPutDeviceAlert(deviceCode, res.alert);
      if (res.shouldPopup) {
        state.device.minimizedOverlays.delete(`${res.alert.alertId}:${res.alert.revision}`);
        if (isFullScreenPriority(res.alert.priority)) playEmergency = true;
        else playGentle = true;
      }
    }

    renderDeviceAlerts();
    renderTechDrawer();
    renderEmergencyState();
    if (playEmergency) audio.startSiren();
    else if (playGentle) audio.playChime();
    return;
  }

  if (type === 'ALERT_PUSH') {
    const payload = msg.payload || msg;
    const res = mergeIncomingAlert(state.device.alerts, payload);
    if (res.action === 'IGNORE_STALE' || !res.alert) return;

    // Durable-first: persist to IndexedDB BEFORE ACK_RECEIVED!
    if (deviceCode) await idbPutDeviceAlert(deviceCode, res.alert);
    await sendDeviceAck({
      kind: 'RECEIVED',
      alertId: res.alert.alertId,
      revision: res.alert.revision,
      deliveryId: res.alert.deliveryId,
    });
    res.alert.receivedAcked = true;
    if (deviceCode) await idbPutDeviceAlert(deviceCode, res.alert);

    if (res.shouldPopup) {
      state.device.minimizedOverlays.delete(`${res.alert.alertId}:${res.alert.revision}`);
    }

    renderDeviceAlerts();
    renderTechDrawer();
    renderEmergencyState();

    if (res.shouldPopup) {
      if (isFullScreenPriority(res.alert.priority)) {
        audio.startSiren();
      } else {
        audio.playChime();
      }
    }
    return;
  }

  if (type === 'CANCEL_PUSH') {
    const payload = msg.payload || msg;
    const res = applyCancelOrTombstone(state.device.alerts, payload);
    if (res.changed && deviceCode) {
      await idbPutDeviceAlert(deviceCode, res.record);
    }
    await sendDeviceAck({
      kind: 'CANCEL',
      alertId: res.alertId || payload.alertId,
      revision: res.revision || payload.revision || 1,
      deliveryId: res.deliveryId || payload.deliveryId || null,
    });
    renderDeviceAlerts();
    renderTechDrawer();
    renderEmergencyState();
    return;
  }

  if (type === 'REPORT_UPDATE') {
    const rep = msg.payload?.report || msg.report;
    if (rep && (rep.reportId || rep.sosId)) {
      upsertDeviceReport(rep);
      renderDeviceReports();
    }
    return;
  }

  if (type === 'DISCONNECTED') {
    const reason = msg.reason || msg.payload?.reason || 'SESSION_CLOSED';
    if (reason === 'REPLACED_BY_NEW_SESSION') {
      state.device.replacedByNewSession = true;
      teardownDeviceToLogin('replaced');
    } else {
      state.device.sessionClosedByServer = true;
      teardownDeviceToLogin('closed');
    }
  }
}

async function confirmAlertUser(alertId) {
  const rec = state.device.alerts.get(alertId);
  if (!rec) return;
  const deviceCode = state.device.info?.deviceCode;
  const btn = $('btn-ov-confirm');
  if (btn) {
    btn.disabled = true;
    btn.textContent = t(state.lang, 'overlayConfirmSending');
  }

  try {
    await sendDeviceAck({
      kind: 'USER',
      alertId: rec.alertId,
      revision: rec.revision,
      deliveryId: rec.deliveryId,
    });
    rec.userAcked = true;
    if (deviceCode) await idbPutDeviceAlert(deviceCode, rec);
    renderDeviceAlerts();
    renderEmergencyState();
    showToast(t(state.lang, 'alertAckedBadge'), 'ok');
  } finally {
    if (btn) {
      btn.disabled = false;
      btn.textContent = t(state.lang, 'overlayConfirmCta');
    }
  }
}

async function loadDeviceReports() {
  if (!state.device.token) return;
  try {
    const res = await apiJson('/api/device/reports?includeZones=true', {
      token: state.device.token,
    });
    if (Array.isArray(res.reports)) {
      state.device.reports = res.reports;
    }
    if (Array.isArray(res.floors) && res.floors.length > 0 && state.topology.floors.length === 0) {
      state.topology.floors = res.floors;
      state.topology.zones = res.zones || [];
      renderTopologyControls();
    }
    renderDeviceReports();
  } catch {
    // Non-fatal
  }
}

function upsertDeviceReport(rep) {
  const id = rep.reportId || rep.sosId;
  const idx = state.device.reports.findIndex((r) => (r.reportId || r.sosId) === id);
  if (idx >= 0) state.device.reports[idx] = { ...state.device.reports[idx], ...rep };
  else state.device.reports.unshift(rep);
}

// ---- Device UI Rendering ---------------------------------------------------

function renderDeviceViews() {
  const connected = state.device.connected;
  $('device-login-view').hidden = connected;
  $('device-workstation-view').hidden = !connected;

  // Disconnect banner
  const banner = $('device-disconnect-banner');
  if (banner) {
    if (!connected && state.device.disconnectBanner) {
      banner.hidden = false;
      banner.classList.toggle('is-danger', state.device.disconnectBanner === 'replaced');
      $('device-disconnect-title').textContent = t(
        state.lang,
        state.device.disconnectBanner === 'replaced'
          ? 'replacedBannerTitle'
          : 'sessionClosedBannerTitle'
      );
      $('device-disconnect-desc').textContent = t(
        state.lang,
        state.device.disconnectBanner === 'replaced'
          ? 'replacedBannerBody'
          : 'sessionClosedBannerBody'
      );
    } else {
      banner.hidden = true;
    }
  }

  renderDeviceWorkstation();
  renderDeviceAlerts();
  renderDeviceReports();
  renderTechDrawer();
}

function renderDeviceWorkstation() {
  const navDot = $('device-nav-dot');
  if (navDot) {
    navDot.hidden = !state.device.connected;
    navDot.classList.toggle('is-warn', state.device.reconnecting);
  }
  if (!state.device.connected || !state.device.info) return;

  const info = state.device.info;
  const roomTitle = info.zoneLabel || info.zoneCode || info.deviceCode;
  $('dev-room-title').textContent = roomTitle;
  $('dev-floor-label').textContent = info.floorNumber
    ? t(state.lang, 'floorN', { n: info.floorNumber })
    : '—';
  $('dev-code-label').textContent = info.deviceCode || '—';

  const pill = $('dev-conn-pill');
  const pillText = $('dev-conn-text');
  if (state.device.reconnecting) {
    pill.className = 'status-pill is-warn';
    pillText.textContent = t(state.lang, 'statusReconnecting');
  } else {
    pill.className = 'status-pill is-ok';
    pillText.textContent = t(state.lang, 'statusOnline');
  }

  const soundBtn = $('btn-sound-toggle');
  if (soundBtn) {
    soundBtn.setAttribute('aria-pressed', String(state.device.soundEnabled));
    $('sound-icon').textContent = state.device.soundEnabled ? '🔊' : '🔇';
    $('sound-label').textContent = t(state.lang, state.device.soundEnabled ? 'soundOn' : 'soundOff');
  }
}

function renderDeviceAlerts() {
  const list = $('device-alerts-list');
  const countEl = $('active-alerts-count');
  if (!list) return;

  const active = selectActiveAlerts(state.device.alerts);
  if (countEl) countEl.textContent = String(active.length);

  if (active.length === 0) {
    list.innerHTML = `<p class="feed-empty">${escapeHtml(t(state.lang, 'activeAlertsEmpty'))}</p>`;
    return;
  }

  list.innerHTML = active
    .map((a) => {
      const prioClass = `badge-${a.priority.toLowerCase()}`;
      const ackMarkup = a.userAcked
        ? `<span class="badge badge-ok">✓ ${escapeHtml(t(state.lang, 'alertAckedBadge'))}</span>`
        : `<button type="button" class="btn btn-primary btn-sm" data-ack-alert="${escapeHtml(a.alertId)}">${escapeHtml(
            t(state.lang, isFullScreenPriority(a.priority) ? 'btnAckSafe' : 'btnAckRead')
          )}</button>`;
      const expText = a.expiresAt
        ? `<span>${escapeHtml(t(state.lang, 'alertExpiresAt', { time: formatTime(a.expiresAt, state.lang) }))}</span>`
        : '';

      return `
        <article class="feed-row">
          <div class="feed-row-head">
            <div class="feed-row-badges">
              <span class="badge ${prioClass}">${escapeHtml(formatPriority(state.lang, a.priority))}</span>
              <span class="badge badge-muted">${escapeHtml(t(state.lang, 'alertRev', { rev: a.revision }))}</span>
              ${a.simulation ? `<span class="tag-quiet">${escapeHtml(t(state.lang, 'badgeSimulation'))}</span>` : ''}
            </div>
            ${ackMarkup}
          </div>
          <h3 class="feed-row-title">${escapeHtml(a.title)}</h3>
          <p class="feed-row-body">${escapeHtml(a.instruction)}</p>
          <div class="feed-row-meta tabular">
            <span>${escapeHtml(formatCategory(state.lang, a.category))}</span>
            <span>${escapeHtml(formatTime(a.createdAt || a.receivedAt, state.lang))}</span>
            ${expText}
          </div>
        </article>`;
    })
    .join('');
}

function renderDeviceReports() {
  const list = $('device-reports-list');
  const countEl = $('my-reports-count');
  if (!list) return;

  const reports = state.device.reports || [];
  if (countEl) countEl.textContent = String(reports.length);

  if (reports.length === 0) {
    list.innerHTML = `<p class="feed-empty">${escapeHtml(t(state.lang, 'myReportsEmpty'))}</p>`;
    return;
  }

  list.innerHTML = reports
    .map((r) => {
      const isSos = String(r.reportType || 'SOS').toUpperCase() !== 'FACILITY';
      const st = String(r.status || 'OPEN').toUpperCase();
      const stClass =
        st === 'RESOLVED'
          ? 'badge-ok'
          : st === 'ESCALATED'
          ? 'badge-critical'
          : st === 'IN_PROGRESS'
          ? 'badge-warning'
          : 'badge-info';
      const area = r.affectedZoneLabel || r.affectedZone || r.zoneLabel || r.zoneCode || '';
      const asset = r.affectedAsset ? ` — ${r.affectedAsset}` : '';
      return `
        <article class="feed-row">
          <div class="feed-row-head">
            <div class="feed-row-badges">
              <span class="badge ${isSos ? 'badge-critical' : 'badge-info'}">${isSos ? 'SOS' : escapeHtml(t(state.lang, 'filterFacility'))}</span>
              <span class="badge ${stClass}">${escapeHtml(formatReportStatus(state.lang, st))}</span>
            </div>
            <span class="muted-label tabular">${escapeHtml(formatTime(r.updatedAt || r.at, state.lang))}</span>
          </div>
          <h3 class="feed-row-title">${escapeHtml(formatCategory(state.lang, r.category || r.kind))}${escapeHtml(asset)}</h3>
          ${r.note ? `<p class="feed-row-body">${escapeHtml(r.note)}</p>` : ''}
          ${area ? `<div class="feed-row-meta"><span>${escapeHtml(area)}</span></div>` : ''}
          ${r.operatorNote ? `<div class="feed-row-opnote">${escapeHtml(r.operatorNote)}</div>` : ''}
        </article>`;
    })
    .join('');
}

function renderTechDrawer() {
  const hostEl = $('tech-host');
  if (!hostEl) return;
  hostEl.textContent = location.host;
  const wsUrl = buildDeviceWsUrl({
    hostname: location.hostname,
    wsPort: state.device.wsPort,
    wsTls: state.device.wsTls,
  });
  $('tech-ws').textContent = `${wsUrl} (${state.device.wsState})`;
  $('tech-session').textContent = state.device.info?.sessionId || '—';
  $('tech-building').textContent = state.device.info?.buildingId || state.health?.buildingId || '—';
  $('tech-ha').textContent = state.health?.haRole
    ? `${state.health.haRole} (epoch ${state.health.haEpoch ?? 1})`
    : '—';
  $('tech-db').textContent = state.health?.dbDialect || '—';
  $('tech-idb').textContent = t(state.lang, 'techInboxCount', { count: state.device.alerts.size });
}

function renderEmergencyState() {
  const active = selectActiveAlerts(state.device.alerts);
  const unackedCount = active.filter((a) => !a.userAcked).length;
  const navBadge = $('device-nav-badge');
  if (navBadge) {
    navBadge.hidden = !state.device.connected || unackedCount === 0;
    navBadge.textContent = String(unackedCount);
  }

  // Full-screen takeover for unconfirmed CRITICAL / EMERGENCY
  const blocking = state.device.connected
    ? selectBlockingEmergencyAlert(state.device.alerts, state.device.minimizedOverlays)
    : null;
  const anyUnackedEmergency = state.device.connected
    ? selectBlockingEmergencyAlert(state.device.alerts, new Set())
    : null;

  const overlay = $('emergency-overlay');
  const bgBar = $('bg-emergency-bar');

  if (!anyUnackedEmergency) {
    audio.stopSiren();
  }

  if (blocking && state.mode === 'device') {
    overlay.hidden = false;
    overlay.classList.toggle('is-emergency', blocking.priority === 'EMERGENCY');
    $('ov-priority-label').textContent = `${blocking.priority} — ${formatPriority(state.lang, blocking.priority)}`;
    $('ov-sim-badge').hidden = !blocking.simulation;
    $('ov-title').textContent = blocking.title;
    $('ov-instruction').textContent = blocking.instruction;
    $('ov-zone-meta').textContent = t(state.lang, 'overlayZoneMeta', {
      floor: state.device.info?.floorNumber || '—',
      zone: state.device.info?.zoneLabel || state.device.info?.zoneCode || '—',
      device: state.device.info?.deviceCode || '—',
    });
    $('ov-time').textContent = `${formatCategory(state.lang, blocking.category)} — ${formatTime(
      blocking.createdAt || blocking.receivedAt,
      state.lang
    )}`;
    $('btn-ov-sound').textContent = state.device.soundEnabled ? '🔊' : '🔇';
    $('btn-ov-confirm').dataset.alertId = blocking.alertId;
    $('btn-ov-minimize').dataset.alertKey = `${blocking.alertId}:${blocking.revision}`;
    updateAudioHint();
  } else {
    overlay.hidden = true;
  }

  // Show pinned crimson emergency bar when in Command/Admin mode OR when user minimized the overlay
  const showBgBar = Boolean(anyUnackedEmergency && (state.mode !== 'device' || !blocking));
  if (bgBar) {
    bgBar.hidden = !showBgBar;
    if (showBgBar) {
      $('bg-emergency-text').textContent = t(state.lang, 'bgAlertBanner', {
        device: state.device.info?.deviceCode || '—',
        title: anyUnackedEmergency.title,
      });
    }
  }
}

// ---- SOS & Facility Modals -------------------------------------------------

function openSosModal() {
  if (!state.device.connected || !state.device.info) return;
  const info = state.device.info;
  const catOptions = SOS_CATEGORIES.map(
    (c) => `<option value="${c}">${escapeHtml(formatCategory(state.lang, c))}</option>`
  ).join('');

  openModal(
    t(state.lang, 'sosModalTitle'),
    `
      <p class="section-note" style="margin-top:0">
        ${escapeHtml(
          t(state.lang, 'sosModalDesc', {
            floor: info.floorNumber || '—',
            zone: info.zoneLabel || info.zoneCode || '—',
          })
        )}
      </p>
      <form id="modal-sos-form" class="form-stack">
        <div class="field">
          <label for="sos-category">${escapeHtml(t(state.lang, 'sosCategoryLabel'))}</label>
          <select id="sos-category" class="select">${catOptions}</select>
        </div>
        <div class="field">
          <label for="sos-note">${escapeHtml(t(state.lang, 'sosNoteLabel'))}</label>
          <textarea id="sos-note" class="textarea" rows="3" maxlength="200" placeholder="${escapeHtml(
            t(state.lang, 'sosNotePlaceholder')
          )}"></textarea>
        </div>
        <div id="sos-modal-error" class="form-error" hidden></div>
        <div class="modal-actions">
          <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnCancel'))}</button>
          <button type="submit" class="btn btn-danger">${escapeHtml(t(state.lang, 'btnSendSos'))}</button>
        </div>
      </form>
    `
  );

  $('modal-sos-form')?.addEventListener('submit', async (e) => {
    e.preventDefault();
    const category = $('sos-category').value;
    const note = $('sos-note').value.trim();
    const errEl = $('sos-modal-error');
    const submitBtn = e.target.querySelector('button[type="submit"]');
    submitBtn.disabled = true;
    errEl.hidden = true;
    try {
      const res = await apiJson('/api/device/sos', {
        method: 'POST',
        token: state.device.token,
        body: { reportType: 'SOS', category, note },
      });
      if (res.report) {
        upsertDeviceReport(res.report);
        renderDeviceReports();
      }
      closeModal();
      showToast(
        t(state.lang, res.duplicate ? 'reportDuplicateToast' : 'reportSentToast'),
        'ok'
      );
    } catch (err) {
      errEl.textContent = err.message;
      errEl.hidden = false;
      submitBtn.disabled = false;
    }
  });
}

function openFacilityModal() {
  if (!state.device.connected || !state.device.info) return;
  const info = state.device.info;
  const floors = state.topology.floors || [];
  const defaultFloor = info.floorNumber || (floors[0]?.floorNumber ?? 1);
  const catOptions = FACILITY_CATEGORIES.map(
    (c) => `<option value="${c}">${escapeHtml(formatCategory(state.lang, c))}</option>`
  ).join('');
  const floorOptions = (floors.length > 0 ? floors : [{ floorNumber: defaultFloor }])
    .map(
      (f) =>
        `<option value="${f.floorNumber}"${Number(f.floorNumber) === Number(defaultFloor) ? ' selected' : ''}>${escapeHtml(
          t(state.lang, 'floorN', { n: f.floorNumber })
        )}</option>`
    )
    .join('');

  openModal(
    t(state.lang, 'facilityModalTitle'),
    `
      <p class="section-note" style="margin-top:0">${escapeHtml(t(state.lang, 'facilityModalDesc'))}</p>
      <form id="modal-fac-form" class="form-stack">
        <div class="field">
          <label for="fac-category">${escapeHtml(t(state.lang, 'facilityCategoryLabel'))}</label>
          <select id="fac-category" class="select">${catOptions}</select>
        </div>
        <div class="field-row">
          <div class="field">
            <label for="fac-floor">${escapeHtml(t(state.lang, 'facilityFloorLabel'))}</label>
            <select id="fac-floor" class="select">${floorOptions}</select>
          </div>
          <div class="field">
            <label for="fac-zone">${escapeHtml(t(state.lang, 'facilityZoneLabel'))}</label>
            <select id="fac-zone" class="select"></select>
          </div>
        </div>
        <div class="field">
          <label for="fac-asset">${escapeHtml(t(state.lang, 'facilityAssetLabel'))}</label>
          <input id="fac-asset" class="input" type="text" maxlength="80" placeholder="${escapeHtml(
            t(state.lang, 'facilityAssetPlaceholder')
          )}" />
        </div>
        <div class="field">
          <label for="fac-note">${escapeHtml(t(state.lang, 'facilityNoteLabel'))}</label>
          <textarea id="fac-note" class="textarea" rows="3" maxlength="300" placeholder="${escapeHtml(
            t(state.lang, 'facilityNotePlaceholder')
          )}"></textarea>
        </div>
        <div id="fac-modal-error" class="form-error" hidden></div>
        <div class="modal-actions">
          <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnCancel'))}</button>
          <button type="submit" class="btn btn-primary">${escapeHtml(t(state.lang, 'btnSendFacility'))}</button>
        </div>
      </form>
    `
  );

  const populateFacZones = (flr, selectedZone = '') => {
    const sel = $('fac-zone');
    if (!sel) return;
    const list = (state.topology.zones || []).filter((z) => Number(z.floorNumber) === Number(flr));
    sel.innerHTML = list
      .map(
        (z) =>
          `<option value="${escapeHtml(z.zoneCode)}"${z.zoneCode === selectedZone ? ' selected' : ''}>${escapeHtml(
            z.zoneCode
          )} — ${escapeHtml(z.label || '')}</option>`
      )
      .join('');
    if (list.length === 0 && info.zoneCode) {
      sel.innerHTML = `<option value="${escapeHtml(info.zoneCode)}">${escapeHtml(info.zoneCode)}</option>`;
    }
  };
  populateFacZones(defaultFloor, info.zoneCode || '');
  $('fac-floor')?.addEventListener('change', (e) => populateFacZones(e.target.value));

  $('modal-fac-form')?.addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('fac-modal-error');
    const submitBtn = e.target.querySelector('button[type="submit"]');
    submitBtn.disabled = true;
    errEl.hidden = true;
    try {
      const res = await apiJson('/api/device/sos', {
        method: 'POST',
        token: state.device.token,
        body: {
          reportType: 'FACILITY',
          category: $('fac-category').value,
          affectedFloor: Number($('fac-floor').value) || info.floorNumber,
          affectedZone: $('fac-zone').value || info.zoneCode,
          affectedAsset: $('fac-asset').value.trim() || undefined,
          note: $('fac-note').value.trim(),
        },
      });
      if (res.report) {
        upsertDeviceReport(res.report);
        renderDeviceReports();
      }
      closeModal();
      showToast(
        t(state.lang, res.duplicate ? 'reportDuplicateToast' : 'reportSentToast'),
        'ok'
      );
    } catch (err) {
      errEl.textContent = err.message;
      errEl.hidden = false;
      submitBtn.disabled = false;
    }
  });
}

// ---- Command & Admin Authentication (Dual Transparent Token for Admin) -----

async function loginCommand(username, password) {
  const errEl = $('cmd-login-error');
  const btn = $('btn-cmd-login');
  errEl.hidden = true;

  if (!username || !password) {
    errEl.textContent = t(state.lang, 'errRequiredFields');
    errEl.hidden = false;
    return;
  }

  btn.disabled = true;
  btn.textContent = t(state.lang, 'btnCmdLoggingIn');
  try {
    const op = await apiJson('/api/operator/login', {
      method: 'POST',
      body: { username, password },
    });
    state.cmd.operatorToken = op.token;
    state.cmd.username = op.username || username;
    state.cmd.role = op.role;
    state.cmd.adminToken = null;

    // If SYSTEM_ADMIN, transparently acquire admin Bearer token so admin never logs in twice!
    if (op.role === 'SYSTEM_ADMIN') {
      try {
        const adm = await apiJson('/api/admin/login', {
          method: 'POST',
          body: { username, password },
        });
        state.cmd.adminToken = adm.token;
      } catch {
        // Non-fatal: operator controls still work
      }
    }

    $('input-cmd-pass').value = '';
    $('cmd-login-view').hidden = true;
    $('cmd-console-view').hidden = false;

    renderCommandHeader();
    setCommandSubtab('broadcast');
    await loadTemplates();
    loadCommandReports({ silent: true });
    loadSensorPolicyAndCountdowns({ silent: true });
  } catch (err) {
    errEl.textContent = err.message || t(state.lang, 'errNetwork');
    errEl.hidden = false;
  } finally {
    btn.disabled = false;
    btn.textContent = t(state.lang, 'btnCmdLogin');
  }
}

async function logoutCommand() {
  stopCommandPolling();
  const opTok = state.cmd.operatorToken;
  const admTok = state.cmd.adminToken;

  state.cmd.operatorToken = null;
  state.cmd.adminToken = null;
  state.cmd.username = null;
  state.cmd.role = null;
  state.cmd.trackedAlertId = null;
  state.cmd.trackedAlertStatus = null;
  state.cmd.pendingEscalationReportId = null;
  state.cmd.auditVerify = null;
  state.cmd.adminAudit = [];
  state.cmd.adminAuditTotal = 0;
  state.cmd.adminAuditSeverityCounts = { CRITICAL: 0, EMERGENCY: 0, WARNING: 0, INFO: 0 };
  state.cmd.offsiteConfig = null;
  state.cmd.offsiteDispatches = [];
  state.cmd.offsiteTestResult = null;
  for (const id of ['wc-offsite-tg-token', 'wc-offsite-smtp-pass', 'wc-offsite-wh-secret']) {
    const el = $(id);
    if (el) el.value = '';
  }
  state.cmd.sensorCountdowns = [];
  renderSensorCountdownBar();

  $('cmd-console-view').hidden = true;
  $('cmd-login-view').hidden = false;

  if (opTok) apiJson('/api/operator/logout', { method: 'POST', token: opTok }).catch(() => {});
  if (admTok) apiJson('/api/admin/logout', { method: 'POST', token: admTok }).catch(() => {});
}

function renderCommandHeader() {
  if (!state.cmd.operatorToken) return;
  $('cmd-user-name').textContent = state.cmd.username || '—';
  $('cmd-user-role').textContent = formatRole(state.lang, state.cmd.role);
  const isAdmin = state.cmd.role === 'SYSTEM_ADMIN' && Boolean(state.cmd.adminToken);
  $('subtab-admin').hidden = !isAdmin;
}

function setCommandSubtab(tab) {
  if (tab === 'admin' && (state.cmd.role !== 'SYSTEM_ADMIN' || !state.cmd.adminToken)) {
    tab = 'broadcast';
  }
  state.cmd.subtab = tab;

  for (const btn of document.querySelectorAll('#cmd-console-view [data-subtab]')) {
    const active = btn.dataset.subtab === tab;
    btn.classList.toggle('is-active', active);
    btn.setAttribute('aria-selected', String(active));
  }

  $('panel-broadcast').hidden = tab !== 'broadcast';
  $('panel-reports').hidden = tab !== 'reports';
  $('panel-admin').hidden = tab !== 'admin';

  syncCommandPolling();
  if (tab === 'reports') loadCommandReports();
  if (tab === 'admin') refreshAdminAll();
}

function stopCommandPolling() {
  if (state.cmd.rollCallTimer) {
    clearInterval(state.cmd.rollCallTimer);
    state.cmd.rollCallTimer = null;
  }
  if (state.cmd.reportsTimer) {
    clearInterval(state.cmd.reportsTimer);
    state.cmd.reportsTimer = null;
  }
  if (state.cmd.sensorPollTimer) {
    clearInterval(state.cmd.sensorPollTimer);
    state.cmd.sensorPollTimer = null;
  }
  if (state.cmd.sensorTickTimer) {
    clearInterval(state.cmd.sensorTickTimer);
    state.cmd.sensorTickTimer = null;
  }
}

function syncCommandPolling() {
  stopCommandPolling();
  if (state.mode !== 'command' || !state.cmd.operatorToken) return;

  // Poll 10s sensor countdowns & LIVE/DRILL systemMode continuously while in Command Console
  state.cmd.sensorPollTimer = setInterval(() => {
    loadSensorPolicyAndCountdowns({ silent: true });
  }, 2000);
  state.cmd.sensorTickTimer = setInterval(() => {
    if (state.cmd.sensorCountdowns.length > 0) renderSensorCountdownBar();
  }, 500);

  if (state.cmd.subtab === 'broadcast' && state.cmd.trackedAlertId) {
    state.cmd.rollCallTimer = setInterval(() => {
      if (state.cmd.trackedAlertStatus?.state === 'ACTIVE') {
        loadRollCall(state.cmd.trackedAlertId, { silent: true });
      }
    }, 4000);
  } else if (state.cmd.subtab === 'reports') {
    state.cmd.reportsTimer = setInterval(() => {
      loadCommandReports({ silent: true });
    }, 6000);
  }
}

async function loadSensorPolicyAndCountdowns({ silent = false } = {}) {
  if (!state.cmd.operatorToken) return;
  try {
    const res = await apiJson('/api/sensor-policy', { token: state.cmd.operatorToken });
    const mode = String(res.systemMode || res.sensorPolicy?.systemMode || 'DRILL').toUpperCase();
    state.cmd.systemMode = mode === 'LIVE' ? 'LIVE' : 'DRILL';
    state.cmd.sensorCountdowns = Array.isArray(res.pendingSensorCountdowns)
      ? res.pendingSensorCountdowns
      : [];
    renderSystemModeBadge();
    renderSensorCountdownBar();
  } catch (err) {
    if (!silent) showToast(err.message, 'error');
  }
}

function renderSystemModeBadge() {
  const badge = $('cmd-sysmode-badge');
  const btn = $('btn-cmd-sysmode');
  if (!badge || !btn) return;
  const isLive = state.cmd.systemMode === 'LIVE';
  badge.textContent = isLive ? t(state.lang, 'sysModeLive') : t(state.lang, 'sysModeDrill');
  btn.classList.toggle('btn-danger-outline', isLive);
  btn.classList.toggle('btn-quiet', !isLive);
  const simCheck = $('bc-simulation');
  if (simCheck && !simCheck.dataset.userTouched) {
    simCheck.checked = !isLive;
  }
}

async function toggleSystemMode() {
  if (!state.cmd.operatorToken) return;
  const next = state.cmd.systemMode === 'LIVE' ? 'DRILL' : 'LIVE';
  try {
    const res = await apiJson('/api/sensor-policy', {
      method: 'POST',
      token: state.cmd.operatorToken,
      body: { systemMode: next },
    });
    state.cmd.systemMode = String(res.systemMode || next).toUpperCase();
    renderSystemModeBadge();
    showToast(t(state.lang, 'sysModeSwitchedToast', { mode: state.cmd.systemMode }), 'ok');
  } catch (err) {
    showToast(err.message, 'error');
  }
}

function renderSensorCountdownBar() {
  const bar = $('cmd-sensor-countdown-bar');
  if (!bar) return;
  const list = state.cmd.sensorCountdowns || [];
  if (list.length === 0) {
    bar.hidden = true;
    bar.innerHTML = '';
    return;
  }
  const nowMs = Date.now();
  bar.hidden = false;
  bar.innerHTML = list
    .map((cd) => {
      const trigMs = Date.parse(cd.triggerAt || '');
      const remSec = Number.isFinite(trigMs)
        ? Math.max(0, Math.ceil((trigMs - nowMs) / 1000))
        : Number(cd.remainingSeconds || 0);
      const isFire = String(cd.category || '').toUpperCase() === 'SENSOR_FIRE';
      const titleKey = isFire ? 'sensorCdTitleFire' : 'sensorCdTitleGas';
      const titleText = t(state.lang, titleKey, { sec: remSec });
      const metaText = t(state.lang, 'sensorCdMeta', {
        device: cd.deviceCode || cd.deviceId || '—',
        floor: cd.floorNumber || '—',
        zone: cd.zoneLabel || cd.zoneCode || '—',
        scope: cd.targetScope || 'BUILDING',
      });
      return `
        <div class="sensor-countdown-card">
          <div class="sensor-countdown-info">
            <div class="sensor-countdown-title tabular">${escapeHtml(titleText)}</div>
            <div class="sensor-countdown-meta">${escapeHtml(metaText)}${cd.note ? ` — ${escapeHtml(cd.note)}` : ''}</div>
          </div>
          <div class="sensor-countdown-actions">
            <button type="button" class="btn btn-danger btn-sm" data-cd-fire="${escapeHtml(cd.reportId)}">${escapeHtml(t(state.lang, 'sensorCdFireNow'))}</button>
            <button type="button" class="btn btn-quiet btn-sm" data-cd-dismiss="${escapeHtml(cd.reportId)}">${escapeHtml(t(state.lang, 'sensorCdDismiss'))}</button>
          </div>
        </div>
      `;
    })
    .join('');
}

// ---- Command: Templates, Broadcast & Roll-Call -----------------------------

async function loadTemplates() {
  try {
    const res = await apiJson('/api/templates');
    state.templates = Array.isArray(res.templates) ? res.templates : [];
    if (Array.isArray(res.floors) && res.floors.length > 0) {
      state.topology.buildingId = res.buildingId || state.topology.buildingId;
      state.topology.floors = res.floors;
      state.topology.zones = res.zones || state.topology.zones;
      renderTopologyControls();
    }
    populateTemplateSelect();
  } catch {
    // Non-fatal
  }
}

function populateTemplateSelect() {
  const sel = $('bc-template');
  if (!sel) return;
  const prev = sel.value;
  sel.innerHTML =
    `<option value="">${escapeHtml(t(state.lang, 'templateCustom'))}</option>` +
    state.templates
      .map((tpl) => {
        const title = state.lang === 'en' ? (tpl.titleEn || tpl.titleVi) : (tpl.titleVi || tpl.titleEn);
        return `<option value="${escapeHtml(tpl.code)}">[${escapeHtml(tpl.priority)}] ${escapeHtml(title)}</option>`;
      })
      .join('');
  if (prev) sel.value = prev;
}

function applySelectedTemplate(code) {
  const tpl = state.templates.find((x) => x.code === code);
  if (!tpl) return;
  $('bc-priority').value = tpl.priority;
  $('bc-category').value = tpl.category;
  $('bc-title').value = state.lang === 'en' ? (tpl.titleEn || tpl.titleVi) : (tpl.titleVi || tpl.titleEn);
  $('bc-instruction').value = state.lang === 'en' ? (tpl.bodyEn || tpl.bodyVi) : (tpl.bodyVi || tpl.bodyEn);
}

async function publishBroadcast(e) {
  e.preventDefault();
  const errEl = $('broadcast-error');
  errEl.hidden = true;

  const title = $('bc-title').value.trim();
  const instruction = $('bc-instruction').value.trim();
  if (!title || !instruction) {
    errEl.textContent = t(state.lang, 'errRequiredFields');
    errEl.hidden = false;
    return;
  }

  const body = {
    title,
    instruction,
    category: $('bc-category').value,
    priority: $('bc-priority').value,
    simulation: $('bc-simulation').checked,
  };
  const floorVal = $('bc-floor').value;
  if (floorVal) body.floor = Number(floorVal);
  const zoneVal = $('bc-zone').value;
  if (zoneVal) body.zone = zoneVal;
  const expMin = Number($('bc-expires').value || 0);
  if (expMin > 0) body.expiresInMinutes = expMin;

  const btn = $('btn-publish');
  btn.disabled = true;
  try {
    const res = await apiJson('/api/publish', {
      method: 'POST',
      token: state.cmd.operatorToken,
      body,
    });
    const alertId = res.alertId;
    showToast(t(state.lang, 'alertPublishedToast', { count: res.deliveryCount ?? 0 }), 'ok');

    // If escalated from a Field Report, mark report as ESCALATED automatically
    if (state.cmd.pendingEscalationReportId && alertId) {
      const repId = state.cmd.pendingEscalationReportId;
      clearEscalationContext();
      apiJson('/api/operator/reports/status', {
        method: 'POST',
        token: state.cmd.operatorToken,
        body: { reportId: repId, status: 'ESCALATED', escalatedAlertId: alertId },
      }).catch(() => {});
    }

    if (alertId) {
      rememberRecentAlert({ alertId, title, priority: body.priority });
      selectTrackedAlert(alertId);
    }
  } catch (err) {
    errEl.textContent = err.message;
    errEl.hidden = false;
  } finally {
    btn.disabled = false;
  }
}

async function updateTrackedAlert() {
  if (!state.cmd.trackedAlertId) return;
  const errEl = $('broadcast-error');
  errEl.hidden = true;
  const title = $('bc-title').value.trim();
  const instruction = $('bc-instruction').value.trim();
  if (!title && !instruction) return;
  try {
    const res = await apiJson('/api/update', {
      method: 'POST',
      token: state.cmd.operatorToken,
      body: { alertId: state.cmd.trackedAlertId, title, instruction },
    });
    showToast(t(state.lang, 'alertUpdatedToast', { rev: res.revision ?? '' }), 'ok');
    loadRollCall(state.cmd.trackedAlertId);
  } catch (err) {
    errEl.textContent = err.message;
    errEl.hidden = false;
  }
}

async function cancelTrackedAlert() {
  if (!state.cmd.trackedAlertId) return;
  const errEl = $('broadcast-error');
  errEl.hidden = true;
  try {
    await apiJson('/api/cancel', {
      method: 'POST',
      token: state.cmd.operatorToken,
      body: { alertId: state.cmd.trackedAlertId, reason: 'Operator cancel via Web Client' },
    });
    showToast(t(state.lang, 'alertCancelledToast'), 'ok');
    loadRollCall(state.cmd.trackedAlertId);
  } catch (err) {
    errEl.textContent = err.message;
    errEl.hidden = false;
  }
}

async function sendAllClear() {
  const errEl = $('broadcast-error');
  errEl.hidden = true;
  const body = { sendNotice: true, simulation: $('bc-simulation').checked };
  if (state.cmd.trackedAlertId && state.cmd.trackedAlertStatus?.state === 'ACTIVE') {
    body.alertId = state.cmd.trackedAlertId;
  }
  const floorVal = $('bc-floor').value;
  if (floorVal) body.floor = Number(floorVal);
  const zoneVal = $('bc-zone').value;
  if (zoneVal) body.zone = zoneVal;

  try {
    const res = await apiJson('/api/all-clear', {
      method: 'POST',
      token: state.cmd.operatorToken,
      body,
    });
    showToast(t(state.lang, 'allClearSentToast'), 'ok');
    if (res.allClearAlertId) {
      rememberRecentAlert({ alertId: res.allClearAlertId, title: 'ALL-CLEAR', priority: 'INFO' });
      selectTrackedAlert(res.allClearAlertId);
    } else if (state.cmd.trackedAlertId) {
      loadRollCall(state.cmd.trackedAlertId);
    }
  } catch (err) {
    errEl.textContent = err.message;
    errEl.hidden = false;
  }
}

function rememberRecentAlert(item) {
  state.cmd.recentAlerts = [
    item,
    ...state.cmd.recentAlerts.filter((x) => x.alertId !== item.alertId),
  ].slice(0, 6);
  renderRecentAlertChips();
}

function renderRecentAlertChips() {
  const wrap = $('recent-alerts-chips');
  if (!wrap) return;
  if (state.cmd.recentAlerts.length === 0) {
    wrap.hidden = true;
    return;
  }
  wrap.hidden = false;
  wrap.innerHTML = state.cmd.recentAlerts
    .map(
      (a) =>
        `<button type="button" class="alert-chip${
          a.alertId === state.cmd.trackedAlertId ? ' is-active' : ''
        }" data-pick-alert="${escapeHtml(a.alertId)}">${escapeHtml(a.priority)}: ${escapeHtml(
          a.title.slice(0, 26)
        )}</button>`
    )
    .join('');
}

function selectTrackedAlert(alertId) {
  state.cmd.trackedAlertId = alertId;
  $('rollcall-alert-id').value = alertId;
  renderRecentAlertChips();
  loadRollCall(alertId);
  syncCommandPolling();
}

async function loadRollCall(alertId, { silent = false } = {}) {
  const id = String(alertId || '').trim();
  if (!id || !state.cmd.operatorToken) return;
  try {
    const st = await apiJson('/api/alert-status', {
      method: 'POST',
      token: state.cmd.operatorToken,
      body: { alertId: id },
    });
    state.cmd.trackedAlertId = id;
    state.cmd.trackedAlertStatus = st;
    renderRollCall();
  } catch (err) {
    if (!silent) showToast(err.message, 'error');
  }
}

function renderRollCall() {
  const body = $('rollcall-body');
  if (!body) return;
  const st = state.cmd.trackedAlertStatus;
  const isActive = st?.state === 'ACTIVE';

  const updBtn = $('btn-update-alert');
  const cancelBtn = $('btn-cancel-alert');
  if (updBtn) updBtn.hidden = !isActive;
  if (cancelBtn) cancelBtn.hidden = !isActive;

  if (!st) {
    body.innerHTML = `<p class="feed-empty">${escapeHtml(t(state.lang, 'rollCallEmpty'))}</p>`;
    return;
  }

  const pct = computeRollCallPercent(st);
  const unconfirmed = Array.isArray(st.unconfirmed) ? st.unconfirmed : [];
  const stateBadge =
    st.state === 'ACTIVE'
      ? 'badge-critical'
      : st.state === 'CANCELLED'
      ? 'badge-muted'
      : 'badge-ok';

  body.innerHTML = `
    <div class="rollcall-progress-head">
      <span class="rollcall-ratio tabular">${st.userAcked ?? 0} / ${st.targeted ?? 0} (${pct}%)</span>
      <span class="badge ${stateBadge}">${escapeHtml(st.state || '—')}</span>
    </div>
    <div class="progress-track" role="progressbar" aria-valuenow="${pct}" aria-valuemin="0" aria-valuemax="100">
      <div class="progress-fill" style="width:${pct}%"></div>
    </div>
    <div class="rc-metrics tabular">
      <div class="rc-metric">
        <span class="rc-metric-label">${escapeHtml(t(state.lang, 'rollCallTargeted'))}</span>
        <span class="rc-metric-val">${st.targeted ?? 0}</span>
      </div>
      <div class="rc-metric">
        <span class="rc-metric-label">${escapeHtml(t(state.lang, 'rollCallReceived'))}</span>
        <span class="rc-metric-val">${st.received ?? 0}</span>
      </div>
      <div class="rc-metric">
        <span class="rc-metric-label">${escapeHtml(t(state.lang, 'rollCallConfirmed'))}</span>
        <span class="rc-metric-val">${st.userAcked ?? 0}</span>
      </div>
      <div class="rc-metric">
        <span class="rc-metric-label">${escapeHtml(t(state.lang, 'rollCallFailed'))}</span>
        <span class="rc-metric-val">${st.failed ?? 0}</span>
      </div>
    </div>
    ${
      unconfirmed.length === 0
        ? `<p class="muted-note" style="color:var(--ok);font-weight:600">${escapeHtml(
            t(state.lang, 'rollCallAllConfirmed')
          )}</p>`
        : `
      <details class="unconfirmed-details" open>
        <summary>${escapeHtml(t(state.lang, 'rollCallUnconfirmedTitle', { count: unconfirmed.length }))}</summary>
        <div class="unconfirmed-list">
          ${unconfirmed
            .map(
              (u) => `
            <div class="unconfirmed-item">
              <div>
                <strong class="mono">${escapeHtml(u.deviceCode)}</strong>
                <div class="muted-label">${escapeHtml(
                  t(state.lang, 'floorN', { n: u.floorNumber })
                )} — ${escapeHtml(u.zoneLabel || u.zoneCode || '')}</div>
              </div>
              <span class="badge ${u.state === 'FAILED' ? 'badge-critical' : 'badge-warning'}">${escapeHtml(
                u.state
              )}</span>
            </div>`
            )
            .join('')}
        </div>
      </details>`
    }
  `;
}

function setEscalationContext(report) {
  state.cmd.pendingEscalationReportId = report.reportId || report.sosId;
  const banner = $('escalate-banner');
  if (banner) {
    banner.hidden = false;
    $('escalate-banner-text').textContent = `${report.reportType || 'SOS'} • ${
      report.affectedZone || report.zoneCode || ''
    } (${report.deviceCode || ''})`;
  }
}

function clearEscalationContext() {
  state.cmd.pendingEscalationReportId = null;
  const banner = $('escalate-banner');
  if (banner) banner.hidden = true;
}

// ---- Command: Field Reports ------------------------------------------------

async function loadCommandReports({ silent = false } = {}) {
  if (!state.cmd.operatorToken) return;
  const params = new URLSearchParams();
  if (state.cmd.reportsFilterType !== 'ALL') params.set('type', state.cmd.reportsFilterType);
  if (state.cmd.reportsFilterStatus !== 'ALL') params.set('status', state.cmd.reportsFilterStatus);

  try {
    const res = await apiJson(`/api/operator/reports?${params.toString()}`, {
      token: state.cmd.operatorToken,
    });
    state.cmd.reports = Array.isArray(res.reports) ? res.reports : [];
    renderCommandReports();
  } catch (err) {
    if (!silent) showToast(err.message, 'error');
  }
}

function renderCommandReports() {
  const list = $('cmd-reports-list');
  const openBadge = $('cmd-reports-open-badge');
  const reports = state.cmd.reports || [];
  const openCount = reports.filter((r) => String(r.status || 'OPEN').toUpperCase() === 'OPEN').length;
  if (openBadge) {
    openBadge.hidden = openCount === 0;
    openBadge.textContent = String(openCount);
  }
  if (!list) return;

  if (reports.length === 0) {
    list.innerHTML = `<p class="feed-empty">${escapeHtml(t(state.lang, 'reportsEmpty'))}</p>`;
    return;
  }

  list.innerHTML = reports
    .map((r) => {
      const id = r.reportId || r.sosId;
      const isSos = String(r.reportType || 'SOS').toUpperCase() !== 'FACILITY';
      const st = String(r.status || 'OPEN').toUpperCase();
      const stClass =
        st === 'RESOLVED'
          ? 'badge-ok'
          : st === 'ESCALATED'
          ? 'badge-critical'
          : st === 'IN_PROGRESS'
          ? 'badge-warning'
          : 'badge-info';
      const reporter = `${r.deviceCode || r.deviceId || '—'} (${r.zoneLabel || r.zoneCode || ''})`;
      const affected = `${r.affectedFloor ? t(state.lang, 'floorN', { n: r.affectedFloor }) + ' — ' : ''}${
        r.affectedZoneLabel || r.affectedZone || r.zoneCode || '—'
      }`;

      return `
        <article class="report-row" data-report-id="${escapeHtml(id)}">
          <div class="feed-row-head">
            <div class="feed-row-badges">
              <span class="badge ${isSos ? 'badge-critical' : 'badge-info'}">${isSos ? 'SOS' : escapeHtml(t(state.lang, 'filterFacility'))}</span>
              <span class="badge ${stClass}">${escapeHtml(formatReportStatus(state.lang, st))}</span>
              <span class="badge badge-muted">${escapeHtml(formatCategory(state.lang, r.category || r.kind))}</span>
            </div>
            <span class="muted-label tabular">${escapeHtml(formatTime(r.updatedAt || r.at, state.lang))}</span>
          </div>
          <div class="feed-row-meta">
            <span><strong>${escapeHtml(t(state.lang, 'reportReporter'))}:</strong> <span class="mono">${escapeHtml(reporter)}</span></span>
            <span><strong>${escapeHtml(t(state.lang, 'reportAffected'))}:</strong> ${escapeHtml(affected)}</span>
            ${r.affectedAsset ? `<span><strong>${escapeHtml(t(state.lang, 'reportAsset'))}:</strong> ${escapeHtml(r.affectedAsset)}</span>` : ''}
          </div>
          ${r.note ? `<p class="feed-row-body">${escapeHtml(r.note)}</p>` : ''}
          ${r.operatorNote ? `<div class="feed-row-opnote">${escapeHtml(r.operatorNote)}</div>` : ''}
          <div class="report-row-actions">
            <input class="input" type="text" data-op-note="${escapeHtml(id)}" placeholder="${escapeHtml(
              t(state.lang, 'reportOpNotePlaceholder')
            )}" value="${escapeHtml(r.operatorNote || '')}" />
            <button type="button" class="btn btn-quiet btn-xs" data-rep-status="ACKNOWLEDGED" data-rep-id="${escapeHtml(id)}">${escapeHtml(t(state.lang, 'btnMarkAck'))}</button>
            <button type="button" class="btn btn-quiet btn-xs" data-rep-status="IN_PROGRESS" data-rep-id="${escapeHtml(id)}">${escapeHtml(t(state.lang, 'btnMarkProgress'))}</button>
            <button type="button" class="btn btn-ok-outline btn-xs" data-rep-status="RESOLVED" data-rep-id="${escapeHtml(id)}">${escapeHtml(t(state.lang, 'btnMarkResolved'))}</button>
            <button type="button" class="btn btn-danger-outline btn-xs" data-rep-escalate="${escapeHtml(id)}">${escapeHtml(t(state.lang, 'btnEscalate'))}</button>
          </div>
        </article>`;
    })
    .join('');
}

async function updateReportStatus(reportId, status) {
  const noteInput = document.querySelector(`[data-op-note="${CSS.escape(reportId)}"]`);
  const operatorNote = noteInput ? noteInput.value.trim() : '';
  try {
    await apiJson('/api/operator/reports/status', {
      method: 'POST',
      token: state.cmd.operatorToken,
      body: { reportId, status, operatorNote: operatorNote || undefined },
    });
    showToast(t(state.lang, 'reportUpdatedToast'), 'ok');
    loadCommandReports({ silent: true });
  } catch (err) {
    showToast(err.message, 'error');
  }
}

function escalateReportToBroadcast(reportId) {
  const rep = state.cmd.reports.find((r) => (r.reportId || r.sosId) === reportId);
  if (!rep) return;
  const floor = rep.affectedFloor || rep.floorNumber || '';
  const zone = rep.affectedZone || rep.zoneCode || '';
  const isSos = String(rep.reportType || 'SOS').toUpperCase() !== 'FACILITY';

  $('bc-template').value = '';
  $('bc-priority').value = isSos ? 'CRITICAL' : 'WARNING';
  const cat = String(rep.category || rep.kind || '').toUpperCase();
  if ([...$('bc-category').options].some((o) => o.value === cat)) {
    $('bc-category').value = cat;
  }
  $('bc-floor').value = floor ? String(floor) : '';
  renderBroadcastZoneOptions();
  if (zone && [...$('bc-zone').options].some((o) => o.value === zone)) {
    $('bc-zone').value = zone;
  }
  const area = zone || (floor ? t(state.lang, 'floorN', { n: floor }) : t(state.lang, 'scopeWholeBuilding'));
  $('bc-title').value = t(state.lang, isSos ? 'escalateTitleSos' : 'escalateTitleFacility', {
    category: formatCategory(state.lang, cat),
    area,
  });
  $('bc-instruction').value = rep.note || t(state.lang, 'alertBodyPlaceholder');

  setEscalationContext(rep);
  setCommandSubtab('broadcast');
  showToast(t(state.lang, 'escalateReadyToast'), 'ok');
}

// ---- Admin SQLite Data & Rendering -----------------------------------------

function setAdminSubtab(tab) {
  state.cmd.adminTab = tab;
  for (const btn of document.querySelectorAll('#panel-admin [data-admintab]')) {
    btn.classList.toggle('is-active', btn.dataset.admintab === tab);
  }
  for (const pane of ['users', 'devices', 'grants', 'audit', 'offsite']) {
    const el = $(`admin-pane-${pane}`);
    if (el) el.hidden = pane !== tab;
  }
  if (tab === 'users') loadAdminUsers();
  if (tab === 'devices') loadAdminDevices();
  if (tab === 'grants') loadAdminGrants();
  if (tab === 'audit') loadAdminAudit();
  if (tab === 'offsite') loadAdminOffsite();
}

async function refreshAdminAll() {
  if (!state.cmd.adminToken) return;
  await Promise.all([
    loadAdminOverview(),
    loadAdminUsers(),
    loadAdminDevices(),
    loadAdminGrants(),
    state.cmd.adminTab === 'audit' ? loadAdminAudit() : Promise.resolve(),
    state.cmd.adminTab === 'offsite' ? loadAdminOffsite() : Promise.resolve(),
  ]);
}

async function loadAdminOverview() {
  if (!state.cmd.adminToken) return;
  try {
    state.cmd.adminOverview = await apiJson('/api/admin/overview', { token: state.cmd.adminToken });
    renderAdminKpis();
  } catch { /* ignore */ }
}

function renderAdminKpis() {
  const ov = state.cmd.adminOverview;
  if (!ov) return;
  $('kpi-users').textContent = String(ov.users ?? '—');
  $('kpi-devices').textContent = `${ov.devicesOnline ?? 0} / ${ov.devicesTotal ?? 0}`;
  $('kpi-grants').textContent = String(ov.grants ?? '—');
  $('kpi-alerts').textContent = String(ov.activeAlerts ?? 0);
}

async function loadAdminUsers() {
  if (!state.cmd.adminToken) return;
  try {
    const res = await apiJson('/api/admin/users', { token: state.cmd.adminToken });
    state.cmd.adminUsers = Array.isArray(res.users) ? res.users : [];
    renderAdminUsersTable();
  } catch (err) {
    showToast(err.message, 'error');
  }
}

async function loadAdminDevices() {
  if (!state.cmd.adminToken) return;
  const url = buildAdminDevicesQueryUrl({
    query: $('admin-dev-search')?.value || '',
    floor: $('admin-dev-floor')?.value || 'ALL',
    onlyEnabled: Boolean($('admin-dev-only-enabled')?.checked),
    limit: 200,
  });
  try {
    const res = await apiJson(url, { token: state.cmd.adminToken });
    state.cmd.adminDevices = Array.isArray(res.devices) ? res.devices : [];
    state.cmd.adminDevicesTotal = res.totalCount ?? state.cmd.adminDevices.length;
    renderAdminDevicesTable();
  } catch (err) {
    showToast(err.message, 'error');
  }
}

async function loadAdminGrants() {
  if (!state.cmd.adminToken) return;
  try {
    const res = await apiJson('/api/admin/grants', { token: state.cmd.adminToken });
    state.cmd.adminGrants = Array.isArray(res.grants) ? res.grants : [];
    renderAdminGrantsTable();
  } catch (err) {
    showToast(err.message, 'error');
  }
}

function currentAuditFilters() {
  return {
    limit: Number($('admin-audit-limit')?.value || 100),
    action: $('admin-audit-action')?.value || 'ALL',
    outcome: $('admin-audit-outcome')?.value || 'ALL',
    query: $('admin-audit-search')?.value || '',
    excludeDuplicates: Boolean($('admin-audit-exclude-dups')?.checked),
    preset: state.cmd.adminAuditPreset || 'all',
    customFrom: $('admin-audit-from')?.value || '',
    customTo: $('admin-audit-to')?.value || '',
    incidentType: $('admin-audit-incident-type')?.value || 'ALL',
    severity: $('admin-audit-severity')?.value || 'ALL',
    floorNumber: $('admin-audit-floor')?.value || 'ALL',
  };
}

function syncAuditPresetUi() {
  const preset = state.cmd.adminAuditPreset || 'all';
  for (const btn of document.querySelectorAll('#admin-audit-presets [data-audit-preset]')) {
    btn.classList.toggle('is-active', btn.dataset.auditPreset === preset);
  }
  const customRow = $('admin-audit-custom-dates');
  if (customRow) customRow.hidden = preset !== 'custom';
}

async function loadAdminAudit() {
  if (!state.cmd.adminToken) return;
  syncAuditPresetUi();
  const params = buildAuditQueryParams(currentAuditFilters());
  try {
    const res = await apiJson(`/api/admin/audit?${params.toString()}`, {
      token: state.cmd.adminToken,
    });
    state.cmd.adminAudit = Array.isArray(res.audit) ? res.audit : [];
    state.cmd.adminAuditTotal = Number.isFinite(Number(res.dbTotalCount))
      ? Number(res.dbTotalCount)
      : state.cmd.adminAudit.length;
    state.cmd.adminAuditSeverityCounts = computeAuditSeverityCounts(res);
    renderAdminAuditTable();
  } catch (err) {
    showToast(err.message, 'error');
  }
}

async function exportAdminAuditCsv() {
  if (!state.cmd.adminToken) return;
  const btn = $('btn-export-audit-csv');
  if (btn) btn.disabled = true;
  try {
    const params = buildAuditQueryParams({ ...currentAuditFilters(), forExport: true });
    const qs = params.toString();
    const res = await fetch(`/api/admin/audit/export.csv${qs ? `?${qs}` : ''}`, {
      method: 'GET',
      headers: {
        Authorization: `Bearer ${state.cmd.adminToken}`,
        Accept: 'text/csv, application/json',
      },
      cache: 'no-store',
    });
    if (!res.ok) {
      let msg = `HTTP ${res.status}`;
      try {
        const d = await res.json();
        msg = d?.error || d?.message || msg;
      } catch { /* ignore */ }
      throw new Error(msg);
    }
    const blob = new Blob([await res.blob()], { type: 'text/csv;charset=utf-8' });
    const cd = res.headers.get('content-disposition') || '';
    const match = /filename\*?=(?:UTF-8''|")?([^";\r\n]+)"?/i.exec(cd);
    let filename = match ? match[1].trim() : `aegis-audit-${new Date().toISOString().slice(0, 10)}.csv`;
    try { filename = decodeURIComponent(filename); } catch { /* keep raw */ }
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 5000);
    showToast(t(state.lang, 'auditExportCsvToast', { filename }), 'ok');
  } catch (err) {
    showToast(err.message, 'error');
  } finally {
    if (btn) btn.disabled = false;
  }
}

async function loadAdminOffsite() {
  if (!state.cmd.adminToken) return;
  try {
    const res = await apiJson('/api/admin/offsite/config', { token: state.cmd.adminToken });
    if (res.config) {
      state.cmd.offsiteConfig = res.config;
      populateOffsiteForm(res.config);
    }
    state.cmd.offsiteDispatches = Array.isArray(res.recentDispatches) ? res.recentDispatches : [];
    renderAdminOffsite();
  } catch (err) {
    showToast(err.message, 'error');
  }
}

function populateOffsiteForm(cfg) {
  if (!cfg || typeof cfg !== 'object') return;
  if ($('wc-offsite-enabled')) $('wc-offsite-enabled').checked = Boolean(cfg.enabled);
  if ($('wc-offsite-min-priority') && cfg.minPriority) $('wc-offsite-min-priority').value = cfg.minPriority;
  if ($('wc-offsite-wan-url')) $('wc-offsite-wan-url').value = cfg.wanPublicUrl || '';
  if ($('wc-offsite-inc-sos')) $('wc-offsite-inc-sos').checked = cfg.includeSos !== false;
  if ($('wc-offsite-inc-facility')) $('wc-offsite-inc-facility').checked = cfg.includeFacility !== false;
  if ($('wc-offsite-inc-clear')) $('wc-offsite-inc-clear').checked = cfg.includeCancelAndAllClear !== false;
  if ($('wc-offsite-allow-drill')) $('wc-offsite-allow-drill').checked = cfg.allowInDrill !== false;

  const relay = cfg.relay || {};
  if ($('wc-offsite-relay-enabled')) $('wc-offsite-relay-enabled').checked = Boolean(relay.enabled);
  if ($('wc-offsite-relay-url')) $('wc-offsite-relay-url').value = relay.baseUrl || 'https://ntfy.sh';
  if ($('wc-offsite-relay-topic')) $('wc-offsite-relay-topic').value = relay.topic || '';
  if ($('wc-offsite-relay-audience') && relay.audience) $('wc-offsite-relay-audience').value = relay.audience;

  const tg = cfg.telegram || {};
  if ($('wc-offsite-tg-enabled')) $('wc-offsite-tg-enabled').checked = Boolean(tg.enabled);
  if ($('wc-offsite-tg-token')) $('wc-offsite-tg-token').value = '';
  if ($('wc-offsite-tg-clear-token')) $('wc-offsite-tg-clear-token').checked = false;
  if ($('wc-offsite-tg-chats')) $('wc-offsite-tg-chats').value = Array.isArray(tg.chatIds) ? tg.chatIds.join(', ') : '';

  const smtp = cfg.smtp || {};
  if ($('wc-offsite-smtp-enabled')) $('wc-offsite-smtp-enabled').checked = Boolean(smtp.enabled);
  if ($('wc-offsite-smtp-host')) $('wc-offsite-smtp-host').value = smtp.host || '';
  if ($('wc-offsite-smtp-port')) $('wc-offsite-smtp-port').value = String(smtp.port || 587);
  if ($('wc-offsite-smtp-starttls')) $('wc-offsite-smtp-starttls').checked = smtp.startTls !== false;
  if ($('wc-offsite-smtp-user')) $('wc-offsite-smtp-user').value = smtp.username || '';
  if ($('wc-offsite-smtp-pass')) $('wc-offsite-smtp-pass').value = '';
  if ($('wc-offsite-smtp-clear-pass')) $('wc-offsite-smtp-clear-pass').checked = false;
  if ($('wc-offsite-smtp-from')) $('wc-offsite-smtp-from').value = smtp.from || '';
  if ($('wc-offsite-smtp-recipients')) {
    $('wc-offsite-smtp-recipients').value = Array.isArray(smtp.recipients) ? smtp.recipients.join(', ') : '';
  }

  const wh = cfg.webhook || {};
  if ($('wc-offsite-wh-enabled')) $('wc-offsite-wh-enabled').checked = Boolean(wh.enabled);
  if ($('wc-offsite-wh-url')) $('wc-offsite-wh-url').value = wh.url || '';
  if ($('wc-offsite-wh-secret')) $('wc-offsite-wh-secret').value = '';
  if ($('wc-offsite-wh-clear-secret')) $('wc-offsite-wh-clear-secret').checked = false;
}

function readOffsiteForm() {
  return {
    enabled: Boolean($('wc-offsite-enabled')?.checked),
    minPriority: $('wc-offsite-min-priority')?.value || 'INFO',
    wanPublicUrl: $('wc-offsite-wan-url')?.value || '',
    includeSos: Boolean($('wc-offsite-inc-sos')?.checked),
    includeFacility: Boolean($('wc-offsite-inc-facility')?.checked),
    includeCancelAndAllClear: Boolean($('wc-offsite-inc-clear')?.checked),
    allowInDrill: Boolean($('wc-offsite-allow-drill')?.checked),
    relay: {
      enabled: Boolean($('wc-offsite-relay-enabled')?.checked),
      baseUrl: $('wc-offsite-relay-url')?.value || '',
      topic: $('wc-offsite-relay-topic')?.value || '',
      audience: $('wc-offsite-relay-audience')?.value || 'ALL',
    },
    telegram: {
      enabled: Boolean($('wc-offsite-tg-enabled')?.checked),
      botToken: $('wc-offsite-tg-token')?.value || '',
      chatIds: $('wc-offsite-tg-chats')?.value || '',
    },
    smtp: {
      enabled: Boolean($('wc-offsite-smtp-enabled')?.checked),
      host: $('wc-offsite-smtp-host')?.value || '',
      port: $('wc-offsite-smtp-port')?.value || '587',
      startTls: Boolean($('wc-offsite-smtp-starttls')?.checked),
      username: $('wc-offsite-smtp-user')?.value || '',
      password: $('wc-offsite-smtp-pass')?.value || '',
      from: $('wc-offsite-smtp-from')?.value || '',
      recipients: $('wc-offsite-smtp-recipients')?.value || '',
    },
    webhook: {
      enabled: Boolean($('wc-offsite-wh-enabled')?.checked),
      url: $('wc-offsite-wh-url')?.value || '',
      secret: $('wc-offsite-wh-secret')?.value || '',
    },
    clearTelegramToken: Boolean($('wc-offsite-tg-clear-token')?.checked),
    clearSmtpPassword: Boolean($('wc-offsite-smtp-clear-pass')?.checked),
    clearWebhookSecret: Boolean($('wc-offsite-wh-clear-secret')?.checked),
  };
}

async function saveAdminOffsite({ rotateRelayKey = false } = {}) {
  if (!state.cmd.adminToken) return;
  const saveBtn = $('btn-offsite-save');
  const rotBtn = $('btn-offsite-rotate-key');
  if (saveBtn) saveBtn.disabled = true;
  if (rotBtn) rotBtn.disabled = true;
  try {
    const payload = buildOffsiteConfigPayload(readOffsiteForm(), { rotateRelayKey });
    const res = await apiJson('/api/admin/offsite/config', {
      method: 'POST',
      token: state.cmd.adminToken,
      body: payload,
    });
    if (res.config) {
      state.cmd.offsiteConfig = res.config;
      populateOffsiteForm(res.config);
    }
    renderAdminOffsite();
    showToast(t(state.lang, rotateRelayKey ? 'offsiteRotatedToast' : 'offsiteSavedToast'), 'ok');
  } catch (err) {
    showToast(err.message, 'error');
  } finally {
    if (saveBtn) saveBtn.disabled = false;
    if (rotBtn) rotBtn.disabled = false;
  }
}

async function testAdminOffsite() {
  if (!state.cmd.adminToken) return;
  const btn = $('btn-offsite-test');
  if (btn) btn.disabled = true;
  try {
    const channel = $('wc-offsite-test-channel')?.value || 'ALL';
    const res = await apiJson('/api/admin/offsite/test', {
      method: 'POST',
      token: state.cmd.adminToken,
      body: { channel },
    });
    state.cmd.offsiteTestResult = res;
    renderAdminOffsite();
    await loadAdminOffsite();
  } catch (err) {
    showToast(err.message, 'error');
  } finally {
    if (btn) btn.disabled = false;
  }
}

function renderAdminOffsite() {
  const cfg = state.cmd.offsiteConfig;
  const channels = [
    { key: 'offsiteBadgeRelay', on: Boolean(cfg?.relay?.enabled) },
    { key: 'offsiteBadgeTelegram', on: Boolean(cfg?.telegram?.enabled) },
    { key: 'offsiteBadgeSmtp', on: Boolean(cfg?.smtp?.enabled) },
    { key: 'offsiteBadgeWebhook', on: Boolean(cfg?.webhook?.enabled) },
  ];
  const activeCount = channels.filter((c) => c.on).length;
  const masterOn = Boolean(cfg?.enabled);

  const pill = $('wc-offsite-status-pill');
  if (pill) {
    pill.className = `badge ${masterOn ? 'badge-ok' : 'badge-muted'}`;
    pill.textContent = masterOn
      ? t(state.lang, 'offsiteStatusOn', { count: activeCount })
      : t(state.lang, 'offsiteStatusOff');
  }

  const badges = $('wc-offsite-channel-badges');
  if (badges) {
    badges.innerHTML = channels
      .map((c) => {
        const cls = masterOn && c.on ? 'badge-ok' : c.on ? 'badge-warning' : 'badge-muted';
        return `<span class="badge ${cls}">${escapeHtml(t(state.lang, c.key))}: ${escapeHtml(
          t(state.lang, c.on ? 'offsiteChannelOn' : 'offsiteChannelOff')
        )}</span>`;
      })
      .join('');
  }

  const relayKeyEl = $('wc-offsite-relay-key-status');
  if (relayKeyEl) {
    relayKeyEl.textContent = cfg?.relay?.keyConfigured
      ? t(state.lang, 'offsiteRelayKeySet', { preview: cfg.relay.keyPreview || '***' })
      : t(state.lang, 'offsiteRelayKeyUnset');
  }
  const tgSt = $('wc-offsite-tg-token-status');
  if (tgSt) {
    tgSt.textContent = cfg?.telegram?.botTokenConfigured
      ? t(state.lang, 'offsiteSecretSet', { preview: cfg.telegram.botTokenPreview ? ` (${cfg.telegram.botTokenPreview})` : '' })
      : t(state.lang, 'offsiteSecretUnset');
  }
  const smtpSt = $('wc-offsite-smtp-pass-status');
  if (smtpSt) {
    smtpSt.textContent = cfg?.smtp?.passwordConfigured
      ? t(state.lang, 'offsiteSecretSet', { preview: '' })
      : t(state.lang, 'offsiteSecretUnset');
  }
  const whSt = $('wc-offsite-wh-secret-status');
  if (whSt) {
    whSt.textContent = cfg?.webhook?.secretConfigured
      ? t(state.lang, 'offsiteSecretSet', { preview: '' })
      : t(state.lang, 'offsiteSecretUnset');
  }

  const testBox = $('wc-offsite-test-results');
  if (testBox) {
    const tr = state.cmd.offsiteTestResult;
    if (!tr) {
      testBox.hidden = true;
      testBox.innerHTML = '';
    } else {
      testBox.hidden = false;
      const overall = String(tr.overall || 'NO_CHANNELS').toUpperCase();
      const overallCls = overall === 'OK' ? 'badge-ok' : overall === 'PARTIAL' ? 'badge-warning' : overall === 'FAILED' ? 'badge-critical' : 'badge-muted';
      const rows = (Array.isArray(tr.results) ? tr.results : [])
        .map((r) => {
          const st = String(r.status || 'SKIPPED').toUpperCase();
          const stCls = st === 'OK' ? 'badge-ok' : st === 'FAILED' ? 'badge-critical' : 'badge-muted';
          const lat = Number.isFinite(Number(r.latencyMs)) ? `${r.latencyMs} ms` : '';
          return `
            <div class="offsite-test-row">
              <span class="badge ${stCls}">${escapeHtml(st)}</span>
              <strong>${escapeHtml(r.channel || '—')}</strong>
              ${lat ? `<span class="muted-label tabular">${escapeHtml(lat)}</span>` : ''}
              <span class="muted-label">${escapeHtml(r.detail || '')}</span>
            </div>`;
        })
        .join('');
      testBox.innerHTML = `
        <div class="offsite-test-head">
          <span class="badge ${overallCls}">${escapeHtml(t(state.lang, 'offsiteTestOverall', { overall }))}</span>
        </div>
        <div class="offsite-test-list">${rows}</div>
      `;
    }
  }

  const tbody = $('wc-offsite-dispatches-tbody');
  if (tbody) {
    const list = state.cmd.offsiteDispatches || [];
    if (list.length === 0) {
      tbody.innerHTML = `<tr><td colspan="6" class="muted-note">${escapeHtml(t(state.lang, 'offsiteRecentEmpty'))}</td></tr>`;
    } else {
      const lTime = escapeHtml(t(state.lang, 'colTime'));
      const lEvent = escapeHtml(t(state.lang, 'colEvent'));
      const lPrio = escapeHtml(t(state.lang, 'colPriority'));
      const lCh = escapeHtml(t(state.lang, 'colChannels'));
      const lOut = escapeHtml(t(state.lang, 'colOutcome'));
      const lLat = escapeHtml(t(state.lang, 'colLatency'));
      tbody.innerHTML = list
        .map((d) => {
          const out = String(d.outcome || '').toUpperCase();
          const outCls = out === 'OK' ? 'badge-ok' : out === 'PARTIAL' ? 'badge-warning' : out === 'FAILED' ? 'badge-critical' : 'badge-muted';
          const prio = String(d.priority || 'INFO').toUpperCase();
          const prioCls = `badge-${prio.toLowerCase()}`;
          const chObj = d.channels && typeof d.channels === 'object' ? d.channels : {};
          const chStr = Object.entries(chObj).map(([k, v]) => `${k}:${v}`).join(' · ') || '—';
          return `
            <tr>
              <td class="tabular" data-label="${lTime}">${escapeHtml(formatTime(d.occurredAt, state.lang))}</td>
              <td class="cell-wrap" data-label="${lEvent}">${escapeHtml([d.eventKind, d.category].filter(Boolean).join(' · ') || '—')}</td>
              <td data-label="${lPrio}"><span class="badge ${prioCls}">${escapeHtml(prio)}</span></td>
              <td class="mono cell-wrap" data-label="${lCh}">${escapeHtml(chStr)}</td>
              <td data-label="${lOut}"><span class="badge ${outCls}">${escapeHtml(out || '—')}</span></td>
              <td class="tabular" data-label="${lLat}">${Number.isFinite(Number(d.latencyMs)) ? `${d.latencyMs} ms` : '—'}</td>
            </tr>`;
        })
        .join('');
    }
  }
}

async function verifyAdminAudit() {
  if (!state.cmd.adminToken) return;
  const btn = $('btn-verify-audit');
  btn.disabled = true;
  try {
    const res = await apiJson('/api/admin/audit/verify', { token: state.cmd.adminToken });
    state.cmd.auditVerify = res;
    renderAuditVerifyBanner();
  } catch (err) {
    showToast(err.message, 'error');
  } finally {
    btn.disabled = false;
  }
}

function renderAuditVerifyBanner() {
  const banner = $('audit-verify-banner');
  if (!banner) return;
  const v = state.cmd.auditVerify;
  if (!v) {
    banner.hidden = true;
    return;
  }
  banner.hidden = false;
  banner.className = `notice-banner compact ${v.valid ? 'is-ok' : 'is-danger'}`;
  banner.textContent = v.valid
    ? t(state.lang, 'auditValidMsg', {
        chained: v.chainedRows ?? 0,
        total: v.totalRows ?? 0,
        head: String(v.headHash || '').slice(0, 12) || '—',
      })
    : t(state.lang, 'auditInvalidMsg', {
        seq: v.firstBrokenSeq ?? '?',
        reason: v.reason || 'hash mismatch',
      });
}

function renderAdminTables() {
  if (!state.cmd.adminToken) return;
  renderAdminKpis();
  renderAdminUsersTable();
  renderAdminDevicesTable();
  renderAdminGrantsTable();
  renderAdminAuditTable();
  renderAuditVerifyBanner();
  renderAdminOffsite();
}

function renderAdminUsersTable() {
  const tbody = $('admin-users-tbody');
  if (!tbody) return;
  const users = state.cmd.adminUsers || [];
  if (users.length === 0) {
    tbody.innerHTML = `<tr><td colspan="4" class="muted-note">${escapeHtml(t(state.lang, 'usersEmpty'))}</td></tr>`;
    return;
  }
  const lblUser = escapeHtml(t(state.lang, 'colUsername'));
  const lblRole = escapeHtml(t(state.lang, 'colRole'));
  const lblStatus = escapeHtml(t(state.lang, 'colStatus'));
  const lblActions = escapeHtml(t(state.lang, 'colActions'));
  tbody.innerHTML = users
    .map((u) => {
      const isSelf = u.username === state.cmd.username;
      return `
        <tr>
          <td class="cell-primary" data-label="${lblUser}"><strong class="mono">${escapeHtml(u.username)}</strong></td>
          <td data-label="${lblRole}"><span class="role-badge">${escapeHtml(formatRole(state.lang, u.role))}</span></td>
          <td data-label="${lblStatus}"><span class="badge ${u.enabled ? 'badge-ok' : 'badge-muted'}">${escapeHtml(
            t(state.lang, u.enabled ? 'stateEnabled' : 'stateDisabled')
          )}</span></td>
          <td class="cell-actions" data-label="${lblActions}">
            <div class="row-actions">
              <button type="button" class="btn btn-quiet btn-xs" data-user-role="${escapeHtml(u.username)}" data-cur-role="${escapeHtml(u.role)}"${isSelf ? ' disabled' : ''}>${escapeHtml(t(state.lang, 'btnChangeRole'))}</button>
              <button type="button" class="btn btn-quiet btn-xs" data-user-reset="${escapeHtml(u.username)}">${escapeHtml(t(state.lang, 'btnResetPassword'))}</button>
              <button type="button" class="btn ${u.enabled ? 'btn-danger-outline' : 'btn-ok-outline'} btn-xs" data-user-toggle="${escapeHtml(u.username)}" data-next-enabled="${String(!u.enabled)}"${isSelf && u.enabled ? ' disabled' : ''}>${escapeHtml(
                t(state.lang, u.enabled ? 'btnDisable' : 'btnEnable')
              )}</button>
            </div>
          </td>
        </tr>`;
    })
    .join('');
}

function renderAdminDevicesTable() {
  const tbody = $('admin-devices-tbody');
  const countEl = $('admin-dev-count');
  if (!tbody) return;
  const devs = state.cmd.adminDevices || [];
  if (countEl) {
    countEl.textContent = t(state.lang, 'deviceMatchCount', {
      shown: devs.length,
      total: state.cmd.adminDevicesTotal,
    });
  }
  if (devs.length === 0) {
    tbody.innerHTML = `<tr><td colspan="4" class="muted-note">${escapeHtml(t(state.lang, 'devicesEmpty'))}</td></tr>`;
    return;
  }
  const lblCode = escapeHtml(t(state.lang, 'colDeviceCode'));
  const lblLoc = escapeHtml(t(state.lang, 'colLocation'));
  const lblStatus = escapeHtml(t(state.lang, 'colStatus'));
  const lblActions = escapeHtml(t(state.lang, 'colActions'));
  tbody.innerHTML = devs
    .map(
      (d) => `
      <tr>
        <td class="cell-primary" data-label="${lblCode}">
          <span class="online-indicator">
            <span class="online-dot${d.online ? ' is-live' : ''}" title="${d.online ? 'Online' : 'Offline'}"></span>
            <strong class="mono">${escapeHtml(d.deviceCode)}</strong>
          </span>
        </td>
        <td class="cell-wrap" data-label="${lblLoc}">${escapeHtml(t(state.lang, 'floorN', { n: d.floorNumber }))} — ${escapeHtml(d.zoneLabel || d.zoneCode || '')}</td>
        <td data-label="${lblStatus}"><span class="badge ${d.enabled ? 'badge-ok' : 'badge-muted'}">${escapeHtml(
          t(state.lang, d.enabled ? 'stateEnabled' : 'stateDisabled')
        )}</span></td>
        <td class="cell-actions" data-label="${lblActions}">
          <div class="row-actions">
            <button type="button" class="btn btn-quiet btn-xs" data-dev-hwtest="${escapeHtml(d.deviceCode)}"${
              d.online ? '' : ` disabled title="${escapeHtml(t(state.lang, 'hwTestOfflineTooltip'))}"`
            }>${escapeHtml(t(state.lang, 'btnHwTest'))}</button>
            <button type="button" class="btn btn-quiet btn-xs" data-dev-qr="${escapeHtml(d.deviceCode)}">${escapeHtml(t(state.lang, 'btnDeviceQr'))}</button>
            <button type="button" class="btn btn-quiet btn-xs" data-dev-rotate="${escapeHtml(d.deviceCode)}">${escapeHtml(t(state.lang, 'btnRotateSecret'))}</button>
            <button type="button" class="btn ${d.enabled ? 'btn-danger-outline' : 'btn-ok-outline'} btn-xs" data-dev-toggle="${escapeHtml(d.deviceCode)}" data-next-enabled="${String(!d.enabled)}">${escapeHtml(
              t(state.lang, d.enabled ? 'btnDisable' : 'btnEnable')
            )}</button>
          </div>
        </td>
      </tr>`
    )
    .join('');
}

function renderAdminGrantsTable() {
  const tbody = $('admin-grants-tbody');
  if (!tbody) return;
  const grants = state.cmd.adminGrants || [];
  if (grants.length === 0) {
    tbody.innerHTML = `<tr><td colspan="4" class="muted-note">${escapeHtml(t(state.lang, 'grantsEmpty'))}</td></tr>`;
    return;
  }
  const lblUser = escapeHtml(t(state.lang, 'colUsername'));
  const lblRole = escapeHtml(t(state.lang, 'colRole'));
  const lblScope = escapeHtml(t(state.lang, 'colScope'));
  const lblActions = escapeHtml(t(state.lang, 'colActions'));
  tbody.innerHTML = grants
    .map(
      (g) => `
      <tr>
        <td class="cell-primary" data-label="${lblUser}"><strong class="mono">${escapeHtml(g.username)}</strong></td>
        <td data-label="${lblRole}"><span class="role-badge">${escapeHtml(formatRole(state.lang, g.role))}</span></td>
        <td data-label="${lblScope}">${escapeHtml(
          g.floorNumber ? t(state.lang, 'floorN', { n: g.floorNumber }) : t(state.lang, 'scopeWholeBuilding')
        )}</td>
        <td class="cell-actions" data-label="${lblActions}">
          <div class="row-actions">
            <button type="button" class="btn btn-danger-outline btn-xs" data-grant-revoke="${escapeHtml(g.grantId)}">${escapeHtml(t(state.lang, 'btnRevoke'))}</button>
          </div>
        </td>
      </tr>`
    )
    .join('');
}

function renderAdminAuditTable() {
  const tbody = $('admin-audit-tbody');
  if (!tbody) return;
  syncAuditPresetUi();

  const counts = state.cmd.adminAuditSeverityCounts || { CRITICAL: 0, EMERGENCY: 0, WARNING: 0, INFO: 0 };
  const activeSev = $('admin-audit-severity')?.value || 'ALL';
  for (const [sev, id] of [
    ['CRITICAL', 'wc-audit-cnt-critical'],
    ['EMERGENCY', 'wc-audit-cnt-emergency'],
    ['WARNING', 'wc-audit-cnt-warning'],
    ['INFO', 'wc-audit-cnt-info'],
  ]) {
    const el = $(id);
    if (el) el.textContent = String(counts[sev] ?? 0);
    const chip = document.querySelector(`#admin-audit-sev-chips [data-audit-sev-chip="${sev}"]`);
    if (chip) chip.classList.toggle('is-active', activeSev === sev);
  }

  const rows = state.cmd.adminAudit || [];
  const matchEl = $('admin-audit-match-count');
  if (matchEl) {
    const total = Math.max(rows.length, Number(state.cmd.adminAuditTotal || 0));
    matchEl.textContent = t(state.lang, 'auditMatchCount', { shown: rows.length, total });
  }

  if (rows.length === 0) {
    tbody.innerHTML = `<tr><td colspan="8" class="muted-note">${escapeHtml(t(state.lang, 'auditEmpty'))}</td></tr>`;
    return;
  }
  const lblTime = escapeHtml(t(state.lang, 'colTime'));
  const lblSev = escapeHtml(t(state.lang, 'colSeverity'));
  const lblInc = escapeHtml(t(state.lang, 'colIncidentType'));
  const lblActor = escapeHtml(t(state.lang, 'colActor'));
  const lblAction = escapeHtml(t(state.lang, 'colAction'));
  const lblScope = escapeHtml(t(state.lang, 'colScope'));
  const lblOutcome = escapeHtml(t(state.lang, 'colOutcome'));
  const lblDetail = escapeHtml(t(state.lang, 'colDetail'));

  tbody.innerHTML = rows
    .map((r) => {
      const sev = String(r.severity || 'INFO').toUpperCase();
      const sevClass =
        sev === 'CRITICAL'
          ? 'badge-critical'
          : sev === 'EMERGENCY'
          ? 'badge-emergency'
          : sev === 'WARNING'
          ? 'badge-warning'
          : 'badge-info';
      const out = String(r.outcome || '').toUpperCase();
      const outClass =
        out === 'OK' || out === 'SENT'
          ? 'badge-ok'
          : /PARTIAL|TIMEOUT|ARMED|SUSPECT|DUPLICATE/.test(out)
          ? 'badge-warning'
          : /FORBIDDEN|DENIED|FAILED|CONFLICT|ERROR|DISCONNECTED/.test(out)
          ? 'badge-critical'
          : 'badge-muted';
      return `
        <tr>
          <td class="tabular" data-label="${lblTime}">${escapeHtml(formatTime(r.occurredAt, state.lang))}</td>
          <td data-label="${lblSev}"><span class="badge ${sevClass}">${escapeHtml(sev)}</span></td>
          <td data-label="${lblInc}"><span class="badge badge-muted">${escapeHtml(formatIncidentType(state.lang, r.incidentType))}</span></td>
          <td class="mono" data-label="${lblActor}">${escapeHtml(r.actor)}</td>
          <td class="mono cell-wrap" data-label="${lblAction}">${escapeHtml(r.action)}</td>
          <td class="cell-wrap" data-label="${lblScope}">${escapeHtml(r.scope)}</td>
          <td data-label="${lblOutcome}"><span class="badge ${outClass}">${escapeHtml(r.outcome)}</span></td>
          <td class="cell-wrap muted-label" data-label="${lblDetail}">${escapeHtml(r.detail || '—')}</td>
        </tr>`;
    })
    .join('');
}

// ---- Admin Modals (Users, Devices, Grants, One-Time Secrets & Offline QR) --

function floorOptionsHtml(selected = 1) {
  const floors = state.topology.floors?.length
    ? state.topology.floors
    : Array.from({ length: 10 }, (_, i) => ({ floorNumber: i + 1 }));
  return floors
    .map(
      (f) =>
        `<option value="${f.floorNumber}"${Number(f.floorNumber) === Number(selected) ? ' selected' : ''}>${escapeHtml(
          t(state.lang, 'floorN', { n: f.floorNumber })
        )}</option>`
    )
    .join('');
}

function roleOptionsHtml(selected = 'SECURITY_OPERATOR') {
  return ['SECURITY_OPERATOR', 'FLOOR_MANAGER', 'EMPLOYEE', 'SYSTEM_ADMIN']
    .map(
      (r) =>
        `<option value="${r}"${r === selected ? ' selected' : ''}>${escapeHtml(formatRole(state.lang, r))}</option>`
    )
    .join('');
}

function openCreateUserModal() {
  openModal(
    t(state.lang, 'modalCreateUserTitle'),
    `
      <form id="modal-create-user-form" class="form-stack">
        <div class="field">
          <label for="cu-username">${escapeHtml(t(state.lang, 'usernameLabel'))}</label>
          <input id="cu-username" class="input mono" type="text" required spellcheck="false" placeholder="floor5_mgr" />
        </div>
        <div class="field">
          <label for="cu-role">${escapeHtml(t(state.lang, 'colRole'))}</label>
          <select id="cu-role" class="select">${roleOptionsHtml('SECURITY_OPERATOR')}</select>
        </div>
        <div class="field">
          <label for="cu-password">${escapeHtml(t(state.lang, 'customPasswordLabel'))}</label>
          <input id="cu-password" class="input mono" type="password" autocomplete="new-password" />
          <span class="field-hint">${escapeHtml(t(state.lang, 'customPasswordHint'))}</span>
        </div>
        <div id="cu-grant-group" class="form-stack">
          <label class="checkbox-row">
            <input id="cu-autogrant" type="checkbox" checked />
            <span>${escapeHtml(t(state.lang, 'autoGrantLabel'))}</span>
          </label>
          <div id="cu-floor-wrap" class="field" hidden>
            <label for="cu-floor">${escapeHtml(t(state.lang, 'autoGrantFloorLabel'))}</label>
            <select id="cu-floor" class="select">${floorOptionsHtml(1)}</select>
          </div>
        </div>
        <div id="cu-error" class="form-error" hidden></div>
        <div class="modal-actions">
          <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnCancel'))}</button>
          <button type="submit" class="btn btn-primary">${escapeHtml(t(state.lang, 'btnConfirmCreateUser'))}</button>
        </div>
      </form>
    `
  );

  const syncGrantUi = () => {
    const rules = evaluateRoleGrantRules($('cu-role').value);
    $('cu-grant-group').hidden = !rules.supportsAutoGrant;
    $('cu-floor-wrap').hidden = !(rules.requiresFloor && $('cu-autogrant').checked);
  };
  $('cu-role').addEventListener('change', syncGrantUi);
  $('cu-autogrant').addEventListener('change', syncGrantUi);
  syncGrantUi();

  $('modal-create-user-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('cu-error');
    errEl.hidden = true;
    try {
      const payload = buildAdminUserCreatePayload({
        username: $('cu-username').value,
        role: $('cu-role').value,
        password: $('cu-password').value,
        autoGrant: $('cu-autogrant').checked,
        floorNumber: $('cu-floor').value,
      });
      const res = await apiJson('/api/admin/users/create', {
        method: 'POST',
        token: state.cmd.adminToken,
        body: payload,
      });
      closeModal();
      refreshAdminAll();
      if (res.generated && res.oneTimePassword) {
        openOneTimePasswordModal(payload.username, res.oneTimePassword);
      } else {
        showToast(`${payload.username} — OK`, 'ok');
      }
    } catch (err) {
      errEl.textContent = err.message.startsWith('err') ? t(state.lang, err.message) : err.message;
      errEl.hidden = false;
    }
  });
}

function openChangeRoleModal(username, currentRole) {
  openModal(
    t(state.lang, 'modalChangeRoleTitle', { username }),
    `
      <form id="modal-role-form" class="form-stack">
        <div class="field">
          <label for="cr-role">${escapeHtml(t(state.lang, 'colRole'))}</label>
          <select id="cr-role" class="select">${roleOptionsHtml(currentRole)}</select>
        </div>
        <div id="cr-grant-group" class="form-stack">
          <label class="checkbox-row">
            <input id="cr-autogrant" type="checkbox" checked />
            <span>${escapeHtml(t(state.lang, 'autoGrantLabel'))}</span>
          </label>
          <div id="cr-floor-wrap" class="field" hidden>
            <label for="cr-floor">${escapeHtml(t(state.lang, 'autoGrantFloorLabel'))}</label>
            <select id="cr-floor" class="select">${floorOptionsHtml(1)}</select>
          </div>
        </div>
        <div id="cr-error" class="form-error" hidden></div>
        <div class="modal-actions">
          <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnCancel'))}</button>
          <button type="submit" class="btn btn-primary">${escapeHtml(t(state.lang, 'btnConfirmChangeRole'))}</button>
        </div>
      </form>
    `
  );

  const syncUi = () => {
    const rules = evaluateRoleGrantRules($('cr-role').value);
    $('cr-grant-group').hidden = !rules.supportsAutoGrant;
    $('cr-floor-wrap').hidden = !(rules.requiresFloor && $('cr-autogrant').checked);
  };
  $('cr-role').addEventListener('change', syncUi);
  $('cr-autogrant').addEventListener('change', syncUi);
  syncUi();

  $('modal-role-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('cr-error');
    errEl.hidden = true;
    try {
      const payload = buildAdminUserRolePayload({
        username,
        role: $('cr-role').value,
        autoGrant: $('cr-autogrant').checked,
        floorNumber: $('cr-floor').value,
      });
      await apiJson('/api/admin/users/role', {
        method: 'POST',
        token: state.cmd.adminToken,
        body: payload,
      });
      closeModal();
      refreshAdminAll();
      showToast(`${username} -> ${formatRole(state.lang, payload.role)}`, 'ok');
    } catch (err) {
      errEl.textContent = err.message.startsWith('err') ? t(state.lang, err.message) : err.message;
      errEl.hidden = false;
    }
  });
}

function openResetPasswordModal(username) {
  openModal(
    t(state.lang, 'modalResetPasswordTitle', { username }),
    `
      <form id="modal-reset-pw-form" class="form-stack">
        <div class="field">
          <label for="rp-password">${escapeHtml(t(state.lang, 'customPasswordLabel'))}</label>
          <input id="rp-password" class="input mono" type="password" autocomplete="new-password" />
          <span class="field-hint">${escapeHtml(t(state.lang, 'customPasswordHint'))}</span>
        </div>
        <div id="rp-error" class="form-error" hidden></div>
        <div class="modal-actions">
          <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnCancel'))}</button>
          <button type="submit" class="btn btn-primary">${escapeHtml(t(state.lang, 'btnConfirmResetPassword'))}</button>
        </div>
      </form>
    `
  );

  $('modal-reset-pw-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('rp-error');
    errEl.hidden = true;
    try {
      const payload = buildAdminUserResetPayload({ username, password: $('rp-password').value });
      const res = await apiJson('/api/admin/users/reset-password', {
        method: 'POST',
        token: state.cmd.adminToken,
        body: payload,
      });
      closeModal();
      if (res.generated && res.oneTimePassword) {
        openOneTimePasswordModal(username, res.oneTimePassword);
      } else {
        showToast(`${username} — OK`, 'ok');
      }
    } catch (err) {
      errEl.textContent = err.message.startsWith('err') ? t(state.lang, err.message) : err.message;
      errEl.hidden = false;
    }
  });
}

function openOneTimePasswordModal(username, oneTimePassword) {
  openModal(
    t(state.lang, 'oneTimeSecretTitle'),
    `
      <div class="notice-banner compact">
        <span>${escapeHtml(t(state.lang, 'oneTimeSecretWarning'))}</span>
      </div>
      <div class="field">
        <label>${escapeHtml(t(state.lang, 'colUsername'))}</label>
        <div class="secret-box"><code>${escapeHtml(username)}</code></div>
      </div>
      <div class="field">
        <label>${escapeHtml(t(state.lang, 'oneTimePasswordLabel'))}</label>
        <div class="secret-box">
          <code>${escapeHtml(oneTimePassword)}</code>
          <button type="button" class="btn btn-quiet btn-xs" id="btn-copy-otp">${escapeHtml(t(state.lang, 'btnCopy'))}</button>
        </div>
      </div>
      <div class="modal-actions">
        <button type="button" class="btn btn-primary" data-close-modal>${escapeHtml(t(state.lang, 'btnClose'))}</button>
      </div>
    `
  );
  $('btn-copy-otp')?.addEventListener('click', (e) => copyText(oneTimePassword, e.currentTarget));
}

function openEnrollDeviceModal() {
  openModal(
    t(state.lang, 'modalEnrollDeviceTitle'),
    `
      <form id="modal-enroll-form" class="form-stack">
        <div class="field-row">
          <div class="field">
            <label for="ed-floor">${escapeHtml(t(state.lang, 'floorLabel'))}</label>
            <select id="ed-floor" class="select">${floorOptionsHtml(1)}</select>
          </div>
          <div class="field">
            <label for="ed-zone">${escapeHtml(t(state.lang, 'roomLabel'))}</label>
            <select id="ed-zone" class="select"></select>
          </div>
        </div>
        <div class="field">
          <label for="ed-code">${escapeHtml(t(state.lang, 'deviceCodeLabel'))}</label>
          <input id="ed-code" class="input mono" type="text" required spellcheck="false" placeholder="DEV-A-F01-A-99" />
        </div>
        <div class="field">
          <label for="ed-secret">${escapeHtml(t(state.lang, 'customSecretLabel'))}</label>
          <input id="ed-secret" class="input mono" type="password" autocomplete="new-password" />
          <span class="field-hint">${escapeHtml(t(state.lang, 'customSecretHint'))}</span>
        </div>
        <div id="ed-error" class="form-error" hidden></div>
        <div class="modal-actions">
          <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnCancel'))}</button>
          <button type="submit" class="btn btn-primary">${escapeHtml(t(state.lang, 'btnConfirmEnrollDevice'))}</button>
        </div>
      </form>
    `
  );

  const syncZones = () => {
    const flr = Number($('ed-floor').value || 1);
    const list = (state.topology.zones || []).filter((z) => Number(z.floorNumber) === flr);
    const sel = $('ed-zone');
    if (list.length > 0) {
      sel.innerHTML = list
        .map((z) => `<option value="${escapeHtml(z.zoneCode)}">${escapeHtml(z.zoneCode)} — ${escapeHtml(z.label || '')}</option>`)
        .join('');
    } else {
      const pad = String(flr).padStart(2, '0');
      sel.innerHTML = ['A', 'B', 'C', 'D']
        .map((l) => `<option value="F${pad}-${l}">F${pad}-${l}</option>`)
        .join('');
    }
  };
  $('ed-floor').addEventListener('change', syncZones);
  syncZones();

  $('modal-enroll-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('ed-error');
    errEl.hidden = true;
    try {
      const customSecret = $('ed-secret').value.trim();
      const payload = buildAdminDeviceEnrollPayload({
        deviceCode: $('ed-code').value,
        floorNumber: $('ed-floor').value,
        zoneCode: $('ed-zone').value,
        secret: customSecret,
      });
      const res = await apiJson('/api/admin/devices/enroll', {
        method: 'POST',
        token: state.cmd.adminToken,
        body: payload,
      });
      closeModal();
      refreshAdminAll();
      const secretToShare = res.oneTimeSecret || customSecret;
      openDeviceMagicQrModal(payload.deviceCode, secretToShare, Boolean(res.oneTimeSecret));
    } catch (err) {
      errEl.textContent = err.message.startsWith('err') ? t(state.lang, err.message) : err.message;
      errEl.hidden = false;
    }
  });
}

function openRotateSecretModal(deviceCode) {
  openModal(
    t(state.lang, 'modalRotateSecretTitle', { deviceCode }),
    `
      <div class="notice-banner compact">
        <span>${escapeHtml(t(state.lang, 'rotateSecretWarning'))}</span>
      </div>
      <form id="modal-rotate-form" class="form-stack">
        <div class="field">
          <label for="rs-secret">${escapeHtml(t(state.lang, 'customSecretLabel'))}</label>
          <input id="rs-secret" class="input mono" type="password" autocomplete="new-password" />
          <span class="field-hint">${escapeHtml(t(state.lang, 'customSecretHint'))}</span>
        </div>
        <div id="rs-error" class="form-error" hidden></div>
        <div class="modal-actions">
          <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnCancel'))}</button>
          <button type="submit" class="btn btn-danger">${escapeHtml(t(state.lang, 'btnConfirmRotateSecret'))}</button>
        </div>
      </form>
    `
  );

  $('modal-rotate-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('rs-error');
    errEl.hidden = true;
    try {
      const customSecret = $('rs-secret').value.trim();
      const payload = buildAdminDeviceRotatePayload({ deviceCode, secret: customSecret });
      const res = await apiJson('/api/admin/devices/rotate-secret', {
        method: 'POST',
        token: state.cmd.adminToken,
        body: payload,
      });
      closeModal();
      refreshAdminAll();
      const secretToShare = res.oneTimeSecret || customSecret;
      openDeviceMagicQrModal(deviceCode, secretToShare, Boolean(res.oneTimeSecret));
    } catch (err) {
      errEl.textContent = err.message.startsWith('err') ? t(state.lang, err.message) : err.message;
      errEl.hidden = false;
    }
  });
}

async function openDeviceMagicQrModal(deviceCode, secret = '', isGenerated = false) {
  await loadHealth();
  const baseLan = selectPrimaryLanUrl(state.health, location.origin);
  const magicLink = buildMagicLink(baseLan, deviceCode, secret);
  const qrSvg = renderQrSvg(magicLink, { sizePx: 210, title: deviceCode });

  openModal(
    `${deviceCode} — QR`,
    `
      ${
        secret
          ? `<div class="notice-banner compact"><span>${escapeHtml(t(state.lang, 'oneTimeSecretWarning'))}</span></div>`
          : `<p class="section-note" style="margin:0">${escapeHtml(
              t(state.lang, 'deviceQrNoSecretHint', { deviceCode })
            )}</p>`
      }
      <div class="qr-frame">${qrSvg}</div>
      <p class="muted-note" style="text-align:center;margin:0">${escapeHtml(t(state.lang, 'qrScanHint'))}</p>
      ${
        secret
          ? `
        <div class="field">
          <label>${escapeHtml(t(state.lang, isGenerated ? 'oneTimeDeviceSecretLabel' : 'deviceSecretLabel'))}</label>
          <div class="secret-box">
            <code>${escapeHtml(secret)}</code>
            <button type="button" class="btn btn-quiet btn-xs" id="btn-copy-dev-secret">${escapeHtml(t(state.lang, 'btnCopy'))}</button>
          </div>
        </div>`
          : ''
      }
      <div class="field">
        <label>${escapeHtml(t(state.lang, 'magicLinkLabel'))}</label>
        <div class="secret-box">
          <code>${escapeHtml(magicLink)}</code>
          <button type="button" class="btn btn-quiet btn-xs" id="btn-copy-magic-link">${escapeHtml(t(state.lang, 'btnCopy'))}</button>
        </div>
      </div>
      <div class="modal-actions">
        ${
          !secret
            ? `<button type="button" class="btn btn-quiet" id="btn-qr-rotate-now">${escapeHtml(t(state.lang, 'btnRotateSecret'))}</button>`
            : ''
        }
        <button type="button" class="btn btn-primary" id="btn-open-magic-tab">${escapeHtml(t(state.lang, 'btnOpenMagicTab'))}</button>
        <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnClose'))}</button>
      </div>
    `
  );

  $('btn-copy-dev-secret')?.addEventListener('click', (e) => copyText(secret, e.currentTarget));
  $('btn-copy-magic-link')?.addEventListener('click', (e) => copyText(magicLink, e.currentTarget));
  $('btn-open-magic-tab')?.addEventListener('click', () => {
    window.open(buildMagicLink(location.origin, deviceCode, secret), '_blank');
  });
  $('btn-qr-rotate-now')?.addEventListener('click', () => openRotateSecretModal(deviceCode));
}

function openApproveGrantModal() {
  const eligible = (state.cmd.adminUsers || []).filter(
    (u) => u.role === 'SECURITY_OPERATOR' || u.role === 'FLOOR_MANAGER'
  );
  const userOpts = eligible
    .map(
      (u) =>
        `<option value="${escapeHtml(u.username)}" data-role="${escapeHtml(u.role)}">${escapeHtml(
          u.username
        )} (${escapeHtml(formatRole(state.lang, u.role))})</option>`
    )
    .join('');

  openModal(
    t(state.lang, 'modalApproveGrantTitle'),
    `
      <form id="modal-grant-form" class="form-stack">
        <div class="field">
          <label for="gr-user">${escapeHtml(t(state.lang, 'grantUserLabel'))}</label>
          <select id="gr-user" class="select">${userOpts}</select>
          <span id="gr-hint" class="field-hint"></span>
        </div>
        <div id="gr-floor-wrap" class="field" hidden>
          <label for="gr-floor">${escapeHtml(t(state.lang, 'autoGrantFloorLabel'))}</label>
          <select id="gr-floor" class="select">${floorOptionsHtml(1)}</select>
        </div>
        <div id="gr-error" class="form-error" hidden></div>
        <div class="modal-actions">
          <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnCancel'))}</button>
          <button type="submit" class="btn btn-primary"${eligible.length === 0 ? ' disabled' : ''}>${escapeHtml(t(state.lang, 'btnConfirmApproveGrant'))}</button>
        </div>
      </form>
    `
  );

  const syncGrantModal = () => {
    const sel = $('gr-user');
    const role = sel.selectedOptions[0]?.dataset.role || '';
    const isFloor = role === 'FLOOR_MANAGER';
    $('gr-floor-wrap').hidden = !isFloor;
    $('gr-hint').textContent = isFloor
      ? t(state.lang, 'grantScopeHintFloor')
      : t(state.lang, 'grantScopeHintSecops');
  };
  $('gr-user').addEventListener('change', syncGrantModal);
  syncGrantModal();

  $('modal-grant-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('gr-error');
    errEl.hidden = true;
    const sel = $('gr-user');
    const username = sel.value;
    const role = sel.selectedOptions[0]?.dataset.role || '';
    const body = { username };
    if (role === 'FLOOR_MANAGER') body.floorNumber = Number($('gr-floor').value);

    try {
      await apiJson('/api/admin/grants/approve', {
        method: 'POST',
        token: state.cmd.adminToken,
        body,
      });
      closeModal();
      refreshAdminAll();
      showToast(`${username} — OK`, 'ok');
    } catch (err) {
      errEl.textContent = err.message;
      errEl.hidden = false;
    }
  });
}

// ---- Phase 2 Admin Modals: Reset Database & Board Hardware Self-Test -------

function openDbResetModal() {
  if (!state.cmd.adminToken) return;
  openModal(
    t(state.lang, 'modalDbResetTitle'),
    `
      <div class="notice-banner is-danger compact">
        <span>${escapeHtml(t(state.lang, 'dbResetWarning'))}</span>
      </div>
      <form id="modal-db-reset-form" class="form-stack">
        <div class="radio-stack" role="radiogroup">
          <label class="radio-option">
            <input type="radio" name="dbr-mode" value="FACTORY" checked />
            <span class="radio-option-copy">
              <strong>${escapeHtml(t(state.lang, 'dbResetFactoryTitle'))}</strong>
              <span>${escapeHtml(t(state.lang, 'dbResetFactoryDesc'))}</span>
            </span>
          </label>
          <label class="radio-option">
            <input type="radio" name="dbr-mode" value="HISTORY_ONLY" />
            <span class="radio-option-copy">
              <strong>${escapeHtml(t(state.lang, 'dbResetHistoryTitle'))}</strong>
              <span>${escapeHtml(t(state.lang, 'dbResetHistoryDesc'))}</span>
            </span>
          </label>
        </div>

        <div class="field">
          <label for="dbr-confirm">${escapeHtml(t(state.lang, 'dbResetConfirmLabel'))}</label>
          <input id="dbr-confirm" class="input mono" type="text" autocomplete="off" spellcheck="false" placeholder="${escapeHtml(
            t(state.lang, 'dbResetConfirmPlaceholder')
          )}" />
        </div>

        <div id="dbr-error" class="form-error" hidden></div>

        <div class="modal-actions">
          <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnCancel'))}</button>
          <button id="btn-dbr-submit" type="submit" class="btn btn-danger" disabled>${escapeHtml(
            t(state.lang, 'btnConfirmDbReset')
          )}</button>
        </div>
      </form>
    `
  );

  const confirmInput = $('dbr-confirm');
  const submitBtn = $('btn-dbr-submit');
  confirmInput?.addEventListener('input', () => {
    submitBtn.disabled = confirmInput.value !== 'RESET';
  });

  $('modal-db-reset-form')?.addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('dbr-error');
    errEl.hidden = true;
    const checked = e.target.querySelector('input[name="dbr-mode"]:checked');
    const mode = checked ? checked.value : 'FACTORY';
    let payload;
    try {
      payload = buildAdminDbResetPayload({ mode, confirm: confirmInput.value });
    } catch (err) {
      errEl.textContent = err.message.startsWith('err') ? t(state.lang, err.message) : err.message;
      errEl.hidden = false;
      return;
    }

    submitBtn.disabled = true;
    submitBtn.textContent = t(state.lang, 'btnDbResetting');
    try {
      const res = await apiJson('/api/admin/db/reset', {
        method: 'POST',
        token: state.cmd.adminToken,
        body: payload,
      });
      closeModal();

      // Clear stale Broadcast Roll-Call, Escalation & Audit Verify state
      state.cmd.trackedAlertId = null;
      state.cmd.trackedAlertStatus = null;
      state.cmd.recentAlerts = [];
      state.cmd.auditVerify = null;
      const rcInput = $('rollcall-alert-id');
      if (rcInput) rcInput.value = '';
      clearEscalationContext();
      renderRecentAlertChips();
      renderRollCall();
      renderAuditVerifyBanner();
      syncCommandPolling();

      showToast(
        t(state.lang, 'dbResetSuccessToast', {
          mode: res.mode || payload.mode,
          users: res.usersCount ?? '—',
          devices: res.devicesCount ?? '—',
          head: String(res.auditHeadHash || '').slice(0, 12) || '—',
        }),
        'ok'
      );

      loadHealth();
      refreshAdminAll();
      loadCommandReports({ silent: true });
    } catch (err) {
      errEl.textContent = err.message;
      errEl.hidden = false;
      submitBtn.disabled = confirmInput.value !== 'RESET';
      submitBtn.textContent = t(state.lang, 'btnConfirmDbReset');
    }
  });
}

function hwComponentLabel(comp) {
  const k = `hwComp_${comp}`;
  const v = t(state.lang, k);
  return v === k ? comp : v;
}

function openDeviceHwTestModal(deviceCode) {
  if (!state.cmd.adminToken) return;
  const individualComponents = HW_TEST_COMPONENTS.filter((c) => c !== 'ALL');
  const compButtonsHtml = individualComponents
    .map(
      (comp) =>
        `<button type="button" class="btn btn-quiet hw-comp-btn" data-hw-comp="${escapeHtml(comp)}">${escapeHtml(
          hwComponentLabel(comp)
        )}</button>`
    )
    .join('');

  const runToken = openModal(
    t(state.lang, 'modalHwTestTitle', { deviceCode }),
    `
      <p class="section-note" style="margin:0">${escapeHtml(t(state.lang, 'hwTestSubtitle'))}</p>
      <button id="btn-hw-run-all" type="button" class="btn btn-primary btn-lg" data-hw-comp="ALL">${escapeHtml(
        t(state.lang, 'btnHwTestAll')
      )}</button>
      <div id="hw-comp-grid" class="hw-comp-grid">${compButtonsHtml}</div>
      <div id="hw-result-panel" class="hw-result-box">
        <p class="muted-note" style="margin:0">${escapeHtml(t(state.lang, 'hwTestEmptyHint'))}</p>
      </div>
      <div class="modal-actions">
        <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnClose'))}</button>
      </div>
    `,
    { wide: true }
  );

  let busy = false;
  const modalBody = $('modal-body');

  const setButtonsBusy = (isBusy, activeComp = null) => {
    busy = isBusy;
    if (!modalBody) return;
    for (const btn of modalBody.querySelectorAll('[data-hw-comp]')) {
      btn.disabled = isBusy;
      btn.classList.toggle('is-active', activeComp !== null && btn.dataset.hwComp === activeComp);
    }
  };

  const renderOutcome = (comp, outcome) => {
    const panel = $('hw-result-panel');
    if (!panel) return;
    const badgeClass =
      outcome.tone === 'ok'
        ? 'badge-ok'
        : outcome.tone === 'warn'
        ? 'badge-warning'
        : 'badge-critical';
    const badgeKey =
      outcome.badge === 'PASS'
        ? 'hwBadgePass'
        : outcome.badge === 'OFFLINE'
        ? 'hwBadgeOffline'
        : outcome.badge === 'TIMEOUT'
        ? 'hwBadgeTimeout'
        : 'hwBadgeFail';
    const durHtml =
      outcome.durationMs !== null
        ? `<span class="muted-label tabular">${escapeHtml(String(outcome.durationMs))} ms</span>`
        : '';

    const items = Array.isArray(outcome.details?.items) ? outcome.details.items : [];
    const checklistHtml =
      items.length > 0
        ? `
        <div>
          <p class="hw-section-label">${escapeHtml(t(state.lang, 'hwTestChecklistTitle'))}</p>
          <div class="hw-checklist">
            ${items
              .map(
                (it) => `
              <div class="hw-check-row">
                <span class="hw-check-left">
                  <span class="badge ${it.passed ? 'badge-ok' : 'badge-critical'}">${it.passed ? 'PASS' : 'FAIL'}</span>
                  <strong class="mono">${escapeHtml(it.component || '—')}</strong>
                </span>
                <span class="hw-check-summary">${escapeHtml(it.summary || '')}</span>
              </div>`
              )
              .join('')}
          </div>
        </div>`
        : '';

    const chips = extractHwTelemetryChips(outcome.details);
    const telemetryHtml =
      chips.length > 0
        ? `
        <div>
          <p class="hw-section-label">${escapeHtml(t(state.lang, 'hwTestTelemetryTitle'))}</p>
          <div class="hw-telemetry-grid tabular">
            ${chips
              .map(
                (c) => `
              <div class="hw-tel-chip">
                <span class="hw-tel-key">${escapeHtml(c.key)}</span>
                <span class="hw-tel-val">${escapeHtml(c.value)}</span>
              </div>`
              )
              .join('')}
          </div>
        </div>`
        : '';

    panel.innerHTML = `
      <div class="hw-result-head">
        <div class="feed-row-badges">
          <span class="badge ${badgeClass}">${escapeHtml(t(state.lang, badgeKey))}</span>
          <strong>${escapeHtml(hwComponentLabel(comp))}</strong>
        </div>
        ${durHtml}
      </div>
      <p class="feed-row-body">${escapeHtml(outcome.summary || '')}</p>
      ${checklistHtml}
      ${telemetryHtml}
    `;
  };

  modalBody?.addEventListener('click', async (e) => {
    const btn = e.target.closest('[data-hw-comp]');
    if (!btn || busy) return;
    const comp = btn.dataset.hwComp;
    let payload;
    try {
      payload = buildDeviceHwTestPayload({ deviceCode, component: comp });
    } catch (err) {
      renderOutcome(comp, classifyHwTestOutcome(err));
      return;
    }

    setButtonsBusy(true, comp);
    const panel = $('hw-result-panel');
    if (panel) {
      panel.innerHTML = `
        <div class="hw-loading">
          <span class="hw-spinner" aria-hidden="true"></span>
          <span>${escapeHtml(
            t(state.lang, 'hwTestRunning', {
              component: hwComponentLabel(comp),
              deviceCode,
            })
          )}</span>
        </div>`;
    }

    try {
      const res = await apiJson('/api/admin/devices/hw-test', {
        method: 'POST',
        token: state.cmd.adminToken,
        body: payload,
      });
      if (activeModalToken !== runToken) return;
      renderOutcome(comp, classifyHwTestOutcome(res));
      if (state.cmd.adminTab === 'audit') loadAdminAudit();
    } catch (err) {
      if (activeModalToken !== runToken) return;
      renderOutcome(comp, classifyHwTestOutcome(err));
    } finally {
      if (activeModalToken === runToken) setButtonsBusy(false, comp);
    }
  });
}

// ---- Header LAN QR Modal ---------------------------------------------------

async function openLanQrModal() {
  await loadHealth();
  const rawUrls = Array.isArray(state.health?.lanUrls) && state.health.lanUrls.length > 0
    ? state.health.lanUrls
    : [selectPrimaryLanUrl(state.health, location.origin)];
  const normalized = [...new Set(rawUrls.map((u) => normalizeClientBaseUrl(u)))];
  let selectedUrl = selectPrimaryLanUrl(state.health, location.origin);
  if (!normalized.includes(selectedUrl)) normalized.unshift(selectedUrl);

  const loopbackOnly = state.health && state.health.lanStatus === false;

  openModal(
    t(state.lang, 'lanQrTitle'),
    `
      <p class="section-note" style="margin:0">${escapeHtml(t(state.lang, 'lanQrSubtitle'))}</p>
      ${
        loopbackOnly
          ? `<div class="notice-banner compact"><span>${escapeHtml(t(state.lang, 'lanLoopbackWarning'))}</span></div>`
          : ''
      }
      <div id="lan-qr-frame" class="qr-frame">${renderQrSvg(selectedUrl, { sizePx: 210, title: 'AEGIS LAN' })}</div>
      ${
        normalized.length > 1
          ? `
        <div class="field">
          <label for="lan-url-select">${escapeHtml(t(state.lang, 'lanUrlSelectLabel'))}</label>
          <select id="lan-url-select" class="select mono">
            ${normalized
              .map(
                (u) =>
                  `<option value="${escapeHtml(u)}"${u === selectedUrl ? ' selected' : ''}>${escapeHtml(u)}</option>`
              )
              .join('')}
          </select>
        </div>`
          : ''
      }
      <div class="secret-box">
        <code id="lan-url-display">${escapeHtml(selectedUrl)}</code>
        <button type="button" class="btn btn-quiet btn-xs" id="btn-copy-lan-url">${escapeHtml(t(state.lang, 'btnCopy'))}</button>
      </div>
      <div class="modal-actions">
        <button type="button" class="btn btn-primary" id="btn-lan-new-tab">${escapeHtml(t(state.lang, 'btnNewTab'))}</button>
        <button type="button" class="btn btn-quiet" data-close-modal>${escapeHtml(t(state.lang, 'btnClose'))}</button>
      </div>
    `
  );

  $('lan-url-select')?.addEventListener('change', (e) => {
    selectedUrl = e.target.value;
    $('lan-qr-frame').innerHTML = renderQrSvg(selectedUrl, { sizePx: 210, title: 'AEGIS LAN' });
    $('lan-url-display').textContent = selectedUrl;
  });
  $('btn-copy-lan-url')?.addEventListener('click', (e) => copyText(selectedUrl, e.currentTarget));
  $('btn-lan-new-tab')?.addEventListener('click', () => window.open('/client', '_blank'));
}

// ---- Generic Modal Engine --------------------------------------------------

let activeModalToken = 0;

function openModal(title, htmlContent, { wide = false } = {}) {
  activeModalToken += 1;
  const dialog = $('modal-dialog');
  if (dialog) dialog.classList.toggle('is-wide', Boolean(wide));
  $('modal-title').textContent = title;
  $('modal-body').innerHTML = htmlContent;
  $('modal-backdrop').hidden = false;
  const firstInput = $('modal-body').querySelector('input, select, textarea, button');
  if (firstInput) firstInput.focus();
  return activeModalToken;
}

function closeModal() {
  activeModalToken += 1;
  const dialog = $('modal-dialog');
  if (dialog) dialog.classList.remove('is-wide');
  $('modal-backdrop').hidden = true;
  $('modal-body').innerHTML = '';
}

// ---- Event Wiring ----------------------------------------------------------

function wireEvents() {
  // Unlock Web Audio on first gesture
  const unlockOnce = () => audio.unlock();
  window.addEventListener('pointerdown', unlockOnce, { passive: true });
  window.addEventListener('keydown', unlockOnce, { passive: true });

  // Clean WS shutdown on tab close so 3D Twin sees OFFLINE instantly
  window.addEventListener('beforeunload', () => {
    if (state.device.ws && state.device.ws.readyState === WebSocket.OPEN) {
      state.device.manualDisconnect = true;
      try { state.device.ws.close(); } catch { /* ignore */ }
    }
  });

  // Escape closes modals
  window.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && !$('modal-backdrop').hidden) {
      closeModal();
    }
  });

  // Topbar controls
  $('mode-btn-device').addEventListener('click', () => setMode('device'));
  $('mode-btn-command').addEventListener('click', () => setMode('command'));
  $('btn-new-tab').addEventListener('click', () => window.open('/client', '_blank'));
  $('btn-lan-qr').addEventListener('click', () => openLanQrModal());
  $('btn-theme').addEventListener('click', () => {
    state.theme = state.theme === 'dark' ? 'light' : 'dark';
    safeLocalSet(THEME_KEY, state.theme);
    applyTheme();
  });
  $('btn-lang').addEventListener('click', () => {
    state.lang = state.lang === 'vi' ? 'en' : 'vi';
    safeLocalSet(LANG_KEY, state.lang);
    applyI18n();
  });

  // Background emergency strip
  $('btn-open-emergency').addEventListener('click', () => {
    state.device.minimizedOverlays.clear();
    setMode('device');
    renderEmergencyState();
  });

  // Modal backdrop & close buttons
  $('btn-modal-close').addEventListener('click', closeModal);
  $('modal-backdrop').addEventListener('click', (e) => {
    if (e.target === $('modal-backdrop') || e.target.closest('[data-close-modal]')) {
      closeModal();
    }
  });

  // Device login form & directory
  $('btn-dismiss-disconnect').addEventListener('click', () => {
    state.device.disconnectBanner = null;
    $('device-disconnect-banner').hidden = true;
  });
  $('btn-toggle-device-secret').addEventListener('click', () => {
    const inp = $('input-device-secret');
    inp.type = inp.type === 'password' ? 'text' : 'password';
  });
  $('dir-floor-select').addEventListener('change', (e) => {
    state.device.selectedDirFloor = Number(e.target.value);
    renderDirectoryRooms(state.device.selectedDirFloor);
  });
  $('dir-room-list').addEventListener('click', (e) => {
    const btn = e.target.closest('[data-suggest-code]');
    if (!btn) return;
    $('input-device-code').value = btn.dataset.suggestCode;
    renderDirectoryRooms(state.device.selectedDirFloor);
    $('input-device-secret').focus();
  });
  $('device-login-form').addEventListener('submit', (e) => {
    e.preventDefault();
    connectDevice($('input-device-code').value, $('input-device-secret').value);
  });

  // Device workstation controls
  $('btn-sound-toggle').addEventListener('click', () => {
    state.device.soundEnabled = !state.device.soundEnabled;
    if (!state.device.soundEnabled) audio.stopSiren();
    else if (selectBlockingEmergencyAlert(state.device.alerts, new Set())) audio.startSiren();
    renderDeviceWorkstation();
    renderEmergencyState();
  });
  $('btn-open-sos').addEventListener('click', openSosModal);
  $('btn-open-facility').addEventListener('click', openFacilityModal);
  $('btn-device-resync').addEventListener('click', () => {
    sendDeviceSync();
    loadDeviceReports();
    showToast(t(state.lang, 'btnResync'), 'ok');
  });
  $('btn-device-disconnect').addEventListener('click', disconnectDeviceManual);

  $('device-alerts-list').addEventListener('click', (e) => {
    const btn = e.target.closest('[data-ack-alert]');
    if (btn) confirmAlertUser(btn.dataset.ackAlert);
  });

  // Emergency Overlay actions
  $('btn-ov-confirm').addEventListener('click', (e) => {
    const id = e.currentTarget.dataset.alertId;
    if (id) confirmAlertUser(id);
  });
  $('btn-ov-sound').addEventListener('click', () => {
    state.device.soundEnabled = !state.device.soundEnabled;
    if (!state.device.soundEnabled) audio.stopSiren();
    else audio.startSiren();
    renderDeviceWorkstation();
    renderEmergencyState();
  });
  $('btn-ov-minimize').addEventListener('click', (e) => {
    const key = e.currentTarget.dataset.alertKey;
    if (key) state.device.minimizedOverlays.add(key);
    renderEmergencyState();
  });

  // Command & Admin login & shell
  $('btn-toggle-cmd-pass').addEventListener('click', () => {
    const inp = $('input-cmd-pass');
    inp.type = inp.type === 'password' ? 'text' : 'password';
  });
  $('cmd-login-form').addEventListener('submit', (e) => {
    e.preventDefault();
    loginCommand($('input-cmd-user').value.trim(), $('input-cmd-pass').value);
  });
  $('btn-cmd-logout').addEventListener('click', logoutCommand);

  for (const btn of document.querySelectorAll('#cmd-console-view [data-subtab]')) {
    btn.addEventListener('click', () => setCommandSubtab(btn.dataset.subtab));
  }

  // Broadcast controls
  $('bc-template').addEventListener('change', (e) => applySelectedTemplate(e.target.value));
  $('bc-floor').addEventListener('change', renderBroadcastZoneOptions);
  $('broadcast-form').addEventListener('submit', publishBroadcast);
  $('btn-update-alert').addEventListener('click', updateTrackedAlert);
  $('btn-cancel-alert').addEventListener('click', cancelTrackedAlert);
  $('btn-all-clear').addEventListener('click', sendAllClear);
  $('btn-clear-escalate').addEventListener('click', clearEscalationContext);
  $('btn-rollcall-load').addEventListener('click', () => {
    const id = $('rollcall-alert-id').value.trim();
    if (id) selectTrackedAlert(id);
  });
  $('btn-rollcall-refresh').addEventListener('click', () => {
    if (state.cmd.trackedAlertId) loadRollCall(state.cmd.trackedAlertId);
  });
  $('recent-alerts-chips').addEventListener('click', (e) => {
    const btn = e.target.closest('[data-pick-alert]');
    if (btn) selectTrackedAlert(btn.dataset.pickAlert);
  });

  // Field Reports controls
  for (const btn of document.querySelectorAll('[data-rep-type]')) {
    btn.addEventListener('click', () => {
      state.cmd.reportsFilterType = btn.dataset.repType;
      for (const b of document.querySelectorAll('[data-rep-type]')) {
        b.classList.toggle('is-active', b === btn);
      }
      loadCommandReports();
    });
  }
  $('rep-status-filter').addEventListener('change', (e) => {
    state.cmd.reportsFilterStatus = e.target.value;
    loadCommandReports();
  });
  $('btn-reports-refresh').addEventListener('click', () => loadCommandReports());
  $('cmd-reports-list').addEventListener('click', (e) => {
    const statusBtn = e.target.closest('[data-rep-status]');
    if (statusBtn) {
      updateReportStatus(statusBtn.dataset.repId, statusBtn.dataset.repStatus);
      return;
    }
    const escBtn = e.target.closest('[data-rep-escalate]');
    if (escBtn) {
      escalateReportToBroadcast(escBtn.dataset.repEscalate);
    }
  });

  // Admin sub-tabs & toolbars
  for (const btn of document.querySelectorAll('#panel-admin [data-admintab]')) {
    btn.addEventListener('click', () => setAdminSubtab(btn.dataset.admintab));
  }
  $('btn-admin-refresh').addEventListener('click', refreshAdminAll);
  $('btn-open-db-reset').addEventListener('click', openDbResetModal);
  $('btn-open-create-user').addEventListener('click', openCreateUserModal);
  $('btn-cmd-sysmode').addEventListener('click', toggleSystemMode);
  $('cmd-sensor-countdown-bar').addEventListener('click', async (e) => {
    const fireBtn = e.target.closest('[data-cd-fire]');
    if (fireBtn) {
      const reportId = fireBtn.dataset.cdFire;
      try {
        await apiJson('/api/sensor-countdown/fire', {
          method: 'POST',
          token: state.cmd.operatorToken,
          body: { reportId },
        });
        showToast(t(state.lang, 'sensorCdFiredToast'), 'ok');
        await loadSensorPolicyAndCountdowns({ silent: true });
      } catch (err) {
        showToast(err.message, 'error');
      }
      return;
    }
    const disBtn = e.target.closest('[data-cd-dismiss]');
    if (disBtn) {
      const reportId = disBtn.dataset.cdDismiss;
      try {
        await apiJson('/api/sensor-countdown/dismiss', {
          method: 'POST',
          token: state.cmd.operatorToken,
          body: { reportId },
        });
        showToast(t(state.lang, 'sensorCdDismissedToast'), 'ok');
        await loadSensorPolicyAndCountdowns({ silent: true });
      } catch (err) {
        showToast(err.message, 'error');
      }
    }
  });
  $('btn-open-enroll-device').addEventListener('click', openEnrollDeviceModal);
  $('btn-open-approve-grant').addEventListener('click', openApproveGrantModal);
  $('btn-verify-audit').addEventListener('click', verifyAdminAudit);

  $('admin-dev-search').addEventListener('input', () => {
    if (state.cmd.devSearchTimer) clearTimeout(state.cmd.devSearchTimer);
    state.cmd.devSearchTimer = setTimeout(loadAdminDevices, 250);
  });
  $('admin-dev-floor').addEventListener('change', loadAdminDevices);
  $('admin-dev-only-enabled').addEventListener('change', loadAdminDevices);
  $('admin-audit-search')?.addEventListener('input', () => {
    if (state.cmd.auditSearchTimer) clearTimeout(state.cmd.auditSearchTimer);
    state.cmd.auditSearchTimer = setTimeout(loadAdminAudit, 250);
  });
  $('admin-audit-presets')?.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-audit-preset]');
    if (!btn) return;
    state.cmd.adminAuditPreset = btn.dataset.auditPreset || 'all';
    syncAuditPresetUi();
    loadAdminAudit();
  });
  for (const id of ['admin-audit-from', 'admin-audit-to']) {
    $(id)?.addEventListener('change', () => {
      state.cmd.adminAuditPreset = 'custom';
      syncAuditPresetUi();
      loadAdminAudit();
    });
  }
  for (const id of [
    'admin-audit-incident-type',
    'admin-audit-severity',
    'admin-audit-floor',
    'admin-audit-action',
    'admin-audit-outcome',
    'admin-audit-limit',
    'admin-audit-exclude-dups',
  ]) {
    $(id)?.addEventListener('change', loadAdminAudit);
  }
  $('admin-audit-sev-chips')?.addEventListener('click', (e) => {
    const chip = e.target.closest('[data-audit-sev-chip]');
    if (!chip) return;
    const sev = chip.dataset.auditSevChip;
    const sel = $('admin-audit-severity');
    if (sel) sel.value = sel.value === sev ? 'ALL' : sev;
    loadAdminAudit();
  });
  $('btn-reset-audit-filters')?.addEventListener('click', () => {
    state.cmd.adminAuditPreset = 'all';
    if ($('admin-audit-search')) $('admin-audit-search').value = '';
    if ($('admin-audit-from')) $('admin-audit-from').value = '';
    if ($('admin-audit-to')) $('admin-audit-to').value = '';
    if ($('admin-audit-incident-type')) $('admin-audit-incident-type').value = 'ALL';
    if ($('admin-audit-severity')) $('admin-audit-severity').value = 'ALL';
    if ($('admin-audit-floor')) $('admin-audit-floor').value = 'ALL';
    if ($('admin-audit-action')) $('admin-audit-action').value = 'ALL';
    if ($('admin-audit-outcome')) $('admin-audit-outcome').value = 'ALL';
    if ($('admin-audit-limit')) $('admin-audit-limit').value = '100';
    if ($('admin-audit-exclude-dups')) $('admin-audit-exclude-dups').checked = false;
    syncAuditPresetUi();
    loadAdminAudit();
  });
  $('btn-export-audit-csv')?.addEventListener('click', exportAdminAuditCsv);

  // Admin Off-LAN Notifications controls
  $('btn-offsite-refresh')?.addEventListener('click', loadAdminOffsite);
  $('btn-offsite-save')?.addEventListener('click', () => saveAdminOffsite({ rotateRelayKey: false }));
  $('btn-offsite-rotate-key')?.addEventListener('click', () => saveAdminOffsite({ rotateRelayKey: true }));
  $('btn-offsite-test')?.addEventListener('click', testAdminOffsite);

  // Admin table row delegations
  $('admin-users-tbody').addEventListener('click', async (e) => {
    const roleBtn = e.target.closest('[data-user-role]');
    if (roleBtn) {
      openChangeRoleModal(roleBtn.dataset.userRole, roleBtn.dataset.curRole);
      return;
    }
    const resetBtn = e.target.closest('[data-user-reset]');
    if (resetBtn) {
      openResetPasswordModal(resetBtn.dataset.userReset);
      return;
    }
    const toggleBtn = e.target.closest('[data-user-toggle]');
    if (toggleBtn) {
      try {
        await apiJson('/api/admin/users/toggle', {
          method: 'POST',
          token: state.cmd.adminToken,
          body: {
            username: toggleBtn.dataset.userToggle,
            enabled: toggleBtn.dataset.nextEnabled === 'true',
          },
        });
        refreshAdminAll();
      } catch (err) {
        showToast(err.message, 'error');
      }
    }
  });

  $('admin-devices-tbody').addEventListener('click', async (e) => {
    const hwBtn = e.target.closest('[data-dev-hwtest]');
    if (hwBtn && !hwBtn.disabled) {
      openDeviceHwTestModal(hwBtn.dataset.devHwtest);
      return;
    }
    const qrBtn = e.target.closest('[data-dev-qr]');
    if (qrBtn) {
      openDeviceMagicQrModal(qrBtn.dataset.devQr);
      return;
    }
    const rotBtn = e.target.closest('[data-dev-rotate]');
    if (rotBtn) {
      openRotateSecretModal(rotBtn.dataset.devRotate);
      return;
    }
    const toggleBtn = e.target.closest('[data-dev-toggle]');
    if (toggleBtn) {
      try {
        await apiJson('/api/admin/devices/toggle', {
          method: 'POST',
          token: state.cmd.adminToken,
          body: {
            deviceCode: toggleBtn.dataset.devToggle,
            enabled: toggleBtn.dataset.nextEnabled === 'true',
          },
        });
        refreshAdminAll();
      } catch (err) {
        showToast(err.message, 'error');
      }
    }
  });

  $('admin-grants-tbody').addEventListener('click', async (e) => {
    const revBtn = e.target.closest('[data-grant-revoke]');
    if (!revBtn) return;
    try {
      await apiJson('/api/admin/grants/revoke', {
        method: 'POST',
        token: state.cmd.adminToken,
        body: { grantId: revBtn.dataset.grantRevoke },
      });
      refreshAdminAll();
    } catch (err) {
      showToast(err.message, 'error');
    }
  });
}

// ---- Boot Sequence ---------------------------------------------------------

async function boot() {
  applyI18n();
  wireEvents();

  // Check Magic Link fragment `#device=...&secret=...` BEFORE anything else,
  // and IMMEDIATELY wipe the fragment from URL & browser history!
  const magic = parseMagicFragment(location.hash);
  if (location.hash) {
    try {
      history.replaceState(null, '', buildRedactedUrl(location.href));
    } catch { /* ignore */ }
  }

  const savedTabDevCode = safeSessionGet(TAB_DEV_CODE_KEY);
  if (magic?.deviceCode) {
    setMode('device');
    $('input-device-code').value = magic.deviceCode;
  } else {
    setMode(state.mode);
    if (savedTabDevCode) $('input-device-code').value = savedTabDevCode;
  }

  await Promise.all([loadHealth(), loadTopology()]);

  if (magic?.deviceCode && magic?.secret) {
    const banner = $('magic-connecting-banner');
    if (banner) {
      banner.hidden = false;
      $('magic-connecting-text').textContent = t(state.lang, 'magicLinkConnecting', {
        device: magic.deviceCode,
      });
    }
    await connectDevice(magic.deviceCode, magic.secret);
  } else if (magic?.deviceCode) {
    $('input-device-secret').focus();
  }
}

boot();
