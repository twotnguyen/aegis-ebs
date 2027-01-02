// ---------------------------------------------------------------------------
// Aegis EBS — tabbed panels: Incident timeline/replay · Chaos control ·
// Reports (p50/p95/p99 + CSV/JSON export) · Delivery funnel per alert ·
// Operator bridge (REAL publish/cancel/fleet commands via HTTP bridge) ·
// Admin bridge (system overview, RBAC grants, append-only audit log).
// The 3D twin keeps rendering behind the panels; the "Twin" tab restores the
// classic HUD-only view. All DOM lives in index.html; this module wires it.
// ---------------------------------------------------------------------------

import { KIND_CATEGORY, summarizeEvent } from './events.js';
import { formatChaosCommandStatus } from './chaos.js';
import { downloadFile, exportMetricsCSV, exportMetricsJSON, sparklineSVG, toCSV } from './reports.js';
import { t, getLang, subscribe } from './i18n.js';
import {
  createAdminSessionClient,
  classifyBridgeError,
  buildAdminGrantPayload,
  shouldPollRollCall,
  classifyRollCallStatus,
  ROLLCALL_POLL_MS,
  isRollCallTerminalError,
  resetAdminStateForAccountChange,
  zoneLabelFor,
  parseZoneCode,
  pickTemplateTexts,
  buildSosEscalation,
  formatRoomColumn,
  createOperatorSessionClient,
  extractHealthBadges,
  formatAuditChainStatus,
  buildAdminDevicesUrl,
  formatAdminDevicesSummary,
  fetchPostIncidentReport,
  presentPostIncidentBlob,
  classifySosSource,
  resolveWebClientUrls,
  buildWebClientMagicLink,
  buildAdminCreateUserPayload,
  buildAdminUpdateRolePayload,
  buildAdminResetPasswordPayload,
  buildAdminEnrollDevicePayload,
  buildAdminRotateDeviceSecretPayload,
  buildAdminDbResetPayload,
  buildDeviceHwTestPayload,
  classifyHwTestOutcome,
  formatHwTelemetryChips,
  resolveSafeBridgeUrl,
  buildAuditQueryParams,
  computeAuditSeverityCounts,
  fetchAdminAuditCsv,
  buildOffsiteConfigPayload,
} from './logic.js';
import { renderQrSvg } from './qr.js';

const $ = (id) => document.getElementById(id);
const timeOf = (ts) => (ts ? new Date(ts).toLocaleTimeString('en-GB', { hour12: false }) : '–');
const pct = (x) => `${Math.round(x * 100)}%`;
const LIST_CAP = 200; // timeline rows rendered (store keeps up to 1000 events)

export function createPanels(deps) {
  const { store, chaos, funnel, history, replay, getState, buildingId } = deps;
  let feed = deps.feed ?? null; // main.js assigns it via setFeed() once the feed exists
  let activeTab = 'twin';
  let selectedAlertId = null;
  let lastRenderedSeq = 0;

  function setFeed(f) {
    feed = f;
    refreshIfActive('chaos');
  }

  /** Jump to the funnel view with one alert preselected (HUD alert click). */
  function selectAlert(alertId) {
    selectedAlertId = alertId;
    setTab('funnel');
  }

  // --- tabs -------------------------------------------------------------------

  const TABS = ['twin', 'incidents', 'chaos', 'reports', 'funnel', 'operator', 'admin'];

  function setTab(name) {
    if (!TABS.includes(name)) return;
    const prevTab = activeTab;
    if (prevTab === 'incidents' && name !== 'incidents' && replay.loaded) replay.stop();
    if (prevTab === 'operator' && name !== 'operator') stopRollCallPolling();
    activeTab = name;
    document.body.dataset.tab = name;
    for (const tabName of TABS) {
      const view = $(`view-${tabName}`);
      if (view) view.hidden = tabName !== name;
      const btn = document.querySelector(`#tabs .tab[data-tab="${tabName}"]`);
      if (btn) btn.classList.toggle('active', tabName === name);
    }
    $('panel-host').hidden = name === 'twin';
    $('hud-side').classList.toggle('dimmed', name !== 'twin');
    deps.onTabChange?.(name);
    refresh(name, { tabEnter: true });
  }

  function refresh(tab, opts = {}) {
    if (tab === 'incidents') renderIncidents();
    else if (tab === 'chaos') renderChaos();
    else if (tab === 'reports') renderReports();
    else if (tab === 'funnel') renderFunnel();
    else if (tab === 'operator') {
      if (!opts.fromFeed) renderOperator(opts);
      if (opts.tabEnter) {
        syncRollCallPolling();
        if (shouldPollRollCall({
          activeTab,
          alertId: opState.rcAlertId,
          alertState: opState.rcAlertState,
          isAllClear: opState.rcIsAllClear,
        })) {
          opPollRollCallTick();
        }
      }
    } else if (tab === 'admin') {
      // V-P1-7: NEVER reload admin HTTP endpoints or churn dropdown DOM on WS delta ticks.
      // Only load when opening the Admin tab, clicking Refresh, or after mutations.
      if (opts.fromFeed) return;
      renderAdmin();
      if (opts.tabEnter) {
        opLoadTemplates();
        if (!adminState.busy && adminClient.hasToken()) adminLoadAll();
      }
    }
  }
  const refreshIfActive = (tab, opts = {}) => {
    if (activeTab === tab) refresh(tab, opts);
  };

  document.querySelectorAll('#tabs .tab').forEach((btn) => {
    btn.addEventListener('click', () => setTab(btn.dataset.tab));
  });
  window.addEventListener('keydown', (ev) => {
    if (document.body?.dataset?.wallboard === 'true') return;
    if (hasOpenModal()) return;
    const tag = document.activeElement?.tagName;
    if (tag === 'INPUT' || tag === 'SELECT' || tag === 'TEXTAREA') return;
    const i = Number(ev.key);
    if (i >= 1 && i <= TABS.length) setTab(TABS[i - 1]);
  });

  // --- modal manager, clipboard helper & Web Client LAN QR --------------------

  const ALL_MODAL_IDS = [
    'webclient-qr-modal',
    'admin-user-create-modal',
    'admin-user-role-modal',
    'admin-user-reset-modal',
    'admin-grant-modal',
    'admin-device-enroll-modal',
    'admin-device-rotate-modal',
    'admin-secret-modal',
    'admin-db-reset-modal',
    'admin-hw-test-modal',
  ];

  let wcQrState = { urls: [], selected: '' };
  let secretModalState = { kind: '', target: '', secret: '', generated: false, urls: [], selectedUrl: '' };
  let hwTestState = { deviceCode: '', busy: false, lastComponent: '', lastOutcome: null, gen: 0 };

  function hasOpenModal() {
    return ALL_MODAL_IDS.some((id) => {
      const el = $(id);
      return Boolean(el && !el.hidden);
    });
  }

  function wipeSecretModal() {
    secretModalState = { kind: '', target: '', secret: '', generated: false, urls: [], selectedUrl: '' };
    const valEl = $('admin-secret-value');
    if (valEl) valEl.textContent = '';
    const linkEl = $('admin-secret-magic-link');
    if (linkEl) linkEl.textContent = '';
    const svgEl = $('admin-secret-qr-svg');
    if (svgEl) svgEl.replaceChildren();
    const qrSec = $('admin-secret-qr-section');
    if (qrSec) qrSec.hidden = true;
    const legacyBox = $('admin-enroll-secret');
    if (legacyBox) {
      legacyBox.textContent = '';
      legacyBox.hidden = true;
    }
  }

  function closeModal(id) {
    const el = $(id);
    if (!el) return;
    el.hidden = true;
    if (id === 'admin-secret-modal') wipeSecretModal();
  }

  function closeAllModals() {
    for (const id of ALL_MODAL_IDS) closeModal(id);
  }

  function openModal(id) {
    closeAllModals();
    const el = $(id);
    if (!el) return;
    el.hidden = false;
    const focusTarget = el.querySelector('input:not([type="hidden"]):not([disabled]), select:not([disabled]), button:not(.aegis-modal-close)');
    focusTarget?.focus?.();
  }

  for (const id of ALL_MODAL_IDS) {
    const modal = $(id);
    if (!modal) continue;
    modal.addEventListener('click', (ev) => {
      if (ev.target === modal || ev.target.closest?.('[data-modal-close]')) {
        closeModal(id);
      }
    });
  }

  async function copyToClipboard(text, btn, restoreKey) {
    if (!text) return false;
    let ok = false;
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(text);
        ok = true;
      }
    } catch { /* fallback below for plain HTTP LAN */ }
    if (!ok && typeof document !== 'undefined') {
      try {
        const ta = document.createElement('textarea');
        ta.value = text;
        ta.setAttribute('readonly', '');
        ta.style.position = 'fixed';
        ta.style.left = '-9999px';
        document.body.append(ta);
        ta.select();
        ok = document.execCommand('copy');
        ta.remove();
      } catch { ok = false; }
    }
    if (ok && btn) {
      btn.textContent = t('webclient.copied');
      btn.classList.add('btn-copied');
      clearTimeout(btn._copyTimer);
      btn._copyTimer = setTimeout(() => {
        btn.textContent = t(restoreKey);
        btn.classList.remove('btn-copied');
      }, 1800);
    }
    return ok;
  }

  function renderWebClientQrModal() {
    const modal = $('webclient-qr-modal');
    if (!modal || modal.hidden) return;
    const resolved = resolveWebClientUrls(opState.health, {
      bridgeBase: BRIDGE_BASE,
      locationHostname: globalThis.location?.hostname ?? '',
    });
    wcQrState.urls = resolved.urls;
    if (!wcQrState.selected || !resolved.urls.includes(wcQrState.selected)) {
      wcQrState.selected = resolved.primary;
    }
    const pickerWrap = $('wc-qr-url-picker-wrap');
    const selectEl = $('wc-qr-url-select');
    if (pickerWrap && selectEl) {
      pickerWrap.hidden = resolved.urls.length <= 1;
      selectEl.replaceChildren(
        ...resolved.urls.map((u) => {
          const opt = document.createElement('option');
          opt.value = u;
          opt.textContent = u;
          opt.selected = u === wcQrState.selected;
          return opt;
        }),
      );
    }
    const urlTextEl = $('wc-qr-url-text');
    if (urlTextEl) urlTextEl.textContent = wcQrState.selected;
    const svgBox = $('wc-qr-svg');
    if (svgBox && wcQrState.selected) {
      try {
        svgBox.innerHTML = renderQrSvg(wcQrState.selected, { label: t('webclient.modalTitle') });
      } catch {
        svgBox.textContent = wcQrState.selected;
      }
    }
  }

  function openWebClientQr() {
    if (document.body?.dataset?.wallboard === 'true') return;
    openModal('webclient-qr-modal');
    renderWebClientQrModal();
    refreshHealth().then(() => {
      if (!$('webclient-qr-modal')?.hidden) renderWebClientQrModal();
    });
  }

  $('wc-qr-url-select')?.addEventListener('change', (ev) => {
    wcQrState.selected = ev.target.value;
    renderWebClientQrModal();
  });
  $('wc-qr-open-tab')?.addEventListener('click', () => {
    if (wcQrState.selected) window.open(wcQrState.selected, '_blank', 'noopener,noreferrer');
  });
  $('wc-qr-copy')?.addEventListener('click', () => {
    copyToClipboard(wcQrState.selected, $('wc-qr-copy'), 'webclient.copyLink');
  });

  // --- incident timeline + replay ----------------------------------------------

  function ensureLoaded() {
    if (!replay.loaded && store.size > 0 && getState()) replay.load(store.all, getState());
    return replay.loaded;
  }
  function seekToSeq(seq) {
    if (!ensureLoaded()) return;
    const i = replay.events.findIndex((e) => e.seq === seq);
    if (i >= 0) replay.seek(i);
  }

  function renderIncidents() {
    $('ev-count').textContent = String(store.size);
    $('ev-source').textContent = t(feed.mode === 'live' ? 'feed.live' : 'feed.mock');
    const list = $('ev-list');
    const events = store.all;
    const shown = events.slice(-LIST_CAP);
    list.replaceChildren(
      ...shown.map((e) => {
        const li = document.createElement('li');
        li.className = `ev ev-${KIND_CATEGORY[e.eventKind] ?? 'device'}`;
        li.dataset.seq = String(e.seq);
        const t = document.createElement('span');
        t.className = 'ev-time';
        t.textContent = timeOf(e.ts);
        const kind = document.createElement('span');
        kind.className = 'ev-kind';
        kind.textContent = e.eventKind;
        const inc = document.createElement('span');
        inc.className = 'ev-inc';
        inc.textContent = e.incidentId;
        const sum = document.createElement('span');
        sum.className = 'ev-sum';
        sum.textContent = summarizeEvent(e);
        li.append(t, kind, inc, sum);
        li.addEventListener('click', () => seekToSeq(e.seq));
        return li;
      }),
    );
    if (!shown.length) {
      const li = document.createElement('li');
      li.className = 'ev-empty';
      li.textContent = t('incidents.empty');
      list.replaceChildren(li);
    }
    $('ev-note').textContent =
      events.length > LIST_CAP
        ? t('incidents.showingLast', { count: LIST_CAP, total: events.length })
        : t('incidents.clickRow', { count: events.length });
    // follow the live tail unless the user is replaying/inspecting
    const lastSeq = events[events.length - 1]?.seq ?? 0;
    if (!replay.loaded && lastSeq !== lastRenderedSeq) list.scrollTop = list.scrollHeight;
    lastRenderedSeq = lastSeq;
    if (replay.loaded) markCurrentRow(replay.index >= 0 ? replay.events[replay.index] : null);
    syncCursor();
  }

  function markCurrentRow(event) {
    const list = $('ev-list');
    list.querySelector('.ev-current')?.classList.remove('ev-current');
    if (!event) return;
    const row = list.querySelector(`[data-seq="${event.seq}"]`);
    if (row) {
      row.classList.add('ev-current');
      if (replay.playing) {
        // scroll ONLY the event list — scrollIntoView would scroll the whole
        // panel host and push the replay controls out of view.
        const lr = list.getBoundingClientRect();
        const rr = row.getBoundingClientRect();
        if (rr.bottom > lr.bottom) list.scrollTop += rr.bottom - lr.bottom;
        else if (rr.top < lr.top) list.scrollTop -= lr.top - rr.top;
      }
    }
  }

  function syncCursor() {
    const total = replay.loaded ? replay.events.length : store.size;
    const index = replay.loaded ? replay.index : -1;
    $('rp-pos').textContent = `${Math.max(0, index + 1)} / ${total}`;
    const scrub = $('rp-scrub');
    scrub.max = String(Math.max(0, total - 1));
    scrub.value = String(Math.max(0, index));
    $('rp-play').textContent = replay.playing ? '⏸' : '▶';
    $('rp-speed').value = String(replay.speed);
  }

  function updateCursor({ index, total, event, playing }) {
    $('rp-pos').textContent = `${Math.max(0, index + 1)} / ${total}`;
    const scrub = $('rp-scrub');
    scrub.max = String(Math.max(0, total - 1));
    scrub.value = String(Math.max(0, index));
    $('rp-play').textContent = playing ? '⏸' : '▶';
    const detail = $('rp-detail');
    if (!event) {
      detail.replaceChildren(Object.assign(document.createElement('span'), {
        className: 'hint',
        textContent: t(replay.loaded ? 'replay.atStart' : 'incidents.replayHint'),
      }));
    } else {
      const head = document.createElement('div');
      head.className = 'rp-head';
      const kind = document.createElement('span');
      kind.className = `ev-kind ev-${KIND_CATEGORY[event.eventKind] ?? 'device'}`;
      kind.textContent = event.eventKind;
      const meta = document.createElement('span');
      meta.className = 'hint';
      meta.textContent = `${event.incidentId} · ${timeOf(event.ts)} · ${t('replay.actor')} ${event.actorId ?? 'system'}${event.correlationId ? ` · ${t('replay.corr')} ${event.correlationId}` : ''}`;
      head.append(kind, meta);
      const sum = document.createElement('div');
      sum.textContent = summarizeEvent(event);
      const pre = document.createElement('pre');
      pre.className = 'rp-payload';
      pre.textContent = JSON.stringify(event.payload ?? {}, null, 2);
      detail.replaceChildren(head, sum, pre);
    }
    markCurrentRow(event);
    if (activeTab !== 'incidents') return;
  }

  $('rp-play').addEventListener('click', () => {
    if (!ensureLoaded()) return;
    if (replay.playing) replay.pause();
    else replay.play();
  });
  $('rp-reset').addEventListener('click', () => {
    if (!ensureLoaded()) return;
    replay.seek(-1);
  });
  $('rp-back').addEventListener('click', () => {
    if (ensureLoaded()) replay.stepBack();
  });
  $('rp-fwd').addEventListener('click', () => {
    if (ensureLoaded()) replay.stepForward();
  });
  $('rp-speed').addEventListener('change', (ev) => replay.setSpeed(Number(ev.target.value)));
  $('rp-scrub').addEventListener('input', (ev) => {
    if (ensureLoaded()) replay.seek(Number(ev.target.value));
  });
  $('ev-demo').addEventListener('click', () => {
    deps.appendDemo();
    renderIncidents();
  });
  $('ev-clear').addEventListener('click', () => {
    replay.stop();
    store.clear();
    renderIncidents();
  });
  $('ev-export-json').addEventListener('click', () => {
    downloadFile(
      `aegis-incident-events-${buildingId}.json`,
      'application/json;charset=utf-8',
      JSON.stringify({ feed: 'status/1', buildingId, exportedAt: new Date().toISOString(), events: store.all }, null, 2),
    );
  });
  $('ev-export-csv').addEventListener('click', () => {
    const rows = store.all.map((e) => ({ ...e, payload: JSON.stringify(e.payload ?? {}) }));
    downloadFile(
      `aegis-incident-events-${buildingId}.csv`,
      'text/csv;charset=utf-8',
      toCSV(rows, [
        { key: 'seq' }, { key: 'ts' }, { key: 'incidentId' }, { key: 'eventKind' },
        { key: 'actorId' }, { key: 'correlationId' }, { key: 'payload' },
      ]),
    );
  });

  // --- chaos control -------------------------------------------------------------

  function afterChaosCommand() {
    // Chaos runs against the mock simulation; switch the feed if needed.
    if (chaos.anyEnabled && feed.mode !== 'mock') feed.forceMock();
    renderChaos();
  }

  function renderChaos() {
    const st = chaos.state;
    const cards = [
      ['ch-drop', st.dropAck, 'ch-drop-btn', 'ch-drop-state'],
      ['ch-delay', st.delayEnabled, 'ch-delay-btn', 'ch-delay-state'],
      ['ch-disc', st.disconnectEnabled, 'ch-disc-btn', 'ch-disc-state'],
    ];
    for (const [card, on, btn, stateEl] of cards) {
      $(card).classList.toggle('chaos-on', on);
      $(btn).textContent = t(on ? 'common.disable' : 'common.enable');
      $(stateEl).textContent = t(on ? 'common.active' : 'common.idle');
      $(stateEl).className = `chaos-state ${on ? 'on' : ''}`;
    }
    $('ch-delay-ms').value = String(st.delayMs);
    $('ch-delay-ms-val').textContent = `${st.delayMs} ms`;
    $('ch-disc-pct').value = String(st.disconnectPct);
    $('ch-disc-pct-val').textContent = `${st.disconnectPct}%`;
    $('ch-feed').textContent = `${t('chaos.feed')}: ${feed.mode}${feed.forcedMock ? ` (${t('chaos.forcedMock')})` : ''}`;
    $('ch-live').disabled = feed.mode !== 'mock';
    $('ch-note').textContent =
      t(feed.mode === 'mock' ? 'chaos.note.mock' : 'chaos.note.live');
    const tbody = $('ch-log').querySelector('tbody');
    tbody.replaceChildren(
      ...chaos.log.map((r) => {
        const tr = document.createElement('tr');
        for (const text of [timeOf(r.ts), r.id, r.command, JSON.stringify(r.params), formatChaosCommandStatus(r, t)]) {
          const td = document.createElement('td');
          td.textContent = text;
          tr.append(td);
        }
        tr.className = r.status === 'acknowledged' ? 'log-ok' : 'log-sent';
        return tr;
      }),
    );
    if (!chaos.log.length) {
      const tr = document.createElement('tr');
      const td = document.createElement('td');
      td.colSpan = 5;
      td.className = 'hint';
      td.textContent = t('chaos.noCommands');
      tr.append(td);
      tbody.replaceChildren(tr);
    }
  }

  $('ch-drop-btn').addEventListener('click', () => {
    chaos.command('DROP_ACK', { enabled: !chaos.state.dropAck });
    afterChaosCommand();
  });
  $('ch-delay-btn').addEventListener('click', () => {
    chaos.command('DELAY_ACK', { enabled: !chaos.state.delayEnabled, ms: Number($('ch-delay-ms').value) });
    afterChaosCommand();
  });
  $('ch-disc-btn').addEventListener('click', () => {
    chaos.command('DISCONNECT', { enabled: !chaos.state.disconnectEnabled, pct: Number($('ch-disc-pct').value) });
    afterChaosCommand();
  });
  $('ch-delay-ms').addEventListener('input', (ev) => {
    $('ch-delay-ms-val').textContent = `${ev.target.value} ms`;
  });
  $('ch-delay-ms').addEventListener('change', (ev) => {
    if (chaos.state.delayEnabled) {
      chaos.command('DELAY_ACK', { enabled: true, ms: Number(ev.target.value) });
      afterChaosCommand();
    }
  });
  $('ch-disc-pct').addEventListener('input', (ev) => {
    $('ch-disc-pct-val').textContent = `${ev.target.value}%`;
  });
  $('ch-disc-pct').addEventListener('change', (ev) => {
    if (chaos.state.disconnectEnabled) {
      chaos.command('DISCONNECT', { enabled: true, pct: Number(ev.target.value) });
      afterChaosCommand();
    }
  });
  $('ch-alloff').addEventListener('click', () => {
    chaos.allOff();
    renderChaos();
  });
  $('ch-live').addEventListener('click', () => {
    chaos.allOff();
    feed.releaseMock();
    renderChaos();
  });

  // --- reports ---------------------------------------------------------------------

  function renderReports() {
    const s = history.stats();
    $('rp-samples').textContent = t('reports.samples', { count: s.samples });
    $('rp-window').textContent = s.from
      ? t('reports.window', { from: timeOf(s.from), to: timeOf(s.to) })
      : t('reports.noSamples');
    const tbody = $('rp-stats').querySelector('tbody');
    const LABELS = { connected: t('metrics.connected'), p50: t('metrics.p50'), p95: t('metrics.p95'), p99: t('metrics.p99'), retryCount: t('metrics.retries') };
    tbody.replaceChildren(
      ...Object.keys(LABELS).map((key) => {
        const m = s.metrics[key];
        const tr = document.createElement('tr');
        for (const text of [LABELS[key], m ? m.current : '–', m ? m.min : '–', m ? m.avg : '–', m ? m.max : '–']) {
          const td = document.createElement('td');
          td.textContent = String(text);
          tr.append(td);
        }
        return tr;
      }),
    );
    const sparks = $('rp-sparks');
    sparks.replaceChildren(
      ...['p50', 'p95', 'p99'].map((key) => {
        const row = document.createElement('div');
        row.className = 'spark-row';
        const label = document.createElement('span');
        label.className = 'spark-label';
        label.textContent = key;
        const values = history.series(key).map((p) => p.value);
        const svg = document.createElement('span');
        svg.className = 'spark-svg';
        svg.innerHTML = sparklineSVG(values, { stroke: key === 'p99' ? '#ef4444' : key === 'p95' ? '#facc15' : '#22c55e' });
        const cur = document.createElement('span');
        cur.className = 'spark-cur';
        cur.textContent = values.length ? `${values[values.length - 1]} ms` : '–';
        row.append(label, svg, cur);
        return row;
      }),
    );
  }

  $('rp-csv').addEventListener('click', () => exportMetricsCSV(history, buildingId));
  $('rp-json').addEventListener('click', () => exportMetricsJSON(history, buildingId));
  $('rp-clear').addEventListener('click', () => {
    history.clear();
    renderReports();
  });

  // --- delivery funnel ----------------------------------------------------------------

  function renderFunnel() {
    const rows = funnel.all(getState());
    const activeCount = rows.filter((r) => r.active).length;
    $('fn-count').textContent = t('funnel.count', { active: activeCount, total: rows.length });
    const select = $('fn-select');
    if (!rows.some((r) => r.alertId === selectedAlertId)) selectedAlertId = rows[0]?.alertId ?? null;
    select.replaceChildren(
      ...rows.map((r) => {
        const opt = document.createElement('option');
        opt.value = r.alertId;
        const scope = r.scopeLabel || r.zoneCode || 'ALL';
        opt.textContent = `${r.active ? '●' : '○'} ${r.alertId} · ${scope} · ${r.severity}${r.active ? '' : ` (${t('funnel.closed')})`}`;
        opt.selected = r.alertId === selectedAlertId;
        return opt;
      }),
    );
    if (!rows.length) {
      const opt = document.createElement('option');
      opt.textContent = t('funnel.noAlerts');
      select.replaceChildren(opt);
    }
    const f = rows.find((r) => r.alertId === selectedAlertId) ?? null;
    const bars = $('fn-bars');
    const detail = $('fn-detail');
    if (!f) {
      bars.replaceChildren(Object.assign(document.createElement('p'), { className: 'hint', textContent: t('funnel.noFunnels') }));
      detail.textContent = '';
    } else {
      const stages = [
        [t('funnel.stage.targeted'), f.targeted, 'fn-targeted'],
        [t('funnel.stage.received'), f.received, 'fn-received'],
        [t('funnel.stage.acknowledged'), f.acknowledged, 'fn-acked'],
        [t('funnel.stage.userAck'), f.userAcknowledged ?? 0, 'fn-user-ack'],
        [t('funnel.stage.failed'), f.failed, 'fn-failed'],
      ];
      bars.replaceChildren(
        ...stages.map(([label, value, cls]) => {
          const row = document.createElement('div');
          row.className = 'fn-row';
          const lab = document.createElement('span');
          lab.className = 'fn-label';
          lab.textContent = label;
          const track = document.createElement('div');
          track.className = 'fn-track';
          const fill = document.createElement('div');
          fill.className = `fn-fill ${cls}`;
          fill.style.width = `${Math.max(f.targeted ? (value / f.targeted) * 100 : 0, value > 0 ? 2 : 0)}%`;
          track.append(fill);
          const num = document.createElement('span');
          num.className = 'fn-num';
          num.textContent = `${value} · ${pct(f.targeted ? value / f.targeted : 0)}`;
          row.append(lab, track, num);
          return row;
        }),
      );
      const chips = document.createElement('div');
      chips.className = 'fn-chips';
      for (const text of [
        t('funnel.chip.pending', { count: f.pending }),
        t('funnel.chip.unacked', { count: f.unacked }),
        t('funnel.chip.ackRate', { value: pct(f.ackRate) }),
        t('funnel.chip.userAckRate', { value: pct(f.userAckRate ?? 0) }),
        t('funnel.chip.failRate', { value: pct(f.failRate) }),
      ]) {
        const chip = document.createElement('span');
        chip.className = 'pill';
        chip.textContent = text;
        chips.append(chip);
      }
      bars.append(chips);
      detail.textContent =
        t('funnel.detail.headline', { message: f.message }) +
        (f.zoneTotals
          ? t('funnel.detail.zoneTotals', {
              received: f.zoneTotals.received,
              acknowledged: f.zoneTotals.acknowledged,
              failed: f.zoneTotals.failed,
            })
          : '') +
        t('funnel.detail.since', { time: timeOf(f.openedTs) }) +
        (f.closedTs ? t('funnel.detail.closed', { time: timeOf(f.closedTs) }) : '') +
        t('funnel.detail.zone', { code: f.scopeLabel || f.zoneCode || 'ALL', floor: f.floorNumber });
    }
    const tbody = $('fn-table').querySelector('tbody');
    tbody.replaceChildren(
      ...rows.map((r) => {
        const tr = document.createElement('tr');
        tr.className = r.active ? `fn-row-${r.severity}` : 'fn-row-closed';
        const scope = r.scopeLabel || r.zoneCode || 'ALL';
        for (const text of [r.alertId, scope, t(r.active ? 'funnel.active' : 'funnel.closed'), r.targeted, r.received, r.acknowledged, r.failed, pct(r.ackRate)]) {
          const td = document.createElement('td');
          td.textContent = String(text);
          tr.append(td);
        }
        tr.addEventListener('click', () => {
          selectedAlertId = r.alertId;
          renderFunnel();
        });
        return tr;
      }),
    );
    if (!rows.length) {
      const tr = document.createElement('tr');
      const td = document.createElement('td');
      td.colSpan = 8;
      td.className = 'hint';
      td.textContent = t('funnel.noAlerts');
      tr.append(td);
      tbody.replaceChildren(tr);
    }
  }

  $('fn-select').addEventListener('change', (ev) => {
    selectedAlertId = ev.target.value;
    renderFunnel();
  });
  $('fn-csv').addEventListener('click', () => {
    const rows = funnel.all(getState());
    downloadFile(
      `aegis-delivery-funnel-${buildingId}.csv`,
      'text/csv;charset=utf-8',
      toCSV(rows, [
        { key: 'alertId' }, { key: 'zoneCode' }, { key: 'floorNumber' }, { key: 'severity' },
        { key: 'active' }, { key: 'openedTs' }, { key: 'closedTs' }, { key: 'targeted' },
        { key: 'received' }, { key: 'acknowledged' }, { key: 'failed' }, { key: 'pending' },
        { key: 'unacked' }, { key: 'ackRate' }, { key: 'failRate' },
      ]),
    );
  });
  $('fn-json').addEventListener('click', () => {
    downloadFile(
      `aegis-delivery-funnel-${buildingId}.json`,
      'application/json;charset=utf-8',
      JSON.stringify(
        { feed: 'status/1', buildingId, exportedAt: new Date().toISOString(), note: t('funnel.exportNote'), alerts: funnel.all(getState()) },
        null,
        2,
      ),
    );
  });

  // --- operator bridge (REAL commands over HTTP -> EBSP/TLS) --------------------
  // This tab does NOT touch the mock simulation. The Python bridge at
  // http://localhost:9445 forwards commands to the real client/server stack.
  // The Chaos tab stays mock-only.

  const OP_BUTTONS = ['op-login', 'op-logout', 'op-ping', 'op-fleet-start', 'op-fleet-stop', 'op-publish', 'op-update', 'op-all-clear', 'op-retry-demo', 'op-cancel', 'op-rollcall-btn', 'op-report-html', 'op-report-csv'];
  const BRIDGE_BASE = resolveSafeBridgeUrl(globalThis.location?.search ?? '', globalThis.location);
  const opState = {
    busy: false, lastAlertId: null, stats: null, health: null, templates: [], zones: [], floors: [],
    templatesLoaded: false, templatesInFlight: null,
    statusKey: 'operator.idle', statusKind: '',
    rcAlertId: null, rcAlertState: null, rcIsAllClear: false, rcLastStatus: null,
    rcFeedback: null,
    lastAutoTitle: null, lastAutoInstruction: null,
  };
  let rcTimer = null;
  let rcInFlight = false;
  let rcPollGen = 0;

  const opStamp = () => new Date().toLocaleTimeString('en-GB', { hour12: false });

  function opSetStatus(key, kind = '') {
    const el = $('op-status');
    if (!el) return;
    opState.statusKey = key;
    opState.statusKind = kind;
    el.textContent = t(key);
    el.className = `pill${kind ? ` op-status-${kind}` : ''}`;
  }

  function opLogLine(text, kind = 'info') {
    const box = $('op-log');
    if (!box) return;
    box.querySelector('.op-log-empty')?.remove();
    const line = document.createElement('div');
    line.className = `op-log-line op-log-${kind}`;
    line.textContent = `[${opStamp()}] ${text}`;
    box.append(line);
    while (box.childElementCount > 200) box.firstElementChild.remove();
    box.scrollTop = box.scrollHeight;
  }

  /** Find the first non-empty value for any of `keys`, including nested objects. */
  function opPick(obj, keys) {
    if (!obj || typeof obj !== 'object') return undefined;
    for (const key of keys) {
      if (obj[key] !== undefined && obj[key] !== null) return obj[key];
    }
    for (const value of Object.values(obj)) {
      if (value && typeof value === 'object' && !Array.isArray(value)) {
        const found = opPick(value, keys);
        if (found !== undefined) return found;
      }
    }
    return undefined;
  }

  function opDeliveryCount(data) {
    const direct = opPick(data, ['deliveryCount', 'delivery_count', 'deliveredCount', 'delivered']);
    if (direct !== undefined) return direct;
    for (const key of ['deliveries', 'deliveryResults', 'deliveryTargets', 'targets']) {
      const arr = opPick(data, [key]);
      if (Array.isArray(arr)) return arr.length;
    }
    return undefined;
  }

  async function opFetch(path, body, extraHeaders = {}) {
    const controller = new AbortController();
    const timeoutMs = String(path).startsWith('/api/admin/devices/hw-test') ? 20000 : 15000;
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const init = { signal: controller.signal, headers: { Accept: 'application/json', ...extraHeaders } };
      if (body !== undefined) {
        init.method = 'POST';
        init.headers['Content-Type'] = 'application/json';
        init.body = JSON.stringify(body);
      }
      const res = await fetch(`${BRIDGE_BASE}${path}`, init);
      const raw = await res.text();
      let data = null;
      try { data = raw ? JSON.parse(raw) : null; } catch { /* non-JSON response */ }
      if (!res.ok || data?.ok === false) {
        const detail = data?.error ?? data?.message ?? raw?.slice(0, 200) ?? '';
        const err = new Error(`${path} → HTTP ${res.status}${detail ? ` · ${detail}` : ''}`);
        err.status = res.status;
        err.code = data?.code ?? null;
        err.detail = detail;
        err.data = data;
        if (typeof data?.retryAfterSeconds === 'number') err.retryAfterSeconds = data.retryAfterSeconds;
        throw err;
      }
      return data ?? { ok: true, note: t('operator.emptyResponse') };
    } catch (err) {
      if (err?.name === 'AbortError') {
        const timeoutErr = new Error(t('operator.timeout', { path }));
        timeoutErr.name = 'AbortError';
        timeoutErr.isTimeout = true;
        throw timeoutErr;
      }
      throw err;
    } finally {
      clearTimeout(timer);
    }
  }

  function opAuth() {
    return { username: $('op-user').value.trim(), password: $('op-pass').value };
  }

  function renderOperatorSession() {
    const pill = $('op-session');
    const logoutBtn = $('op-logout');
    const sess = operatorClient.getSession();
    const hasToken = Boolean(operatorClient.getToken());
    if (pill) {
      if (hasToken && sess) {
        const rolePart = sess.role ? ` (${sess.role})` : '';
        pill.textContent = t('operator.sessionActive', { user: sess.username, role: rolePart });
        pill.className = 'pill op-session-ok';
      } else {
        pill.textContent = t('operator.sessionSignedOut');
        pill.className = 'pill';
      }
    }
    if (logoutBtn && !opState.busy) {
      logoutBtn.disabled = !(hasToken || adminClient.hasToken());
    }
  }

  const operatorClient = createOperatorSessionClient({
    fetchFn: opFetch,
    getCredentials: opAuth,
    onSessionChange: () => renderOperatorSession(),
  });

  async function opRequest(path, body = {}, opts = {}) {
    try {
      return await operatorClient.request(path, body, opts);
    } catch (err) {
      if (err?.status === 401) {
        renderOperatorSession();
        if (!opts.silent) {
          opLogLine(t('operator.reauthRequired'), 'warn');
        }
      }
      throw err;
    }
  }

  function renderHealthPills() {
    deps.onHealthUpdate?.(opState.health);
    const box = $('admin-health-pills');
    if (!box) return;
    const badges = extractHealthBadges(opState.health);
    if (!badges.length) {
      box.hidden = true;
      box.replaceChildren();
      return;
    }
    box.replaceChildren(
      ...badges.map((b) => {
        const span = document.createElement('span');
        span.className = `health-pill hp-${b.tone}`;
        span.textContent = t(b.labelKey, b.vars);
        if (b.fullTitle) span.title = b.fullTitle;
        return span;
      }),
    );
    box.hidden = false;
  }

  async function refreshHealth() {
    try {
      const data = await opFetch('/api/health');
      opState.health = data;
      renderHealthPills();
      return data;
    } catch {
      return null;
    }
  }

  function opPublishBody(overrides = {}) {
    return {
      floor: $('op-floor').value,
      zone: $('op-zone').value,
      category: $('op-category').value,
      priority: $('op-priority').value,
      title: $('op-title').value.trim(),
      instruction: $('op-instruction').value.trim(),
      silent: $('op-silent').checked,
      ...overrides,
    };
  }

  /** Log time + alertId + deliveryCount and remember the alert for Cancel. */
  function opRemember(data, body) {
    const alertId = opPick(data, ['alertId', 'alert_id', 'alertID']) ?? body?.alertId;
    if (alertId != null) {
      opState.lastAlertId = String(alertId);
      const field = $('op-alert-id');
      if (field) field.value = opState.lastAlertId;
    }
    const dc = opDeliveryCount(data);
    const extra = opPick(data, ['state', 'deliveryState']);
    opLogLine(
      t('operator.logOk', {
        id: alertId ?? '–',
        dc: dc ?? '–',
        state: extra ? t('operator.logState', { state: extra }) : '',
      }),
      'ok',
    );
  }

  async function opShowStats() {
    const token = adminClient.getToken() || operatorClient.getToken();
    if (!token) return;
    try {
      opState.stats = await opFetch('/api/fleet/stats', undefined, {
        Authorization: `Bearer ${token}`,
      });
      renderOperator();
      opLogLine(`${t('operator.fleetStats')} · ${JSON.stringify(opState.stats)}`);
    } catch (err) {
      if (err?.status === 401 || err?.status === 403) return;
      opLogLine(`${t('operator.fleetStats')} ${t('operator.errorShort')} · ${err.message}`, 'error');
    }
  }

  function opRenderTemplateOptions() {
    const sel = $('op-template');
    if (!sel) return;
    const prev = sel.value;
    const lang = getLang();
    const first = document.createElement('option');
    first.value = '';
    first.setAttribute('data-i18n', 'operator.templateNone');
    first.textContent = t('operator.templateNone');
    sel.replaceChildren(first, ...opState.templates.map((tpl) => {
      const opt = document.createElement('option');
      opt.value = tpl.code;
      const { title } = pickTemplateTexts(tpl, lang);
      opt.textContent = `[${tpl.priority}] ${tpl.code} — ${title}`;
      return opt;
    }));
    if (prev && [...sel.options].some((o) => o.value === prev)) sel.value = prev;
  }

  function opSyncLocalizedDefaults() {
    const titleEl = $('op-title');
    const instrEl = $('op-instruction');
    if (!titleEl || !instrEl) return;
    const selCode = $('op-template')?.value ?? '';
    const tpl = selCode ? opState.templates.find((x) => x.code === selCode) : null;
    const nextTexts = tpl
      ? pickTemplateTexts(tpl, getLang())
      : { title: t('operator.defaultTitle'), body: t('operator.defaultInstruction') };
    if (opState.lastAutoTitle === null || titleEl.value === opState.lastAutoTitle) {
      titleEl.value = nextTexts.title;
      opState.lastAutoTitle = nextTexts.title;
    }
    if (opState.lastAutoInstruction === null || instrEl.value === opState.lastAutoInstruction) {
      instrEl.value = nextTexts.body;
      opState.lastAutoInstruction = nextTexts.body;
    }
  }

  async function opLoadTemplates() {
    if (opState.templatesLoaded) return;
    if (opState.templatesInFlight) return opState.templatesInFlight;
    opState.templatesInFlight = (async () => {
      try {
        const data = await opFetch('/api/templates');
        opState.templates = Array.isArray(data?.templates) ? data.templates : [];
        opState.zones = Array.isArray(data?.zones) ? data.zones : [];
        opState.floors = Array.isArray(data?.floors) ? data.floors : [];
        opState.templatesLoaded = true;
        opRenderTemplateOptions();
        opUpdateZoneOptionLabels();
        adminRenderFloorOptions();
      } catch { /* bridge offline or legacy bridge */ } finally {
        opState.templatesInFlight = null;
      }
    })();
    return opState.templatesInFlight;
  }

  function opUpdateZoneOptionLabels() {
    const floor = $('op-floor')?.value;
    const zoneSel = $('op-zone');
    if (!zoneSel) return;
    for (const opt of zoneSel.options) {
      if (opt.value === 'ALL') continue;
      if (!floor || floor === 'ALL') {
        opt.textContent = opt.value;
        continue;
      }
      const code = `F${String(floor).padStart(2, '0')}-${opt.value}`;
      const match = opState.zones.find((z) => z.zoneCode === code);
      const label = match?.label || zoneLabelFor(code);
      opt.textContent = label ? `${opt.value} · ${label}` : opt.value;
    }
  }

  $('op-floor')?.addEventListener('change', opUpdateZoneOptionLabels);
  $('op-template')?.addEventListener('change', () => {
    const code = $('op-template').value;
    const tpl = opState.templates.find((x) => x.code === code);
    if (!tpl) return;
    const { title, body } = pickTemplateTexts(tpl, getLang());
    $('op-priority').value = tpl.priority;
    $('op-category').value = tpl.category;
    $('op-title').value = title;
    $('op-instruction').value = body;
    opState.lastAutoTitle = title;
    opState.lastAutoInstruction = body;
  });

  function stopRollCallPolling() {
    if (rcTimer !== null) {
      clearInterval(rcTimer);
      rcTimer = null;
    }
    rcPollGen += 1;
  }

  function syncRollCallPolling() {
    const shouldPoll = shouldPollRollCall({
      activeTab,
      alertId: opState.rcAlertId,
      alertState: opState.rcAlertState,
      isAllClear: opState.rcIsAllClear,
    });
    if (!shouldPoll) {
      stopRollCallPolling();
      return;
    }
    if (rcTimer === null) {
      rcTimer = setInterval(() => {
        opPollRollCallTick();
      }, ROLLCALL_POLL_MS);
    }
  }

  async function opPollRollCallTick() {
    if (!shouldPollRollCall({
      activeTab,
      alertId: opState.rcAlertId,
      alertState: opState.rcAlertState,
      isAllClear: opState.rcIsAllClear,
    })) {
      stopRollCallPolling();
      return;
    }
    if (rcInFlight || opState.busy) return;
    const id = opState.rcAlertId;
    const gen = rcPollGen;
    rcInFlight = true;
    try {
      const st = await opRequest('/api/alert-status', { alertId: id }, { retry: false, silent: true });
      if (gen !== rcPollGen || activeTab !== 'operator') return;
      renderRollCall(st);
    } catch (err) {
      // Stop polling immediately on auth/not-found/rate-limit (401/403/404/429) to avoid storms.
      if (isRollCallTerminalError(err)) {
        stopRollCallPolling();
        if (err?.status === 401) {
          opLogLine(t('operator.reauthRequired'), 'warn');
          renderOperatorSession();
        }
      }
    } finally {
      rcInFlight = false;
    }
  }

  function renderRollCall(st) {
    const titleEl = $('op-rc-title');
    const sum = $('op-rc-summary');
    const tbody = $('op-rollcall-table')?.querySelector('tbody');
    if (!tbody) return;
    if (!st || !st.ok) return;
    opState.rcLastStatus = st;
    const cls = classifyRollCallStatus(st);
    opState.rcAlertState = cls.state;
    if (cls.shouldStopPolling) stopRollCallPolling();

    if (titleEl) {
      titleEl.textContent = cls.isAllClear
        ? t('operator.rollcallTitleAllClear')
        : cls.isCancelled
          ? t('operator.rollcallTitleCancelled')
          : cls.isExpired
            ? t('operator.rollcallTitleExpired')
            : t('operator.rollcallTitle');
    }
    if (sum) {
      if (cls.isAllClear) {
        const idPart = st.alertId ? ` · ${st.alertId}` : '';
        sum.textContent = t('operator.rc.summaryAllClear', { idPart });
      } else if (cls.isCancelled) {
        sum.textContent = t('operator.rc.summaryCancelled', {
          targeted: st.targeted ?? 0,
          acked: st.userAcked ?? 0,
          cancelled: cls.cancelledDevices.length,
        });
      } else {
        const autoSuffix = rcTimer !== null && !cls.shouldStopPolling ? t('operator.rc.autoLive') : '';
        sum.textContent = t('operator.rc.summary', {
          targeted: st.targeted ?? 0, received: st.received ?? 0,
          acked: st.userAcked ?? 0, failed: st.failed ?? 0,
        }) + autoSuffix;
      }
    }

    if (cls.isAllClear) {
      const tr = document.createElement('tr');
      const td = document.createElement('td');
      td.colSpan = 5;
      td.className = 'hint';
      td.textContent = t('operator.rc.allClearNote');
      tr.append(td);
      tbody.replaceChildren(tr);
      return;
    }

    if (cls.isCancelled) {
      const rows = [];
      const noteTr = document.createElement('tr');
      const noteTd = document.createElement('td');
      noteTd.colSpan = 5;
      noteTd.className = 'hint';
      noteTd.textContent = t('operator.rc.cancelledNote', { count: cls.cancelledDevices.length });
      noteTr.append(noteTd);
      rows.push(noteTr);
      for (const d of cls.cancelledDevices) {
        const tr = document.createElement('tr');
        tr.className = 'rc-cancelled-row';
        for (const val of [
          d.deviceCode ?? '–',
          formatRoomColumn(d),
          'CANCELLED',
          d.received ? t('admin.yes') : t('admin.no'),
          String(d.attempts ?? 0),
        ]) {
          const td = document.createElement('td');
          td.textContent = val;
          tr.append(td);
        }
        rows.push(tr);
      }
      tbody.replaceChildren(...rows);
      return;
    }

    const list = cls.unconfirmed;
    if (!list.length) {
      const tr = document.createElement('tr');
      const td = document.createElement('td');
      td.colSpan = 5;
      td.className = 'hint';
      td.textContent = cls.isExpired ? t('operator.rc.expiredNote') : t('operator.rc.allConfirmed');
      tr.append(td);
      tbody.replaceChildren(tr);
      return;
    }
    tbody.replaceChildren(...list.map((d) => {
      const tr = document.createElement('tr');
      if (d.state === 'FAILED') tr.className = 'admin-audit-bad';
      for (const val of [
        d.deviceCode ?? '–',
        formatRoomColumn(d),
        d.state ?? '–',
        d.received ? t('admin.yes') : t('admin.no'),
        String(d.attempts ?? 0),
      ]) {
        const td = document.createElement('td');
        td.textContent = val;
        tr.append(td);
      }
      return tr;
    }));
  }

  async function opRefreshRollCall(alertId) {
    if (!alertId) return;
    try {
      const st = await opRequest('/api/alert-status', { alertId }, { silent: true });
      renderRollCall(st);
    } catch { /* ignore if non-scoped or bridge offline */ }
  }

  function opRcSetFeedback(key, kind = '', vars) {
    opState.rcFeedback = key ? { key, kind, vars } : null;
    renderRollCallFeedback();
  }

  function renderRollCallFeedback() {
    const el = $('op-rc-feedback');
    if (!el) return;
    if (!opState.rcFeedback?.key) {
      el.hidden = true;
      el.textContent = '';
      el.className = 'op-rc-feedback';
      return;
    }
    const { key, kind, vars } = opState.rcFeedback;
    el.hidden = false;
    el.textContent = t(key, vars);
    el.className = `op-rc-feedback${kind ? ` op-rc-feedback-${kind}` : ''}`;
  }

  function renderOperator(opts = {}) {
    if (opts.tabEnter || !opState.templatesLoaded && !opts.fromFeed) opLoadTemplates();
    opUpdateZoneOptionLabels();
    const bridge = $('op-bridge');
    if (bridge) bridge.textContent = t('operator.bridge', { bridge: BRIDGE_BASE });
    const stats = opState.stats;
    const field = $('op-fleet-stats');
    if (field) {
      if (!stats) field.textContent = t('operator.fleetNone');
      else {
        const count = opPick(stats, ['deviceCount', 'deviceTotal', 'count', 'total', 'fleetSize', 'devices']);
        const online = opPick(stats, ['online', 'onlineCount', 'connected']);
        const silent = opPick(stats, ['silent', 'silentCount', 'silentDevices']);
        field.textContent = t('operator.fleet', { count: Array.isArray(count) ? count.length : (count ?? '–') }) +
          `${online != null ? t('operator.fleetOnline', { count: online }) : ''}${silent != null ? t('operator.fleetSilent', { count: silent }) : ''}`;
      }
    }
    if (opState.statusKey) opSetStatus(opState.statusKey, opState.statusKind ?? '');
    renderOperatorSession();
    renderRollCallFeedback();
    if (opState.rcLastStatus) renderRollCall(opState.rcLastStatus);
  }

  async function opWithBusy(label, fn) {
    if (opState.busy) return;
    opState.busy = true;
    for (const id of OP_BUTTONS) {
      const btn = $(id);
      if (btn) btn.disabled = true;
    }
    opSetStatus('operator.busy', 'busy');
    opLogLine(t('operator.sending', { label }));
    try {
      await fn();
      opSetStatus('operator.ok', 'ok');
    } catch (err) {
      opLogLine(`${label} · ${t('operator.errorShort')} · ${err.message}`, 'error');
      opSetStatus('operator.error', 'error');
    } finally {
      opState.busy = false;
      for (const id of OP_BUTTONS) {
        const btn = $(id);
        if (btn) btn.disabled = false;
      }
      renderOperatorSession();
    }
  }

  $('op-login')?.addEventListener('click', () => opWithBusy(t('operator.login'), async () => {
    const creds = opAuth();
    if (!creds.username || !creds.password) throw new Error(t('operator.missingCreds'));
    await operatorClient.logout();
    const tok = await operatorClient.login();
    if (tok) {
      const sess = operatorClient.getSession();
      const rolePart = sess?.role ? ` (${sess.role})` : '';
      opLogLine(t('operator.logLoginOk', { user: sess?.username || creds.username, role: rolePart }), 'ok');
    }
    renderOperatorSession();
  }));

  $('op-logout')?.addEventListener('click', () => opWithBusy(t('operator.logout'), async () => {
    stopRollCallPolling();
    opRcSetFeedback(null);
    await operatorClient.logout();
    if (adminClient.hasToken()) {
      await adminClient.logout();
      clearAdminViewForSignOut();
    }
    if ($('op-pass')) $('op-pass').value = '';
    opLogLine(t('operator.logLogoutOk'), 'info');
    renderOperatorSession();
  }));

  $('op-ping').addEventListener('click', () => opWithBusy(t('operator.ping'), async () => {
    const data = await opFetch('/api/health');
    opState.health = data;
    renderHealthPills();
    opLogLine(t('operator.logHealthOk', { data: JSON.stringify(data) }), 'ok');
    await opShowStats();
  }));

  $('op-fleet-start').addEventListener('click', () => opWithBusy(t('operator.fleetStart'), async () => {
    const count = Math.max(1, Math.min(500, Number($('op-count').value) || 20));
    const body = { count, silentFloor: 1 };
    const data = adminClient.hasToken()
      ? await adminFetch('/api/fleet/start', body)
      : await opRequest('/api/fleet/start', body);
    opLogLine(t('operator.logFleetStartOk', {
      count,
      data: data ? ` · ${JSON.stringify(data)}` : '',
    }), 'ok');
    await opShowStats();
  }));

  $('op-fleet-stop').addEventListener('click', () => opWithBusy(t('operator.fleetStop'), async () => {
    const data = adminClient.hasToken()
      ? await adminFetch('/api/fleet/stop', {})
      : await opRequest('/api/fleet/stop', {});
    opLogLine(t('operator.logFleetStopOk', { data: data ? ` · ${JSON.stringify(data)}` : '' }), 'ok');
    await opShowStats();
  }));

  $('op-publish').addEventListener('click', () => opWithBusy(t('operator.publish'), async () => {
    const body = opPublishBody();
    const res = await opRequest('/api/publish', body);
    opRemember(res, body);
    const id = res?.alertId ?? opState.lastAlertId;
    if (body.category === 'ALL_CLEAR') {
      opState.rcAlertId = null;
      opState.rcAlertState = 'ALL_CLEAR';
      opState.rcIsAllClear = true;
      stopRollCallPolling();
      renderRollCall({
        ok: true,
        state: 'ALL_CLEAR',
        allClear: true,
        alertId: id ?? '',
        deliveryCount: opDeliveryCount(res),
      });
    } else {
      opState.rcAlertId = id;
      opState.rcAlertState = 'ACTIVE';
      opState.rcIsAllClear = false;
      syncRollCallPolling();
      await opRefreshRollCall(id);
    }
  }));

  $('op-update')?.addEventListener('click', () => opWithBusy(t('operator.update'), async () => {
    const alertId = $('op-alert-id').value.trim() || opState.lastAlertId;
    if (!alertId) throw new Error(t('operator.noAlertId'));
    const body = { alertId, title: $('op-title').value.trim(), instruction: $('op-instruction').value.trim() };
    const res = await opRequest('/api/update', body);
    opRemember(res, body);
    opState.rcAlertId = alertId;
    opState.rcAlertState = 'ACTIVE';
    opState.rcIsAllClear = false;
    syncRollCallPolling();
    await opRefreshRollCall(alertId);
  }));

  $('op-all-clear')?.addEventListener('click', () => opWithBusy(t('operator.allClear'), async () => {
    const alertId = $('op-alert-id').value.trim() || opState.lastAlertId || '';
    const body = {
      alertId,
      sendNotice: true,
      // When cancelling a specific alertId, omit floor/zone so WebBridgeServer infers
      // the cancelled alert's exact scope instead of risking a mismatched dropdown value.
      ...(alertId ? {} : { floor: $('op-floor').value, zone: $('op-zone').value }),
    };
    const res = await opRequest('/api/all-clear', body);
    opRemember(res, body);
    opState.rcAlertId = null;
    opState.rcAlertState = 'ALL_CLEAR';
    opState.rcIsAllClear = true;
    stopRollCallPolling();
    renderRollCall({
      ok: true,
      state: 'ALL_CLEAR',
      allClear: true,
      alertId: res?.allClearAlertId ?? alertId ?? '',
      deliveryCount: opDeliveryCount(res),
    });
  }));

  $('op-rollcall-btn')?.addEventListener('click', () => opWithBusy(t('operator.rollcallBtn'), async () => {
    const alertId = $('op-alert-id').value.trim() || opState.lastAlertId;
    if (!alertId) throw new Error(t('operator.noAlertId'));
    opState.rcAlertId = alertId;
    opState.rcIsAllClear = false;
    const st = await opRequest('/api/alert-status', { alertId });
    opState.rcAlertState = String(st?.state ?? 'ACTIVE').toUpperCase();
    syncRollCallPolling();
    renderRollCall(st);
    opLogLine(`ALERT_STATUS · state=${st.state ?? 'ACTIVE'} · targeted=${st.targeted} · received=${st.received} · userAcked=${st.userAcked} · failed=${st.failed}`, 'ok');
  }));

  async function opExportPostIncident(format) {
    const fmt = format === 'csv' ? 'csv' : 'html';
    const label = t(fmt === 'csv' ? 'operator.reportCsv' : 'operator.reportHtml');
    const alertId = $('op-alert-id')?.value.trim() || opState.rcAlertId || opState.lastAlertId || '';
    if (!alertId) {
      opRcSetFeedback('operator.reportNoAlert', 'warn');
      opLogLine(t('operator.reportNoAlert'), 'warn');
      return;
    }
    const opToken = operatorClient.getToken();
    const admToken = adminClient.getToken();
    const activeToken = opToken || admToken || '';
    const tokenOwner = opToken ? 'operator' : (admToken ? 'admin' : null);
    if (!activeToken) {
      opRcSetFeedback('operator.reportAuthRequired', 'warn');
      opLogLine(t('operator.reportAuthRequired'), 'warn');
      return;
    }
    await opWithBusy(label, async () => {
      opRcSetFeedback('operator.reportGenerating', 'info', { format: fmt.toUpperCase(), id: alertId });
      try {
        const res = await fetchPostIncidentReport({
          bridgeBase: BRIDGE_BASE,
          alertId,
          format: fmt,
          token: activeToken,
        });
        const presented = presentPostIncidentBlob({
          blob: res.blob,
          format: res.format,
          filename: res.filename,
        });
        if (fmt === 'html') {
          if (presented.mode === 'fallback-download') {
            opRcSetFeedback('operator.reportHtmlPopupFallback', 'warn', { filename: res.filename });
            opLogLine(t('operator.reportHtmlPopupFallback', { filename: res.filename }), 'warn');
          } else {
            opRcSetFeedback('operator.reportHtmlReady', 'ok', { id: alertId });
            opLogLine(t('operator.reportHtmlReady', { id: alertId }), 'ok');
          }
        } else {
          opRcSetFeedback('operator.reportCsvReady', 'ok', { filename: res.filename, id: alertId });
          opLogLine(t('operator.reportCsvReady', { filename: res.filename, id: alertId }), 'ok');
        }
      } catch (err) {
        if (err?.status === 401) {
          if (tokenOwner === 'operator') operatorClient.invalidateToken(activeToken);
          else if (tokenOwner === 'admin') adminClient.invalidateToken(activeToken);
          renderOperatorSession();
          renderAdminSession();
          opRcSetFeedback('operator.reportAuthRequired', 'error');
        } else if (err?.status === 404) {
          opRcSetFeedback('operator.reportNotFound', 'error', { id: alertId });
        } else {
          const cls = classifyBridgeError(err);
          if (cls.kind === 'offline') {
            opRcSetFeedback('admin.bridgeOffline', 'error', { bridge: BRIDGE_BASE });
          } else if (cls.kind === 'timeout') {
            opRcSetFeedback('admin.timeout', 'error', { path: '/api/reports/post-incident' });
          } else {
            opRcSetFeedback('operator.reportFailed', 'error', { message: cls.detail || cls.message });
          }
        }
        throw err;
      }
    });
  }

  $('op-report-html')?.addEventListener('click', () => opExportPostIncident('html'));
  $('op-report-csv')?.addEventListener('click', () => opExportPostIncident('csv'));

  let lastSyncedSensorPolicyKey = '';
  function syncSensorPolicyFromFeed(pol) {
    if (!pol || typeof pol !== 'object') return;
    const key = `${pol.mode}|${pol.countdownSec}|${pol.fireScope}|${pol.gasScope}`;
    const pill = $('op-sensor-policy-pill');
    if (pill) {
      pill.textContent = pol.mode === 'COUNTDOWN'
        ? `COUNTDOWN · ${pol.countdownSec ?? 10}s`
        : String(pol.mode ?? 'MANUAL');
    }
    if (key === lastSyncedSensorPolicyKey) return;
    lastSyncedSensorPolicyKey = key;
    const modeSel = $('op-sensor-mode');
    if (modeSel && pol.mode) modeSel.value = pol.mode;
    const cdSel = $('op-sensor-countdown');
    if (cdSel && pol.countdownSec) {
      const val = String(pol.countdownSec);
      if ([...cdSel.options].some((o) => o.value === val)) cdSel.value = val;
    }
    const fireSel = $('op-sensor-fire-scope');
    if (fireSel && pol.fireScope) fireSel.value = pol.fireScope;
    const gasSel = $('op-sensor-gas-scope');
    if (gasSel && pol.gasScope) gasSel.value = pol.gasScope;
  }

  $('op-sensor-apply')?.addEventListener('click', () => opWithBusy(t('sensor.policy.apply'), async () => {
    const mode = $('op-sensor-mode')?.value || 'COUNTDOWN';
    const countdownSec = Number($('op-sensor-countdown')?.value || 10);
    const fireScope = $('op-sensor-fire-scope')?.value || 'BUILDING';
    const gasScope = $('op-sensor-gas-scope')?.value || 'FLOOR';
    const res = await opRequest('/api/sensor-policy', {
      mode,
      countdownSec,
      fireScope,
      gasScope,
    });
    if (res?.sensorPolicy) {
      lastSyncedSensorPolicyKey = '';
      syncSensorPolicyFromFeed(res.sensorPolicy);
    }
    opLogLine(t('sensor.policy.saved', {
      mode, sec: countdownSec, fire: fireScope, gas: gasScope,
    }), 'ok');
  }));

  async function sensorCountdownAction(action, reportId) {
    if (!reportId) return;
    const isFire = action === 'fire';
    const label = t(isFire ? 'sensor.countdown.fireNow' : 'sensor.countdown.dismiss');
    await opWithBusy(label, async () => {
      const endpoint = isFire ? '/api/sensor-countdown/fire' : '/api/sensor-countdown/dismiss';
      const res = await opRequest(endpoint, { reportId });
      if (isFire) {
        opLogLine(t('sensor.countdown.firedLog', { alertId: res?.alertId ?? '–' }), 'ok');
      } else {
        opLogLine(t('sensor.countdown.dismissedLog', { reportId }), 'info');
      }
    });
  }

  $('op-retry-demo').addEventListener('click', () => opWithBusy(t('operator.retryDemo'), async () => {
    // Scope to F01-A: JavaFleetManager enables & connects a clean simulation fleet with 1 silent device.
    $('op-floor').value = '1';
    $('op-zone').value = 'A';
    $('op-silent').checked = true;
    opUpdateZoneOptionLabels();
    const body = opPublishBody({
      floor: '1', zone: 'A', silent: true,
      category: 'FIRE_DRILL', priority: 'CRITICAL',
      title: t('operator.retryDemoTitle'),
      instruction: t('operator.retryDemoInstruction'),
    });
    opLogLine(t('operator.logRetryHint'), 'warn');
    const res = await opRequest('/api/publish', body);
    opRemember(res, body);
    const id = res?.alertId ?? opState.lastAlertId;
    opState.rcAlertId = id;
    opState.rcAlertState = 'ACTIVE';
    opState.rcIsAllClear = false;
    syncRollCallPolling();
    await opRefreshRollCall(id);
  }));

  $('op-cancel').addEventListener('click', () => opWithBusy(t('operator.cancel'), async () => {
    const alertId = $('op-alert-id').value.trim() || opState.lastAlertId;
    if (!alertId) throw new Error(t('operator.noAlertId'));
    stopRollCallPolling();
    const body = { alertId, reason: 'Operator cancel via dashboard' };
    opRemember(await opRequest('/api/cancel', body), body);
    opState.rcAlertId = alertId;
    opState.rcAlertState = 'CANCELLED';
    await opRefreshRollCall(alertId);
    stopRollCallPolling();
  }));

  function targetZone(detail) {
    setTab('operator');
    opLoadTemplates();
    const parsed = parseZoneCode(detail?.zoneCode);
    const floorNumber = Number.isFinite(detail?.floorNumber) ? detail.floorNumber : parsed?.floorNumber;
    const zoneLetter = detail?.zoneLetter || parsed?.zoneLetter;
    if (floorNumber >= 1 && floorNumber <= 10) $('op-floor').value = String(floorNumber);
    if (zoneLetter && ['A', 'B', 'C', 'D'].includes(zoneLetter)) $('op-zone').value = zoneLetter;
    opUpdateZoneOptionLabels();
    const zc = detail?.zoneCode || (floorNumber && zoneLetter ? `F${String(floorNumber).padStart(2, '0')}-${zoneLetter}` : '');
    const room = zoneLabelFor(zc, detail?.zoneLabel);
    opLogLine(t('operator.targetedFrom3d', { zone: zc || 'ALL', room: room ? ` (${room})` : '' }), 'ok');
    $('op-publish')?.focus();
  }

  function escalateFromSos(report) {
    setTab('operator');
    opLoadTemplates();
    if (report?.floorNumber) $('op-floor').value = String(report.floorNumber);
    const zc = String(report?.zoneCode ?? '');
    if (zc.includes('-')) $('op-zone').value = zc.split('-').pop();
    opUpdateZoneOptionLabels();
    const src = classifySosSource(report);
    $('op-priority').value = 'CRITICAL';
    $('op-category').value = src.suggestedCategory;
    const esc = buildSosEscalation(report, t);
    $('op-title').value = esc.title;
    $('op-instruction').value = esc.instruction;
    opState.lastAutoTitle = '';
    opState.lastAutoInstruction = '';
    opLogLine(esc.log, 'warn');
  }

  // --- admin bridge (overview / RBAC grants / audit) -----------------------------
  // Same localhost bridge and BRIDGE_BASE as the Operator tab. Only whitelisted
  // fields are rendered; password_hash / credential_hash / secrets are never
  // read into the DOM, even if the bridge returns them.

  const ADMIN_ENDPOINTS = {
    login: '/api/admin/login',
    logout: '/api/admin/logout',
    overview: '/api/admin/overview',
    users: '/api/admin/users',
    grants: '/api/admin/grants',
    devices: '/api/admin/devices',
    fleet: '/api/fleet/stats',
    audit: '/api/admin/audit',
    auditVerify: '/api/admin/audit/verify',
    offsiteConfig: '/api/admin/offsite/config',
    offsiteTest: '/api/admin/offsite/test',
    approve: '/api/admin/grants/approve',
    revoke: '/api/admin/grants/revoke',
    createUser: '/api/admin/users/create',
    updateUserRole: '/api/admin/users/role',
    resetUserPassword: '/api/admin/users/reset-password',
    enroll: '/api/admin/devices/enroll',
    rotateDeviceSecret: '/api/admin/devices/rotate-secret',
    deviceHwTest: '/api/admin/devices/hw-test',
    dbReset: '/api/admin/db/reset',
    toggleDevice: '/api/admin/devices/toggle',
    toggleUser: '/api/admin/users/toggle',
  };
  const ADMIN_SENSITIVE_RE = /(pass(word|hash)?|secret|credential|token|authorization)/i;
  const adminState = {
    loaded: false, busy: false, token: null, formSeeded: false,
    overview: null, fleet: null, users: [], grants: [], devices: [], devicesTotal: 0, devicesTruncated: false,
    audit: [], auditTotal: 0, auditPreset: 'all',
    auditSeverityCounts: { CRITICAL: 0, EMERGENCY: 0, WARNING: 0, INFO: 0 },
    auditVerify: null,
    offsiteConfig: null, offsiteDispatches: [], offsiteTestResult: null, offsiteFeedback: null,
    status: { key: 'admin.idle', kind: '', vars: undefined },
  };
  let adminDevicesSearchTimer = null;
  let adminDevicesSearchPending = false;
  let adminAuditSearchTimer = null;
  let adminAuditSearchPending = false;

  function renderAdminSession() {
    const logoutBtn = $('admin-logout');
    if (logoutBtn) logoutBtn.disabled = adminState.busy || !adminClient.hasToken();
  }

  function clearAdminViewForSignOut() {
    closeAllModals();
    if (adminDevicesSearchTimer !== null) {
      clearTimeout(adminDevicesSearchTimer);
      adminDevicesSearchTimer = null;
    }
    adminDevicesSearchPending = false;
    if (adminAuditSearchTimer !== null) {
      clearTimeout(adminAuditSearchTimer);
      adminAuditSearchTimer = null;
    }
    adminAuditSearchPending = false;
    for (const id of ['offsite-tg-token', 'offsite-smtp-pass', 'offsite-wh-secret']) {
      const el = $(id);
      if (el) el.value = '';
    }
    resetAdminStateForAccountChange(adminState);
    const secret = $('admin-enroll-secret');
    if (secret) {
      secret.textContent = '';
      secret.hidden = true;
    }
    adminSetStatus('admin.signedOut', '');
    renderAdmin();
  }

  function adminSetStatus(key, kind = '', vars) {
    adminState.status = { key, kind, vars };
    const el = $('admin-status');
    if (!el) return;
    el.textContent = t(key, vars);
    el.className = `pill${kind ? ` admin-status-${kind}` : ''}`;
  }

  function adminButtonsDisabled(disabled) {
    for (const id of [
      'admin-overview-refresh',
      'admin-grants-refresh',
      'admin-devices-refresh',
      'admin-audit-refresh',
      'admin-audit-verify',
      'admin-audit-export-csv',
      'admin-audit-reset',
      'admin-offsite-refresh',
      'offsite-save',
      'offsite-rotate-key',
      'offsite-test',
      'admin-open-create-user',
      'admin-open-grant',
      'admin-open-enroll-device',
      'admin-open-db-reset',
      'admin-grant-submit',
      'admin-enroll-submit',
      'admin-cu-submit',
      'admin-ur-submit',
      'admin-up-submit',
      'admin-dr-submit',
    ]) {
      const el = $(id);
      if (el) el.disabled = disabled;
    }
    const logoutBtn = $('admin-logout');
    if (logoutBtn) logoutBtn.disabled = disabled || !adminClient.hasToken();
  }

  /** First non-empty value for any of `keys`, including one nested level. */
  function adminPick(obj, keys) {
    if (!obj || typeof obj !== 'object') return undefined;
    for (const key of keys) {
      if (obj[key] !== undefined && obj[key] !== null) return obj[key];
    }
    for (const value of Object.values(obj)) {
      if (value && typeof value === 'object' && !Array.isArray(value)) {
        const found = adminPick(value, keys);
        if (found !== undefined) return found;
      }
    }
    return undefined;
  }

  function adminRows(data, keys) {
    if (Array.isArray(data)) return data;
    if (!data || typeof data !== 'object') return [];
    for (const key of keys) if (Array.isArray(data[key])) return data[key];
    for (const value of Object.values(data)) {
      if (value && typeof value === 'object' && !Array.isArray(value)) {
        for (const key of keys) if (Array.isArray(value[key])) return value[key];
      }
    }
    return [];
  }

  function adminNum(value) {
    if (Array.isArray(value)) return String(value.length);
    return value == null || value === '' ? '–' : String(value);
  }

  function adminText(value) {
    if (value == null || value === '') return '–';
    if (Array.isArray(value)) return value.map(adminText).join(', ');
    if (typeof value === 'object') {
      return Object.entries(value)
        .filter(([key]) => !ADMIN_SENSITIVE_RE.test(key))
        .map(([, item]) => adminText(item))
        .join(' / ');
    }
    return String(value);
  }

  function adminBool(value) {
    const v = String(value).toLowerCase();
    if (value === true || value === 1 || v === 'true' || v === '1') return t('admin.yes');
    if (value === false || value === 0 || v === 'false' || v === '0') return t('admin.no');
    return adminText(value);
  }

  function adminEmptyRow(tbody, cols, message) {
    const tr = document.createElement('tr');
    const td = document.createElement('td');
    td.colSpan = cols;
    td.className = 'hint';
    td.textContent = message;
    tr.append(td);
    tbody.replaceChildren(tr);
  }

  function adminOverview(data) {
    const counts = data && !Array.isArray(data) ? (data.counts ?? data.counters ?? data) : {};
    return {
      users: adminNum(adminPick(counts, ['users', 'userCount', 'totalUsers'])),
      grants: adminNum(adminPick(counts, ['grants', 'grantCount', 'totalGrants', 'roleGrants'])),
      audit: adminNum(adminPick(counts, ['audit', 'auditCount', 'auditEvents', 'totalAudit'])),
      alerts: adminNum(adminPick(counts, ['alerts', 'alertCount', 'totalAlerts', 'activeAlerts'])),
      fleet: adminPick(data, ['fleet', 'fleetStats', 'fleet_stats', 'devices']),
    };
  }

  function adminFleetLine(fleet) {
    if (!fleet) return t('admin.overview.fleetNone');
    const count = adminPick(fleet, ['deviceCount', 'deviceTotal', 'count', 'total', 'fleetSize', 'devices']);
    const online = adminPick(fleet, ['online', 'onlineCount', 'connected']);
    const silent = adminPick(fleet, ['silent', 'silentCount', 'silentDevices']);
    return t('admin.overview.fleet', { count: adminNum(count) }) +
      (online != null ? t('admin.overview.fleetOnline', { count: adminNum(online) }) : '') +
      (silent != null ? t('admin.overview.fleetSilent', { count: adminNum(silent) }) : '');
  }

  function adminRenderUsers() {
    const tbody = $('admin-users-table').querySelector('tbody');
    const rows = adminState.users;
    tbody.replaceChildren(
      ...rows.map((u) => {
        const tr = document.createElement('tr');
        const uname = adminText(adminPick(u, ['username', 'name']));
        const role = adminText(adminPick(u, ['role', 'authority']));
        const enabled = u.enabled === true || u.enabled === 1;
        for (const value of [
          uname,
          role,
          adminBool(u.enabled),
          adminText(adminPick(u, ['created_at', 'createdAt'])),
        ]) {
          const td = document.createElement('td');
          td.textContent = value;
          tr.append(td);
        }
        const act = document.createElement('td');
        act.className = 'admin-actions-cell';
        const roleBtn = document.createElement('button');
        roleBtn.type = 'button';
        roleBtn.className = 'admin-row-btn';
        roleBtn.textContent = t('admin.user.roleBtn');
        roleBtn.dataset.userRole = uname;
        roleBtn.dataset.currentRole = role;

        const resetBtn = document.createElement('button');
        resetBtn.type = 'button';
        resetBtn.className = 'admin-row-btn';
        resetBtn.textContent = t('admin.user.resetBtn');
        resetBtn.dataset.userReset = uname;

        const toggleBtn = document.createElement('button');
        toggleBtn.type = 'button';
        toggleBtn.className = 'admin-row-btn';
        toggleBtn.textContent = enabled ? t('admin.toggle.disable') : t('admin.toggle.enable');
        toggleBtn.dataset.userToggle = uname;
        toggleBtn.dataset.nextEnabled = enabled ? '0' : '1';
        act.append(roleBtn, resetBtn, toggleBtn);
        tr.append(act);
        return tr;
      }),
    );
    if (!rows.length) adminEmptyRow(tbody, 5, t('admin.grants.noUsers'));
  }

  function adminRenderDevices() {
    const tbody = $('admin-devices-table')?.querySelector('tbody');
    if (!tbody) return;
    const rows = adminState.devices;
    const summary = formatAdminDevicesSummary({
      returnedCount: rows.length,
      totalCount: adminState.devicesTotal,
      truncated: adminState.devicesTruncated,
    }, t);
    const cnt = $('admin-devices-count');
    if (cnt) {
      cnt.textContent = summary.total > summary.shown
        ? `${summary.shown} / ${summary.total}`
        : String(summary.shown);
    }
    const summaryEl = $('admin-devices-summary');
    if (summaryEl) {
      const hasData = adminState.loaded || rows.length > 0 || adminState.devicesTotal > 0;
      summaryEl.hidden = !hasData;
      summaryEl.textContent = hasData ? summary.text : '';
      summaryEl.classList.toggle('admin-devices-truncated', hasData && summary.isTruncated);
    }
    tbody.replaceChildren(
      ...rows.map((d) => {
        const tr = document.createElement('tr');
        const enabled = d.enabled === true || d.enabled === 1;
        for (const value of [
          adminText(d.deviceCode),
          formatRoomColumn(d),
          adminBool(d.enabled),
          t(d.online ? 'sev.online' : 'sev.offline'),
        ]) {
          const td = document.createElement('td');
          td.textContent = value;
          tr.append(td);
        }
        const act = document.createElement('td');
        act.className = 'admin-actions-cell';
        const hwBtn = document.createElement('button');
        hwBtn.type = 'button';
        hwBtn.className = 'admin-row-btn';
        hwBtn.textContent = t('admin.hwtest.rowBtn');
        hwBtn.dataset.deviceHwtest = d.deviceCode;
        hwBtn.disabled = !d.online;
        if (!d.online) hwBtn.title = t('admin.hwtest.offlineTitle');

        const rotateBtn = document.createElement('button');
        rotateBtn.type = 'button';
        rotateBtn.className = 'admin-row-btn';
        rotateBtn.textContent = t('admin.devices.rotateBtn');
        rotateBtn.dataset.deviceRotate = d.deviceCode;

        const toggleBtn = document.createElement('button');
        toggleBtn.type = 'button';
        toggleBtn.className = 'admin-row-btn';
        toggleBtn.textContent = enabled ? t('admin.toggle.disable') : t('admin.toggle.enable');
        toggleBtn.dataset.deviceToggle = d.deviceCode;
        toggleBtn.dataset.nextEnabled = enabled ? '0' : '1';
        act.append(hwBtn, rotateBtn, toggleBtn);
        tr.append(act);
        return tr;
      }),
    );
    if (!rows.length) adminEmptyRow(tbody, 5, t('admin.devices.empty'));
  }

  function adminRenderFloorOptions() {
    const floors = opState.floors;
    const fillFloorSelect = (selId, includeAll) => {
      const sel = $(selId);
      if (!sel) return;
      const prev = sel.value;
      const opts = [];
      if (includeAll) {
        const allOpt = document.createElement('option');
        allOpt.value = '';
        allOpt.textContent = t('admin.grants.allFloors');
        opts.push(allOpt);
      }
      for (let n = 1; n <= 10; n++) {
        const opt = document.createElement('option');
        opt.value = String(n);
        const match = floors.find((f) => Number(f?.floorNumber) === n);
        const fid = match?.floorId ?? match?.id;
        if (fid) opt.dataset.floorId = String(fid);
        const extra = match?.name && !String(match.name).includes(String(n)) ? ` · ${match.name}` : '';
        opt.textContent = `${t('hud.floorN', { n })}${extra}`;
        opts.push(opt);
      }
      sel.replaceChildren(...opts);
      if ([...sel.options].some((o) => o.value === prev)) sel.value = prev;
    };
    fillFloorSelect('admin-grant-floor', true);
    fillFloorSelect('admin-cu-floor', false);
    fillFloorSelect('admin-ur-floor', false);
  }

  function adminFloorDisplay(g, floorId) {
    const fn = g.floorNumber ?? g.floor_number;
    if (Number.isInteger(Number(fn)) && Number(fn) > 0) return t('hud.floorN', { n: Number(fn) });
    if (floorId == null || floorId === '') return t('admin.grants.allFloors');
    const match = opState.floors.find((f) => (f?.floorId ?? f?.id) === floorId);
    if (match && Number.isFinite(Number(match.floorNumber))) return t('hud.floorN', { n: Number(match.floorNumber) });
    return adminText(floorId);
  }

  function adminRenderGrants() {
    const tbody = $('admin-grants-table').querySelector('tbody');
    const usersById = new Map(adminState.users.map((u) => [u.id ?? u.user_id, u.username]));
    const rows = adminState.grants;
    // Seed buildingId once (preserve user edits); floor uses dropdown values ("" or "1".."10").
    if (!adminState.formSeeded) {
      const buildingInput = $('admin-grant-building');
      const rawBuilding = rows.length ? adminPick(rows[0], ['building_id', 'buildingId']) : buildingId;
      if (buildingInput && !buildingInput.value.trim() && rawBuilding != null && rawBuilding !== '') {
        buildingInput.value = adminText(rawBuilding);
      }
      if (rows.length || buildingId) adminState.formSeeded = true;
    }
    tbody.replaceChildren(
      ...rows.map((g) => {
        const tr = document.createElement('tr');
        const username = adminText(adminPick(g, ['username', 'userName']) ?? usersById.get(g.user_id ?? g.userId));
        const bId = adminPick(g, ['building_id', 'buildingId']);
        const floorId = adminPick(g, ['floor_id', 'floorId']);
        const floorNumber = adminPick(g, ['floor_number', 'floorNumber']);
        const scope = adminPick(g, ['scope']) ?? 'PUBLISH';
        for (const value of [username, adminText(bId), adminFloorDisplay(g, floorId), adminText(scope), adminText(adminPick(g, ['granted_at', 'grantedAt']))]) {
          const td = document.createElement('td');
          td.textContent = value;
          tr.append(td);
        }
        const actions = document.createElement('td');
        const approve = document.createElement('button');
        approve.type = 'button';
        approve.className = 'admin-row-btn';
        approve.textContent = t('admin.grants.approve');
        approve.dataset.adminAction = 'approve';
        approve.dataset.username = username === '–' ? '' : username;
        const ownerId = adminPick(g, ['user_id', 'userId']);
        approve.dataset.userId = ownerId == null ? '' : adminText(ownerId);
        approve.dataset.grantId = (g.grantId ?? g.id) == null ? '' : adminText(g.grantId ?? g.id);
        approve.dataset.buildingId = bId == null ? '' : adminText(bId);
        approve.dataset.floorId = floorId == null ? '' : adminText(floorId);
        approve.dataset.floorNumber = floorNumber == null ? '' : String(floorNumber);
        approve.dataset.scope = adminText(scope);
        const revoke = approve.cloneNode(false);
        revoke.textContent = t('admin.grants.revoke');
        revoke.dataset.adminAction = 'revoke';
        actions.append(approve, revoke);
        tr.append(actions);
        return tr;
      }),
    );
    if (!rows.length) adminEmptyRow(tbody, 6, t('admin.grants.noGrants'));
  }

  function adminAuditLimit() {
    const raw = Number($('admin-audit-limit')?.value);
    return Number.isFinite(raw) ? Math.max(1, Math.min(500, Math.trunc(raw))) : 50;
  }

  function adminCurrentAuditFilters() {
    return {
      limit: adminAuditLimit(),
      action: $('admin-audit-action')?.value ?? 'ALL',
      outcome: $('admin-audit-outcome')?.value ?? 'ALL',
      query: $('admin-audit-search')?.value ?? '',
      excludeDuplicates: Boolean($('admin-audit-exclude-dups')?.checked),
      preset: adminState.auditPreset || 'all',
      customFrom: $('admin-audit-from')?.value ?? '',
      customTo: $('admin-audit-to')?.value ?? '',
      incidentType: $('admin-audit-incident-type')?.value ?? 'ALL',
      severity: $('admin-audit-severity')?.value ?? 'ALL',
      floorNumber: $('admin-audit-floor')?.value ?? 'ALL',
    };
  }

  function adminSyncAuditPresetUi() {
    const preset = adminState.auditPreset || 'all';
    document.querySelectorAll('#admin-audit-presets [data-audit-preset]').forEach((btn) => {
      const active = btn.dataset.auditPreset === preset;
      btn.classList.toggle('active', active);
      btn.setAttribute('aria-pressed', String(active));
    });
    const customWrap = $('admin-audit-custom-dates');
    if (customWrap) customWrap.hidden = preset !== 'custom';
  }

  function adminAuditIncidentLabel(code) {
    const norm = String(code ?? '').trim().toUpperCase();
    if (!norm) return '–';
    const key = `admin.audit.incident.${norm}`;
    const label = t(key);
    return label === key ? norm : label;
  }

  function adminRenderAudit() {
    const tbody = $('admin-audit-table')?.querySelector('tbody');
    if (!tbody) return;
    adminSyncAuditPresetUi();

    const rows = Array.isArray(adminState.audit) ? adminState.audit : [];
    const counts = adminState.auditSeverityCounts || { CRITICAL: 0, EMERGENCY: 0, WARNING: 0, INFO: 0 };
    const selectedSev = $('admin-audit-severity')?.value ?? 'ALL';

    for (const [sev, id] of [
      ['CRITICAL', 'admin-audit-cnt-critical'],
      ['EMERGENCY', 'admin-audit-cnt-emergency'],
      ['WARNING', 'admin-audit-cnt-warning'],
      ['INFO', 'admin-audit-cnt-info'],
    ]) {
      const el = $(id);
      if (el) el.textContent = String(counts[sev] ?? 0);
      const chip = document.querySelector(`#admin-audit-sev-chips [data-audit-sev-chip="${sev}"]`);
      if (chip) {
        const active = selectedSev === sev;
        chip.classList.toggle('active', active);
        chip.setAttribute('aria-pressed', String(active));
      }
    }

    tbody.replaceChildren(
      ...rows.map((row) => {
        const tr = document.createElement('tr');
        const result = String(adminPick(row, ['outcome', 'result']) ?? '').toUpperCase();
        const sev = String(adminPick(row, ['severity']) ?? 'INFO').toUpperCase();
        const inc = String(adminPick(row, ['incidentType', 'incident_type']) ?? '').toUpperCase();
        if (/DENIED|FORBIDDEN|CONFLICT|FAILED|FAIL|ERROR|REJECT/.test(result)) tr.className = 'admin-audit-bad';

        const tdTime = document.createElement('td');
        tdTime.textContent = adminText(adminPick(row, ['occurred_at', 'occurredAt', 'ts']));

        const tdSev = document.createElement('td');
        const sevBadge = document.createElement('span');
        sevBadge.className = `audit-badge audit-sev-${sev.toLowerCase()}`;
        sevBadge.textContent = sev;
        tdSev.append(sevBadge);

        const tdInc = document.createElement('td');
        const incBadge = document.createElement('span');
        incBadge.className = `audit-badge audit-inc-${(inc || 'other').toLowerCase()}`;
        incBadge.textContent = adminAuditIncidentLabel(inc);
        tdInc.append(incBadge);

        const tdActor = document.createElement('td');
        tdActor.textContent = adminText(adminPick(row, ['actor', 'actor_id', 'actorId']));

        const tdAction = document.createElement('td');
        tdAction.textContent = adminText(adminPick(row, ['action']));

        const tdScope = document.createElement('td');
        tdScope.textContent = adminText(adminPick(row, ['scope']));

        const tdOutcome = document.createElement('td');
        const outBadge = document.createElement('span');
        const outTone = result === 'OK' || result === 'SENT'
          ? 'ok'
          : /PARTIAL|TIMEOUT|ARMED|SUSPECT|DUPLICATE/.test(result)
            ? 'warn'
            : /DENIED|FORBIDDEN|FAILED|CONFLICT|ERROR|REJECT|DISCONNECTED/.test(result)
              ? 'bad'
              : 'muted';
        outBadge.className = `audit-badge audit-out-${outTone}`;
        outBadge.textContent = adminText(adminPick(row, ['outcome', 'result']));
        tdOutcome.append(outBadge);

        const tdDetail = document.createElement('td');
        tdDetail.className = 'audit-detail-cell';
        const detailText = adminText(adminPick(row, ['detail']));
        tdDetail.textContent = detailText;
        if (detailText !== '–') tdDetail.title = detailText;

        tr.append(tdTime, tdSev, tdInc, tdActor, tdAction, tdScope, tdOutcome, tdDetail);
        return tr;
      }),
    );
    if (!rows.length) adminEmptyRow(tbody, 8, t('admin.audit.empty'));
    const total = Number.isFinite(Number(adminState.auditTotal)) && adminState.auditTotal > rows.length
      ? adminState.auditTotal
      : rows.length;
    $('admin-audit-count').textContent = total > rows.length
      ? t('admin.audit.countOfTotal', { shown: rows.length, total })
      : t('admin.audit.count', { count: rows.length });
  }

  function adminPopulateOffsiteForm(cfg) {
    if (!cfg || typeof cfg !== 'object') return;
    if ($('offsite-enabled')) $('offsite-enabled').checked = Boolean(cfg.enabled);
    if ($('offsite-min-priority') && cfg.minPriority) $('offsite-min-priority').value = cfg.minPriority;
    if ($('offsite-wan-url')) $('offsite-wan-url').value = cfg.wanPublicUrl || '';
    if ($('offsite-inc-sos')) $('offsite-inc-sos').checked = cfg.includeSos !== false;
    if ($('offsite-inc-facility')) $('offsite-inc-facility').checked = cfg.includeFacility !== false;
    if ($('offsite-inc-clear')) $('offsite-inc-clear').checked = cfg.includeCancelAndAllClear !== false;
    if ($('offsite-allow-drill')) $('offsite-allow-drill').checked = cfg.allowInDrill !== false;

    const relay = cfg.relay || {};
    if ($('offsite-relay-enabled')) $('offsite-relay-enabled').checked = Boolean(relay.enabled);
    if ($('offsite-relay-url')) $('offsite-relay-url').value = relay.baseUrl || 'https://ntfy.sh';
    if ($('offsite-relay-topic')) $('offsite-relay-topic').value = relay.topic || '';
    if ($('offsite-relay-audience') && relay.audience) $('offsite-relay-audience').value = relay.audience;

    const tg = cfg.telegram || {};
    if ($('offsite-tg-enabled')) $('offsite-tg-enabled').checked = Boolean(tg.enabled);
    if ($('offsite-tg-token')) $('offsite-tg-token').value = '';
    if ($('offsite-tg-clear-token')) $('offsite-tg-clear-token').checked = false;
    if ($('offsite-tg-chats')) $('offsite-tg-chats').value = Array.isArray(tg.chatIds) ? tg.chatIds.join(', ') : '';

    const smtp = cfg.smtp || {};
    if ($('offsite-smtp-enabled')) $('offsite-smtp-enabled').checked = Boolean(smtp.enabled);
    if ($('offsite-smtp-host')) $('offsite-smtp-host').value = smtp.host || '';
    if ($('offsite-smtp-port')) $('offsite-smtp-port').value = String(smtp.port || 587);
    if ($('offsite-smtp-starttls')) $('offsite-smtp-starttls').checked = smtp.startTls !== false;
    if ($('offsite-smtp-user')) $('offsite-smtp-user').value = smtp.username || '';
    if ($('offsite-smtp-pass')) $('offsite-smtp-pass').value = '';
    if ($('offsite-smtp-clear-pass')) $('offsite-smtp-clear-pass').checked = false;
    if ($('offsite-smtp-from')) $('offsite-smtp-from').value = smtp.from || '';
    if ($('offsite-smtp-recipients')) $('offsite-smtp-recipients').value = Array.isArray(smtp.recipients) ? smtp.recipients.join(', ') : '';

    const wh = cfg.webhook || {};
    if ($('offsite-wh-enabled')) $('offsite-wh-enabled').checked = Boolean(wh.enabled);
    if ($('offsite-wh-url')) $('offsite-wh-url').value = wh.url || '';
    if ($('offsite-wh-secret')) $('offsite-wh-secret').value = '';
    if ($('offsite-wh-clear-secret')) $('offsite-wh-clear-secret').checked = false;
  }

  function adminReadOffsiteForm() {
    return {
      enabled: Boolean($('offsite-enabled')?.checked),
      minPriority: $('offsite-min-priority')?.value ?? 'INFO',
      wanPublicUrl: $('offsite-wan-url')?.value ?? '',
      includeSos: Boolean($('offsite-inc-sos')?.checked),
      includeFacility: Boolean($('offsite-inc-facility')?.checked),
      includeCancelAndAllClear: Boolean($('offsite-inc-clear')?.checked),
      allowInDrill: Boolean($('offsite-allow-drill')?.checked),
      relay: {
        enabled: Boolean($('offsite-relay-enabled')?.checked),
        baseUrl: $('offsite-relay-url')?.value ?? '',
        topic: $('offsite-relay-topic')?.value ?? '',
        audience: $('offsite-relay-audience')?.value ?? 'ALL',
      },
      telegram: {
        enabled: Boolean($('offsite-tg-enabled')?.checked),
        botToken: $('offsite-tg-token')?.value ?? '',
        chatIds: $('offsite-tg-chats')?.value ?? '',
      },
      smtp: {
        enabled: Boolean($('offsite-smtp-enabled')?.checked),
        host: $('offsite-smtp-host')?.value ?? '',
        port: $('offsite-smtp-port')?.value ?? '587',
        startTls: Boolean($('offsite-smtp-starttls')?.checked),
        username: $('offsite-smtp-user')?.value ?? '',
        password: $('offsite-smtp-pass')?.value ?? '',
        from: $('offsite-smtp-from')?.value ?? '',
        recipients: $('offsite-smtp-recipients')?.value ?? '',
      },
      webhook: {
        enabled: Boolean($('offsite-wh-enabled')?.checked),
        url: $('offsite-wh-url')?.value ?? '',
        secret: $('offsite-wh-secret')?.value ?? '',
      },
      clearTelegramToken: Boolean($('offsite-tg-clear-token')?.checked),
      clearSmtpPassword: Boolean($('offsite-smtp-clear-pass')?.checked),
      clearWebhookSecret: Boolean($('offsite-wh-clear-secret')?.checked),
    };
  }

  function adminRenderOffsite() {
    const cfg = adminState.offsiteConfig;
    const statusPill = $('admin-offsite-status-pill');
    const badgesBox = $('admin-offsite-channel-badges');

    const channelsMeta = [
      { key: 'relay', labelKey: 'admin.offsite.badge.relay', on: Boolean(cfg?.relay?.enabled), configured: Boolean(cfg?.relay?.keyConfigured) },
      { key: 'telegram', labelKey: 'admin.offsite.badge.telegram', on: Boolean(cfg?.telegram?.enabled), configured: Boolean(cfg?.telegram?.botTokenConfigured) },
      { key: 'smtp', labelKey: 'admin.offsite.badge.smtp', on: Boolean(cfg?.smtp?.enabled), configured: Boolean(cfg?.smtp?.host) },
      { key: 'webhook', labelKey: 'admin.offsite.badge.webhook', on: Boolean(cfg?.webhook?.enabled), configured: Boolean(cfg?.webhook?.url) },
    ];
    const activeChannels = channelsMeta.filter((c) => c.on).length;

    if (statusPill) {
      const masterOn = Boolean(cfg?.enabled);
      statusPill.textContent = masterOn
        ? t('admin.offsite.statusOn', { count: activeChannels })
        : t('admin.offsite.statusOff');
      statusPill.className = `pill ${masterOn ? 'admin-status-ok' : ''}`;
    }

    if (badgesBox) {
      badgesBox.replaceChildren(
        ...channelsMeta.map((c) => {
          const span = document.createElement('span');
          const active = Boolean(cfg?.enabled) && c.on;
          span.className = `offsite-ch-pill ${active ? 'is-on' : c.on ? 'is-armed' : 'is-off'}`;
          span.textContent = `${t(c.labelKey)}: ${c.on ? t('common.active') : t('common.idle')}`;
          return span;
        }),
      );
    }

    const relayKeyEl = $('offsite-relay-key-status');
    if (relayKeyEl) {
      relayKeyEl.textContent = cfg?.relay?.keyConfigured
        ? t('admin.offsite.relay.keyConfigured', { preview: cfg.relay.keyPreview || '***' })
        : t('admin.offsite.relay.keyNotConfigured');
    }
    const tgSt = $('offsite-tg-token-status');
    if (tgSt) {
      tgSt.textContent = cfg?.telegram?.botTokenConfigured
        ? t('admin.offsite.secretSet', { preview: cfg.telegram.botTokenPreview ? ` (${cfg.telegram.botTokenPreview})` : '' })
        : t('admin.offsite.secretUnset');
    }
    const smtpSt = $('offsite-smtp-pass-status');
    if (smtpSt) {
      smtpSt.textContent = cfg?.smtp?.passwordConfigured
        ? t('admin.offsite.secretSet', { preview: '' })
        : t('admin.offsite.secretUnset');
    }
    const whSt = $('offsite-wh-secret-status');
    if (whSt) {
      whSt.textContent = cfg?.webhook?.secretConfigured
        ? t('admin.offsite.secretSet', { preview: '' })
        : t('admin.offsite.secretUnset');
    }

    const fb = $('admin-offsite-feedback');
    if (fb) {
      if (!adminState.offsiteFeedback) {
        fb.hidden = true;
        fb.textContent = '';
      } else {
        fb.hidden = false;
        fb.className = `audit-verify-banner ${adminState.offsiteFeedback.kind === 'error' ? 'audit-verify-bad' : 'audit-verify-ok'}`;
        fb.textContent = t(adminState.offsiteFeedback.key, adminState.offsiteFeedback.vars);
      }
    }

    const testBox = $('admin-offsite-test-results');
    if (testBox) {
      const tr = adminState.offsiteTestResult;
      if (!tr) {
        testBox.hidden = true;
        testBox.replaceChildren();
      } else {
        testBox.hidden = false;
        const overall = String(tr.overall || 'NO_CHANNELS').toUpperCase();
        const head = document.createElement('div');
        head.className = 'offsite-test-head';
        const pill = document.createElement('span');
        const tone = overall === 'OK' ? 'ok' : overall === 'PARTIAL' ? 'warn' : overall === 'FAILED' ? 'bad' : 'muted';
        pill.className = `audit-badge audit-out-${tone}`;
        pill.textContent = t('admin.offsite.testOverall', { overall });
        head.append(pill);

        const list = document.createElement('div');
        list.className = 'offsite-test-list';
        for (const item of Array.isArray(tr.results) ? tr.results : []) {
          const row = document.createElement('div');
          row.className = 'offsite-test-row';
          const st = String(item.status || 'SKIPPED').toUpperCase();
          const stTone = st === 'OK' ? 'ok' : st === 'FAILED' ? 'bad' : 'muted';
          const b = document.createElement('span');
          b.className = `audit-badge audit-out-${stTone}`;
          b.textContent = st;
          const ch = document.createElement('strong');
          ch.textContent = String(item.channel || '–');
          const lat = document.createElement('span');
          lat.className = 'hint';
          lat.textContent = Number.isFinite(Number(item.latencyMs)) ? `${item.latencyMs} ms` : '';
          const det = document.createElement('span');
          det.className = 'offsite-test-detail';
          det.textContent = String(item.detail || '');
          row.append(b, ch, lat, det);
          list.append(row);
        }
        testBox.replaceChildren(head, list);
      }
    }

    const tbody = $('admin-offsite-dispatches-table')?.querySelector('tbody');
    if (tbody) {
      const dispatches = Array.isArray(adminState.offsiteDispatches) ? adminState.offsiteDispatches : [];
      if (!dispatches.length) {
        adminEmptyRow(tbody, 6, t('admin.offsite.recentEmpty'));
      } else {
        tbody.replaceChildren(
          ...dispatches.map((d) => {
            const tr = document.createElement('tr');
            const out = String(d.outcome || '').toUpperCase();
            const outTone = out === 'OK' ? 'ok' : out === 'PARTIAL' ? 'warn' : out === 'FAILED' ? 'bad' : 'muted';
            const prio = String(d.priority || 'INFO').toUpperCase();
            const chObj = d.channels && typeof d.channels === 'object' ? d.channels : {};
            const chSummary = Object.entries(chObj)
              .map(([k, v]) => `${k}:${v}`)
              .join(' · ') || '–';

            const tdTime = document.createElement('td');
            tdTime.textContent = adminText(d.occurredAt);
            const tdEvt = document.createElement('td');
            tdEvt.textContent = [d.eventKind, d.category].filter(Boolean).join(' · ') || '–';
            const tdPrio = document.createElement('td');
            const pBadge = document.createElement('span');
            pBadge.className = `audit-badge audit-sev-${prio.toLowerCase()}`;
            pBadge.textContent = prio;
            tdPrio.append(pBadge);
            const tdCh = document.createElement('td');
            tdCh.textContent = chSummary;
            const tdOut = document.createElement('td');
            const oBadge = document.createElement('span');
            oBadge.className = `audit-badge audit-out-${outTone}`;
            oBadge.textContent = out || '–';
            tdOut.append(oBadge);
            const tdLat = document.createElement('td');
            tdLat.textContent = Number.isFinite(Number(d.latencyMs)) ? `${d.latencyMs} ms` : '–';
            tr.append(tdTime, tdEvt, tdPrio, tdCh, tdOut, tdLat);
            return tr;
          }),
        );
      }
    }
  }

  function adminRenderAuditVerify() {
    const box = $('admin-audit-verify-result');
    if (!box) return;
    const fmt = formatAuditChainStatus(adminState.auditVerify, t);
    if (fmt.status === 'unknown') {
      box.hidden = true;
      box.textContent = '';
      box.title = '';
      box.className = 'audit-verify-banner';
      return;
    }
    box.className = `audit-verify-banner ${fmt.kind === 'ok' ? 'audit-verify-ok' : 'audit-verify-bad'}`;
    box.textContent = fmt.text;
    box.title = fmt.fullHead || '';
    box.hidden = false;
  }

  function renderAdmin() {
    const bridge = $('admin-bridge');
    if (bridge) bridge.textContent = t('admin.bridge', { bridge: BRIDGE_BASE });
    adminSetStatus(adminState.status.key, adminState.status.kind, adminState.status.vars);
    renderHealthPills();
    const ov = adminOverview(adminState.overview);
    $('admin-count-users').textContent = ov.users;
    $('admin-count-grants').textContent = ov.grants;
    $('admin-count-audit').textContent = ov.audit;
    $('admin-count-alerts').textContent = ov.alerts;
    $('admin-overview-fleet').textContent = adminFleetLine(adminState.fleet ?? ov.fleet);
    $('admin-grants-count').textContent = t('admin.grants.count', {
      users: adminState.users.length, grants: adminState.grants.length,
    });
    adminRenderUsers();
    adminRenderGrants();
    adminRenderDevices();
    adminRenderAudit();
    adminRenderAuditVerify();
    adminRenderOffsite();
    renderAdminSession();
  }

  // Shared single-flight admin login + max-1 retry on HTTP 401 (V-P1-7).
  const adminClient = createAdminSessionClient({
    fetchFn: opFetch,
    getCredentials: opAuth,
    loginPath: ADMIN_ENDPOINTS.login,
    logoutPath: ADMIN_ENDPOINTS.logout,
    onSessionChange: () => {
      renderAdminSession();
      renderOperatorSession();
    },
  });

  // A changed operator account must revoke the previous operator/admin sessions cleanly.
  for (const id of ['op-user', 'op-pass']) {
    const el = $(id);
    if (el) el.addEventListener('input', () => {
      stopRollCallPolling();
      opRcSetFeedback(null);
      operatorClient.logout();
      adminClient.logout();
      clearAdminViewForSignOut();
      renderOperatorSession();
    });
  }

  async function adminFetch(path, body, retry = true) {
    try {
      const res = await adminClient.request(path, body, retry);
      adminState.token = adminClient.getToken();
      return res;
    } catch (err) {
      adminState.token = adminClient.getToken();
      const cls = classifyBridgeError(err);
      if (cls.kind === 'offline') {
        const wrapped = new Error(t('admin.bridgeOffline', { bridge: BRIDGE_BASE }));
        wrapped.i18nKey = 'admin.bridgeOffline';
        wrapped.i18nVars = { bridge: BRIDGE_BASE };
        throw wrapped;
      }
      if (cls.kind === 'timeout') {
        const wrapped = new Error(t('admin.timeout', { path }));
        wrapped.i18nKey = 'admin.timeout';
        wrapped.i18nVars = { path };
        throw wrapped;
      }
      if (cls.kind === 'http') {
        if (cls.status === 429 && cls.retryAfterSeconds > 0) {
          const wrapped = new Error(t('admin.rateLimited', { seconds: cls.retryAfterSeconds }));
          wrapped.i18nKey = 'admin.rateLimited';
          wrapped.i18nVars = { seconds: cls.retryAfterSeconds };
          throw wrapped;
        }
        if (cls.status === 401 || cls.status === 403) {
          const msg = cls.detail || cls.message;
          const wrapped = new Error(t('admin.authFailed', { status: cls.status, message: msg }));
          wrapped.i18nKey = 'admin.authFailed';
          wrapped.i18nVars = { status: cls.status, message: msg };
          throw wrapped;
        }
        const msg = cls.detail || cls.message;
        const wrapped = new Error(t('admin.httpError', { status: cls.status, path, message: msg }));
        wrapped.i18nKey = 'admin.httpError';
        wrapped.i18nVars = { status: cls.status, path, message: msg };
        if (err?.data !== undefined) wrapped.data = err.data;
        throw wrapped;
      }
      const message = cls.message || String(err);
      const wrapped = new Error(t('admin.errorCall', { path, message }));
      wrapped.i18nKey = 'admin.errorCall';
      wrapped.i18nVars = { path, message };
      if (err?.data !== undefined) wrapped.data = err.data;
      throw wrapped;
    }
  }

  function adminErrorState(err, path) {
    if (err?.i18nKey) return { key: err.i18nKey, vars: err.i18nVars };
    return { key: 'admin.errorCall', vars: { path, message: err?.message ?? String(err) } };
  }

  async function adminLoadOverview() {
    const [overview, fleet, health] = await Promise.all([
      adminFetch(ADMIN_ENDPOINTS.overview),
      adminFetch(ADMIN_ENDPOINTS.fleet).catch(() => null), // fleet stats are optional
      opFetch('/api/health').catch(() => null),            // optional HA/DB/TLS pills
    ]);
    adminState.overview = overview;
    adminState.fleet = fleet;
    if (health) opState.health = health;
    renderAdmin();
  }

  async function adminLoadGrants() {
    const [usersData, grantsData] = await Promise.all([
      adminFetch(ADMIN_ENDPOINTS.users),
      adminFetch(ADMIN_ENDPOINTS.grants),
    ]);
    adminState.users = adminRows(usersData, ['users', 'operators', 'accounts']);
    adminState.grants = adminRows(grantsData, ['grants', 'roleGrants', 'role_grants']);
    renderAdmin();
  }

  async function adminLoadAudit() {
    const params = buildAuditQueryParams(adminCurrentAuditFilters());
    const data = await adminFetch(`${ADMIN_ENDPOINTS.audit}?${params.toString()}`);
    const rows = adminRows(data, ['audit', 'auditEvents', 'events', 'rows']);
    adminState.audit = rows;
    adminState.auditTotal = Number.isFinite(Number(data?.dbTotalCount)) ? Number(data.dbTotalCount) : rows.length;
    adminState.auditSeverityCounts = computeAuditSeverityCounts(data);
    renderAdmin();
  }

  function scheduleAdminAuditLoad(immediate = false) {
    if (adminAuditSearchTimer !== null) {
      clearTimeout(adminAuditSearchTimer);
      adminAuditSearchTimer = null;
    }
    const run = () => {
      if (adminState.busy) {
        adminAuditSearchPending = true;
        return;
      }
      adminSingle(adminLoadAudit, 'audit');
    };
    if (immediate) run();
    else adminAuditSearchTimer = setTimeout(run, 250);
  }

  function flushPendingAdminAuditSearch() {
    if (adminAuditSearchPending && !adminState.busy) {
      adminAuditSearchPending = false;
      scheduleAdminAuditLoad(true);
    }
  }

  async function adminExportAuditCsv() {
    const filters = adminCurrentAuditFilters();
    const requestCsv = async (retry = true) => {
      const token = await adminClient.ensureLogin();
      try {
        return await fetchAdminAuditCsv({
          bridgeBase: BRIDGE_BASE,
          filters,
          token,
        });
      } catch (err) {
        if (err?.status === 401) {
          adminClient.invalidateToken(token);
          if (retry) return requestCsv(false);
        }
        throw err;
      }
    };
    const res = await requestCsv(true);
    presentPostIncidentBlob({ blob: res.blob, format: 'csv', filename: res.filename });
    adminSetStatus('admin.audit.exportCsvReady', 'ok', { filename: res.filename });
  }

  async function adminLoadOffsiteConfig() {
    const data = await adminFetch(ADMIN_ENDPOINTS.offsiteConfig);
    if (data?.config) {
      adminState.offsiteConfig = data.config;
      adminPopulateOffsiteForm(data.config);
    }
    adminState.offsiteDispatches = Array.isArray(data?.recentDispatches) ? data.recentDispatches : [];
    adminRenderOffsite();
  }

  async function adminSaveOffsiteConfig({ rotateRelayKey = false } = {}) {
    adminState.offsiteFeedback = null;
    try {
      const payload = buildOffsiteConfigPayload(adminReadOffsiteForm(), { rotateRelayKey });
      const data = await adminFetch(ADMIN_ENDPOINTS.offsiteConfig, payload);
      if (data?.config) {
        adminState.offsiteConfig = data.config;
        adminPopulateOffsiteForm(data.config);
      }
      const auditPart = data?.auditId ? ` (audit ${data.auditId})` : '';
      adminState.offsiteFeedback = {
        kind: 'ok',
        key: rotateRelayKey ? 'admin.offsite.rotatedOk' : 'admin.offsite.savedOk',
        vars: { auditPart },
      };
      adminRenderOffsite();
      try { await adminLoadAudit(); } catch { /* best-effort refresh */ }
    } catch (err) {
      const info = adminErrorState(err, 'offsite/config');
      adminState.offsiteFeedback = { kind: 'error', key: info.key, vars: info.vars };
      adminRenderOffsite();
      throw err;
    }
  }

  async function adminRunOffsiteTest() {
    adminState.offsiteFeedback = null;
    try {
      const channel = $('offsite-test-channel')?.value || 'ALL';
      const data = await adminFetch(ADMIN_ENDPOINTS.offsiteTest, { channel });
      adminState.offsiteTestResult = data;
      try { await adminLoadOffsiteConfig(); } catch { /* best-effort refresh */ }
      adminRenderOffsite();
    } catch (err) {
      const info = adminErrorState(err, 'offsite/test');
      adminState.offsiteFeedback = { kind: 'error', key: info.key, vars: info.vars };
      adminRenderOffsite();
      throw err;
    }
  }

  async function adminVerifyAuditChain() {
    // Clear any prior integrity banner first so a failed verify never leaves stale green status visible.
    adminState.auditVerify = null;
    adminRenderAuditVerify();
    let data;
    try {
      data = await adminFetch(ADMIN_ENDPOINTS.auditVerify);
    } catch (err) {
      if (err?.data && typeof err.data.valid === 'boolean') {
        data = err.data;
      } else {
        throw err;
      }
    }
    adminState.auditVerify = data;
    if (data?.headHash) {
      opState.health = { ...(opState.health ?? {}), auditHeadHash: data.headHash };
      renderHealthPills();
    }
    adminRenderAuditVerify();
  }

  async function adminLoadDevices() {
    const onlyEnabled = Boolean($('admin-devices-only-enabled')?.checked);
    const query = $('admin-device-search')?.value ?? '';
    const floor = $('admin-device-floor')?.value ?? '';
    const url = buildAdminDevicesUrl(ADMIN_ENDPOINTS.devices, { onlyEnabled, limit: 200, query, floor });
    const data = await adminFetch(url);
    const rows = adminRows(data, ['devices', 'rows']);
    const returned = Number.isFinite(Number(data?.returnedCount)) ? Number(data.returnedCount) : rows.length;
    const total = Number.isFinite(Number(data?.totalCount)) ? Math.max(Number(data.totalCount), returned) : returned;
    adminState.devices = rows;
    adminState.devicesTotal = total;
    adminState.devicesTruncated = Boolean(data?.truncated) || returned < total;
    renderAdmin();
  }

  function scheduleAdminDevicesLoad(immediate = false) {
    if (adminDevicesSearchTimer !== null) {
      clearTimeout(adminDevicesSearchTimer);
      adminDevicesSearchTimer = null;
    }
    const run = () => {
      if (adminState.busy) {
        adminDevicesSearchPending = true;
        return;
      }
      adminSingle(adminLoadDevices, 'devices');
    };
    if (immediate) run();
    else adminDevicesSearchTimer = setTimeout(run, 250);
  }

  function flushPendingAdminDeviceSearch() {
    if (adminDevicesSearchPending && !adminState.busy) {
      adminDevicesSearchPending = false;
      scheduleAdminDevicesLoad(true);
    }
  }

  async function adminFetchAll() {
    const results = await Promise.allSettled([
      adminLoadOverview(),
      adminLoadGrants(),
      adminLoadDevices(),
      adminLoadAudit(),
      adminLoadOffsiteConfig().catch(() => null),
    ]);
    const failed = results.find((r) => r.status === 'rejected');
    if (failed) throw failed.reason;
  }

  async function adminLoadAll() {
    if (adminState.busy) return;
    adminState.busy = true;
    adminButtonsDisabled(true);
    adminSetStatus('admin.loading');
    try {
      await adminFetchAll();
      adminState.loaded = true;
      adminSetStatus('admin.ok', 'ok');
    } catch (err) {
      adminState.loaded = false;
      const info = adminErrorState(err, 'admin');
      adminSetStatus(info.key, 'error', info.vars);
    } finally {
      adminState.busy = false;
      adminButtonsDisabled(false);
      renderAdmin();
      flushPendingAdminDeviceSearch();
      flushPendingAdminAuditSearch();
    }
  }

  async function adminSingle(loader, path, { keepStatusOnOk = false } = {}) {
    if (adminState.busy) return;
    adminState.busy = true;
    adminButtonsDisabled(true);
    const auditIds = [
      'admin-audit-action',
      'admin-audit-outcome',
      'admin-audit-limit',
      'admin-audit-incident-type',
      'admin-audit-severity',
      'admin-audit-floor',
      'admin-audit-from',
      'admin-audit-to',
      'admin-audit-exclude-dups',
    ];
    for (const id of auditIds) {
      const el = $(id);
      if (el) el.disabled = true;
    }
    adminSetStatus('admin.loading');
    try {
      await loader();
      if (!keepStatusOnOk) adminSetStatus('admin.ok', 'ok');
    } catch (err) {
      const info = adminErrorState(err, path);
      adminSetStatus(info.key, 'error', info.vars);
    } finally {
      adminState.busy = false;
      adminButtonsDisabled(false);
      for (const id of auditIds) {
        const el = $(id);
        if (el) el.disabled = false;
      }
      renderAdmin();
      flushPendingAdminDeviceSearch();
      flushPendingAdminAuditSearch();
    }
  }


  /** Bridge contract: `username` is the GRANT TARGET. The actor comes from the
   *  authenticated admin session; no caller-supplied identity is accepted. */
  function adminGrantBody(extra) {
    return { ...extra };
  }

  async function adminGrant(action, body) {
    if (adminState.busy) return;
    adminState.busy = true;
    adminButtonsDisabled(true);
    adminSetStatus('admin.sending', 'busy');
    const path = action === 'approve' ? ADMIN_ENDPOINTS.approve : ADMIN_ENDPOINTS.revoke;
    try {
      const data = await adminFetch(path, body);
      try {
        await adminFetchAll(); // refresh snapshots; keep stale data if this fails
        adminState.loaded = true;
      } catch { /* grant succeeded — the per-panel refresh is best-effort */ }
      const detail = data?.message ?? data?.note ?? '';
      adminSetStatus(action === 'approve' ? 'admin.grant.approved' : 'admin.grant.revoked', 'ok', {
        data: detail ? ` · ${adminText(detail)}` : '',
      });
    } catch (err) {
      const info = adminErrorState(err, path);
      adminSetStatus(info.key, 'error', info.vars);
    } finally {
      adminState.busy = false;
      adminButtonsDisabled(false);
      renderAdmin();
    }
  }

  $('admin-overview-refresh').addEventListener('click', () => adminLoadAll());
  $('admin-logout')?.addEventListener('click', async () => {
    if (adminState.busy) return;
    adminState.busy = true;
    adminButtonsDisabled(true);
    try {
      await adminClient.logout();
    } finally {
      adminState.busy = false;
      if ($('op-pass')) $('op-pass').value = '';
      clearAdminViewForSignOut();
      adminButtonsDisabled(false);
      renderOperatorSession();
    }
  });
  $('admin-grants-refresh').addEventListener('click', () => adminLoadAll());
  $('admin-devices-refresh')?.addEventListener('click', () => scheduleAdminDevicesLoad(true));
  $('admin-devices-only-enabled')?.addEventListener('change', () => scheduleAdminDevicesLoad(true));
  $('admin-device-floor')?.addEventListener('change', () => scheduleAdminDevicesLoad(true));
  $('admin-device-search')?.addEventListener('input', () => scheduleAdminDevicesLoad(false));
  $('admin-device-search')?.addEventListener('keydown', (ev) => {
    if (ev.key === 'Enter') {
      ev.preventDefault();
      scheduleAdminDevicesLoad(true);
    }
  });
  $('admin-audit-refresh').addEventListener('click', () => scheduleAdminAuditLoad(true));
  $('admin-audit-verify')?.addEventListener('click', () => adminSingle(adminVerifyAuditChain, 'audit/verify'));
  $('admin-audit-export-csv')?.addEventListener('click', () => adminSingle(adminExportAuditCsv, 'audit/export.csv', { keepStatusOnOk: true }));
  $('admin-audit-reset')?.addEventListener('click', () => {
    adminState.auditPreset = 'all';
    if ($('admin-audit-search')) $('admin-audit-search').value = '';
    if ($('admin-audit-from')) $('admin-audit-from').value = '';
    if ($('admin-audit-to')) $('admin-audit-to').value = '';
    if ($('admin-audit-incident-type')) $('admin-audit-incident-type').value = 'ALL';
    if ($('admin-audit-severity')) $('admin-audit-severity').value = 'ALL';
    if ($('admin-audit-floor')) $('admin-audit-floor').value = 'ALL';
    if ($('admin-audit-action')) $('admin-audit-action').value = 'ALL';
    if ($('admin-audit-outcome')) $('admin-audit-outcome').value = 'ALL';
    if ($('admin-audit-limit')) $('admin-audit-limit').value = '50';
    if ($('admin-audit-exclude-dups')) $('admin-audit-exclude-dups').checked = false;
    adminSyncAuditPresetUi();
    scheduleAdminAuditLoad(true);
  });
  $('admin-audit-presets')?.addEventListener('click', (ev) => {
    const btn = ev.target.closest?.('[data-audit-preset]');
    if (!btn || adminState.busy) return;
    adminState.auditPreset = btn.dataset.auditPreset || 'all';
    adminSyncAuditPresetUi();
    scheduleAdminAuditLoad(true);
  });
  $('admin-audit-sev-chips')?.addEventListener('click', (ev) => {
    const chip = ev.target.closest?.('[data-audit-sev-chip]');
    if (!chip || adminState.busy) return;
    const sev = chip.dataset.auditSevChip;
    const sel = $('admin-audit-severity');
    if (sel) {
      sel.value = sel.value === sev ? 'ALL' : sev;
    }
    scheduleAdminAuditLoad(true);
  });
  $('admin-audit-search')?.addEventListener('input', () => scheduleAdminAuditLoad(false));
  $('admin-audit-search')?.addEventListener('keydown', (ev) => {
    if (ev.key === 'Enter') {
      ev.preventDefault();
      scheduleAdminAuditLoad(true);
    }
  });
  for (const id of ['admin-audit-from', 'admin-audit-to']) {
    $(id)?.addEventListener('change', () => {
      adminState.auditPreset = 'custom';
      adminSyncAuditPresetUi();
      scheduleAdminAuditLoad(true);
    });
  }
  $('admin-offsite-refresh')?.addEventListener('click', () => adminSingle(adminLoadOffsiteConfig, 'offsite/config'));
  $('offsite-save')?.addEventListener('click', () => adminSingle(() => adminSaveOffsiteConfig({ rotateRelayKey: false }), 'offsite/config'));
  $('offsite-rotate-key')?.addEventListener('click', () => adminSingle(() => adminSaveOffsiteConfig({ rotateRelayKey: true }), 'offsite/config'));
  $('offsite-test')?.addEventListener('click', () => adminSingle(adminRunOffsiteTest, 'offsite/test'));

  function setModalError(id, msg) {
    const el = $(id);
    if (!el) return;
    if (!msg) {
      el.hidden = true;
      el.textContent = '';
    } else {
      el.hidden = false;
      el.textContent = msg;
    }
  }

  function syncRoleGrantFields(roleId, autoGrantWrapId, autoGrantId, floorWrapId) {
    const role = $(roleId)?.value ?? '';
    const autoWrap = $(autoGrantWrapId);
    const autoChk = $(autoGrantId);
    const floorWrap = $(floorWrapId);
    const canGrant = role === 'SECURITY_OPERATOR' || role === 'FLOOR_MANAGER';
    if (autoWrap) autoWrap.hidden = !canGrant;
    if (floorWrap) floorWrap.hidden = !(role === 'FLOOR_MANAGER' && Boolean(autoChk?.checked));
  }

  function renderSecretModalQr() {
    const qrSec = $('admin-secret-qr-section');
    if (!qrSec) return;
    if (secretModalState.kind !== 'device' || !secretModalState.secret) {
      qrSec.hidden = true;
      return;
    }
    const resolved = resolveWebClientUrls(opState.health, {
      bridgeBase: BRIDGE_BASE,
      locationHostname: globalThis.location?.hostname ?? '',
    });
    secretModalState.urls = resolved.urls;
    if (!secretModalState.selectedUrl || !resolved.urls.includes(secretModalState.selectedUrl)) {
      secretModalState.selectedUrl = resolved.primary;
    }
    const lanWrap = $('admin-secret-lan-wrap');
    const lanSel = $('admin-secret-lan-select');
    if (lanWrap && lanSel) {
      lanWrap.hidden = resolved.urls.length <= 1;
      lanSel.replaceChildren(
        ...resolved.urls.map((u) => {
          const opt = document.createElement('option');
          opt.value = u;
          opt.textContent = u;
          opt.selected = u === secretModalState.selectedUrl;
          return opt;
        }),
      );
    }
    const link = buildWebClientMagicLink(secretModalState.selectedUrl, secretModalState.target, secretModalState.secret);
    const linkEl = $('admin-secret-magic-link');
    const svgBox = $('admin-secret-qr-svg');
    if (linkEl) linkEl.textContent = link ?? '';
    if (svgBox && link) {
      try {
        svgBox.innerHTML = renderQrSvg(link, { label: secretModalState.target });
      } catch {
        svgBox.textContent = link;
      }
    }
    qrSec.hidden = !link;
  }

  function showSecretModal({ kind, target, secret = '', generated = false }) {
    openModal('admin-secret-modal');
    secretModalState = { kind, target, secret, generated, urls: [], selectedUrl: '' };
    const titleEl = $('admin-secret-title');
    if (titleEl) {
      titleEl.textContent = t(
        kind === 'device' ? 'admin.secret.modalTitleDevice' : 'admin.secret.modalTitleUser',
        { target },
      );
    }
    const boxWrap = $('admin-secret-box-wrap');
    const valEl = $('admin-secret-value');
    const customNote = $('admin-secret-custom-note');
    if (generated && secret) {
      if (boxWrap) boxWrap.hidden = false;
      if (valEl) valEl.textContent = secret;
      if (customNote) customNote.hidden = true;
    } else {
      if (boxWrap) boxWrap.hidden = true;
      if (valEl) valEl.textContent = '';
      if (customNote) customNote.hidden = false;
    }
    renderSecretModalQr();
    if (kind === 'device') {
      refreshHealth().then(() => {
        if (!$('admin-secret-modal')?.hidden && secretModalState.kind === 'device') {
          renderSecretModalQr();
        }
      });
    }
  }

  $('admin-secret-copy')?.addEventListener('click', () => {
    copyToClipboard(secretModalState.secret, $('admin-secret-copy'), 'admin.secret.copySecret');
  });
  $('admin-secret-lan-select')?.addEventListener('change', (ev) => {
    secretModalState.selectedUrl = ev.target.value;
    renderSecretModalQr();
  });
  $('admin-secret-copy-link')?.addEventListener('click', () => {
    const link = buildWebClientMagicLink(secretModalState.selectedUrl, secretModalState.target, secretModalState.secret);
    copyToClipboard(link, $('admin-secret-copy-link'), 'webclient.copyLink');
  });
  $('admin-secret-open-tab')?.addEventListener('click', () => {
    const link = buildWebClientMagicLink(secretModalState.selectedUrl, secretModalState.target, secretModalState.secret);
    if (link) window.open(link, '_blank', 'noopener,noreferrer');
  });

  // Modal openers
  $('admin-open-create-user')?.addEventListener('click', () => {
    $('admin-user-create-form')?.reset();
    if ($('admin-cu-autogrant')) $('admin-cu-autogrant').checked = true;
    syncRoleGrantFields('admin-cu-role', 'admin-cu-autogrant-wrap', 'admin-cu-autogrant', 'admin-cu-floor-wrap');
    setModalError('admin-cu-error', '');
    openModal('admin-user-create-modal');
  });
  $('admin-cu-role')?.addEventListener('change', () => {
    syncRoleGrantFields('admin-cu-role', 'admin-cu-autogrant-wrap', 'admin-cu-autogrant', 'admin-cu-floor-wrap');
  });
  $('admin-cu-autogrant')?.addEventListener('change', () => {
    syncRoleGrantFields('admin-cu-role', 'admin-cu-autogrant-wrap', 'admin-cu-autogrant', 'admin-cu-floor-wrap');
  });

  $('admin-ur-role')?.addEventListener('change', () => {
    syncRoleGrantFields('admin-ur-role', 'admin-ur-autogrant-wrap', 'admin-ur-autogrant', 'admin-ur-floor-wrap');
  });
  $('admin-ur-autogrant')?.addEventListener('change', () => {
    syncRoleGrantFields('admin-ur-role', 'admin-ur-autogrant-wrap', 'admin-ur-autogrant', 'admin-ur-floor-wrap');
  });

  $('admin-open-grant')?.addEventListener('click', () => {
    setModalError('admin-grant-error', '');
    const bInput = $('admin-grant-building');
    if (bInput && !bInput.value.trim() && buildingId) bInput.value = buildingId;
    openModal('admin-grant-modal');
  });

  $('admin-open-enroll-device')?.addEventListener('click', () => {
    setModalError('admin-enroll-error', '');
    const secInput = $('admin-enroll-secret-input');
    if (secInput) secInput.value = '';
    openModal('admin-device-enroll-modal');
  });

  // --- Phase 2: Clean DB Reset Modal -----------------------------------------

  function syncDbResetSubmitState() {
    const input = $('admin-db-reset-confirm');
    const submitBtn = $('admin-db-reset-submit');
    if (submitBtn) {
      submitBtn.disabled = adminState.busy || (input?.value ?? '') !== 'RESET';
    }
  }

  function clearStaleLocalViewsAfterDbReset() {
    stopRollCallPolling();
    opState.lastAlertId = null;
    opState.rcAlertId = null;
    opState.rcAlertState = null;
    opState.rcIsAllClear = false;
    opState.rcLastStatus = null;
    opRcSetFeedback(null);
    const alertIdInput = $('op-alert-id');
    if (alertIdInput) alertIdInput.value = '';
    const rcTitle = $('op-rc-title');
    if (rcTitle) rcTitle.textContent = t('operator.rollcallTitle');
    const rcSum = $('op-rc-summary');
    if (rcSum) rcSum.textContent = '–';
    const rcBody = $('op-rollcall-table')?.querySelector('tbody');
    if (rcBody) {
      const tr = document.createElement('tr');
      const td = document.createElement('td');
      td.colSpan = 5;
      td.className = 'hint';
      td.textContent = t('operator.rc.empty');
      tr.append(td);
      rcBody.replaceChildren(tr);
    }
    if (replay.loaded) replay.stop();
    store.clear();
    adminState.auditVerify = null;
    adminRenderAuditVerify();
  }

  $('admin-open-db-reset')?.addEventListener('click', () => {
    setModalError('admin-db-reset-error', '');
    const factoryRadio = document.querySelector('input[name="admin-db-reset-mode"][value="FACTORY"]');
    if (factoryRadio) factoryRadio.checked = true;
    const confirmInput = $('admin-db-reset-confirm');
    if (confirmInput) confirmInput.value = '';
    syncDbResetSubmitState();
    openModal('admin-db-reset-modal');
  });

  $('admin-db-reset-confirm')?.addEventListener('input', () => {
    setModalError('admin-db-reset-error', '');
    syncDbResetSubmitState();
  });

  $('admin-db-reset-form')?.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    if (adminState.busy) return;
    setModalError('admin-db-reset-error', '');
    const checked = document.querySelector('input[name="admin-db-reset-mode"]:checked');
    const built = buildAdminDbResetPayload({
      mode: checked?.value ?? 'FACTORY',
      confirm: $('admin-db-reset-confirm')?.value ?? '',
    });
    if (!built.ok) {
      setModalError('admin-db-reset-error', t(built.errorKey));
      return;
    }
    let res = null;
    const submitBtn = $('admin-db-reset-submit');
    if (submitBtn) submitBtn.disabled = true;
    await adminSingle(async () => {
      res = await adminFetch(ADMIN_ENDPOINTS.dbReset, built.payload);
      clearStaleLocalViewsAfterDbReset();
      if (res?.auditHeadHash) {
        opState.health = { ...(opState.health ?? {}), auditHeadHash: res.auditHeadHash };
        renderHealthPills();
      }
      try { await adminFetchAll(); } catch { /* best-effort refresh */ }
    }, 'db/reset');
    if (!res) {
      setModalError('admin-db-reset-error', t(adminState.status.key, adminState.status.vars));
      syncDbResetSubmitState();
      return;
    }
    const confirmInput = $('admin-db-reset-confirm');
    if (confirmInput) confirmInput.value = '';
    const headShort = typeof res.auditHeadHash === 'string' && res.auditHeadHash
      ? res.auditHeadHash.slice(0, 12)
      : '–';
    adminSetStatus('admin.dbReset.success', 'ok', {
      mode: res.mode ?? built.payload.mode,
      users: res.usersCount ?? adminState.users.length,
      devices: res.devicesCount ?? adminState.devicesTotal,
      head: headShort,
    });
    closeModal('admin-db-reset-modal');
  });

  // --- Phase 2: ESP32-S3 Board Hardware Self-Test Modal ----------------------

  function setHwTestButtonsDisabled(disabled) {
    const modal = $('admin-hw-test-modal');
    if (!modal) return;
    modal.querySelectorAll('button[data-hw-comp]').forEach((btn) => {
      btn.disabled = disabled;
    });
  }

  function renderHwTelemetryChips(details) {
    const chips = formatHwTelemetryChips(details, t);
    if (!chips.length) return null;
    const wrap = document.createElement('div');
    wrap.className = 'hw-section';
    const title = document.createElement('div');
    title.className = 'hw-section-title';
    title.textContent = t('admin.hwtest.telemetryTitle');
    const grid = document.createElement('div');
    grid.className = 'hw-telemetry-grid';
    for (const label of chips) {
      const chip = document.createElement('span');
      chip.className = 'hw-chip';
      chip.textContent = label;
      grid.append(chip);
    }
    wrap.append(title, grid);
    return wrap;
  }

  function renderHwTestResult() {
    const box = $('admin-hw-result');
    if (!box) return;
    if (hwTestState.busy) {
      const row = document.createElement('div');
      row.className = 'hw-loading-row';
      const spin = document.createElement('span');
      spin.className = 'hw-spinner';
      spin.setAttribute('aria-hidden', 'true');
      const txt = document.createElement('span');
      txt.textContent = t('admin.hwtest.running', {
        component: hwTestState.lastComponent,
        device: hwTestState.deviceCode,
      });
      row.append(spin, txt);
      box.replaceChildren(row);
      return;
    }
    if (!hwTestState.lastOutcome) {
      const hint = document.createElement('span');
      hint.className = 'hint';
      hint.textContent = t('admin.hwtest.idleHint');
      box.replaceChildren(hint);
      return;
    }
    const out = hwTestState.lastOutcome;
    const nodes = [];
    const head = document.createElement('div');
    head.className = 'hw-result-head';
    const badge = document.createElement('span');
    badge.className = `hw-badge hw-badge-${out.status}`;
    badge.textContent = t(out.badgeKey);
    const meta = document.createElement('span');
    meta.className = 'hint hw-result-meta';
    meta.textContent = `${hwTestState.lastComponent}${out.durationMs != null ? ` · ${out.durationMs} ms` : ''}`;
    head.append(badge, meta);
    nodes.push(head);

    if (out.summary) {
      const sum = document.createElement('div');
      sum.className = 'hw-summary';
      sum.textContent = out.summary;
      nodes.push(sum);
    }

    if (out.items.length > 0) {
      const sec = document.createElement('div');
      sec.className = 'hw-section';
      const title = document.createElement('div');
      title.className = 'hw-section-title';
      title.textContent = t('admin.hwtest.checklistTitle');
      const ul = document.createElement('ul');
      ul.className = 'hw-checklist';
      for (const item of out.items) {
        const li = document.createElement('li');
        li.className = 'hw-check-item';
        const pill = document.createElement('span');
        pill.className = `hw-badge ${item.passed ? 'hw-badge-pass' : 'hw-badge-fail'}`;
        pill.textContent = item.passed ? 'PASS' : 'FAIL';
        const comp = document.createElement('strong');
        comp.textContent = String(item.component ?? '–');
        const desc = document.createElement('span');
        desc.className = 'hint';
        desc.textContent = String(item.summary ?? '');
        li.append(pill, comp, desc);
        ul.append(li);
      }
      sec.append(title, ul);
      nodes.push(sec);
    }

    const telemetry = renderHwTelemetryChips(out.details);
    if (telemetry) nodes.push(telemetry);
    box.replaceChildren(...nodes);
  }

  function openHwTestModal(deviceCode) {
    hwTestState = {
      deviceCode,
      busy: false,
      lastComponent: '',
      lastOutcome: null,
      gen: (hwTestState.gen || 0) + 1,
    };
    if ($('admin-hw-target')) $('admin-hw-target').textContent = deviceCode;
    setHwTestButtonsDisabled(false);
    renderHwTestResult();
    openModal('admin-hw-test-modal');
  }

  async function runDeviceHwTest(component) {
    if (hwTestState.busy || !hwTestState.deviceCode) return;
    const built = buildDeviceHwTestPayload({
      deviceCode: hwTestState.deviceCode,
      component,
    });
    if (!built.ok) {
      hwTestState.lastComponent = component;
      hwTestState.lastOutcome = classifyHwTestOutcome({ ok: false, passed: false, summary: t(built.errorKey) });
      renderHwTestResult();
      return;
    }
    const reqGen = (hwTestState.gen || 0) + 1;
    hwTestState.gen = reqGen;
    hwTestState.busy = true;
    hwTestState.lastComponent = built.payload.component;
    hwTestState.lastOutcome = null;
    setHwTestButtonsDisabled(true);
    renderHwTestResult();
    try {
      const res = await adminClient.request(ADMIN_ENDPOINTS.deviceHwTest, built.payload);
      adminState.token = adminClient.getToken();
      if (hwTestState.gen !== reqGen) return;
      hwTestState.lastOutcome = classifyHwTestOutcome(res, null);
    } catch (err) {
      adminState.token = adminClient.getToken();
      if (hwTestState.gen !== reqGen) return;
      hwTestState.lastOutcome = classifyHwTestOutcome(null, err);
    } finally {
      if (hwTestState.gen === reqGen) {
        hwTestState.busy = false;
        setHwTestButtonsDisabled(false);
        renderHwTestResult();
      }
    }
  }

  $('admin-hw-test-modal')?.addEventListener('click', (ev) => {
    const btn = ev.target.closest?.('button[data-hw-comp]');
    if (!btn || hwTestState.busy) return;
    runDeviceHwTest(btn.dataset.hwComp);
  });

  // Users table row actions: Role, Reset Password, Enable/Disable
  $('admin-users-table').querySelector('tbody').addEventListener('click', async (ev) => {
    if (adminState.busy) return;
    const roleBtn = ev.target.closest?.('button[data-user-role]');
    if (roleBtn) {
      const uname = roleBtn.dataset.userRole;
      const curRole = roleBtn.dataset.currentRole || 'SECURITY_OPERATOR';
      if ($('admin-ur-username')) $('admin-ur-username').value = uname;
      if ($('admin-ur-target')) $('admin-ur-target').textContent = `${uname} (${curRole})`;
      if ($('admin-ur-role')) $('admin-ur-role').value = curRole;
      if ($('admin-ur-autogrant')) $('admin-ur-autogrant').checked = curRole === 'SECURITY_OPERATOR' || curRole === 'FLOOR_MANAGER';
      syncRoleGrantFields('admin-ur-role', 'admin-ur-autogrant-wrap', 'admin-ur-autogrant', 'admin-ur-floor-wrap');
      setModalError('admin-ur-error', '');
      openModal('admin-user-role-modal');
      return;
    }
    const resetBtn = ev.target.closest?.('button[data-user-reset]');
    if (resetBtn) {
      const uname = resetBtn.dataset.userReset;
      if ($('admin-up-username')) $('admin-up-username').value = uname;
      if ($('admin-up-target')) $('admin-up-target').textContent = uname;
      if ($('admin-up-password')) $('admin-up-password').value = '';
      setModalError('admin-up-error', '');
      openModal('admin-user-reset-modal');
      return;
    }
    const toggleBtn = ev.target.closest?.('button[data-user-toggle]');
    if (!toggleBtn) return;
    await adminSingle(async () => {
      await adminFetch(ADMIN_ENDPOINTS.toggleUser, {
        username: toggleBtn.dataset.userToggle,
        enabled: toggleBtn.dataset.nextEnabled === '1',
      });
      await adminFetchAll();
    }, 'users/toggle');
  });

  // Devices table row actions: HW Test, Rotate Secret, Enable/Disable
  $('admin-devices-table')?.querySelector('tbody').addEventListener('click', async (ev) => {
    if (adminState.busy) return;
    const hwBtn = ev.target.closest?.('button[data-device-hwtest]');
    if (hwBtn && !hwBtn.disabled) {
      openHwTestModal(hwBtn.dataset.deviceHwtest);
      return;
    }
    const rotateBtn = ev.target.closest?.('button[data-device-rotate]');
    if (rotateBtn) {
      const code = rotateBtn.dataset.deviceRotate;
      if ($('admin-dr-code')) $('admin-dr-code').value = code;
      if ($('admin-dr-target')) $('admin-dr-target').textContent = code;
      if ($('admin-dr-secret')) $('admin-dr-secret').value = '';
      setModalError('admin-dr-error', '');
      openModal('admin-device-rotate-modal');
      return;
    }
    const toggleBtn = ev.target.closest?.('button[data-device-toggle]');
    if (!toggleBtn) return;
    await adminSingle(async () => {
      await adminFetch(ADMIN_ENDPOINTS.toggleDevice, {
        deviceCode: toggleBtn.dataset.deviceToggle,
        enabled: toggleBtn.dataset.nextEnabled === '1',
      });
      await adminFetchAll();
    }, 'devices/toggle');
  });

  // Create User modal submit
  $('admin-user-create-form')?.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    if (adminState.busy) return;
    setModalError('admin-cu-error', '');
    const built = buildAdminCreateUserPayload({
      username: $('admin-cu-username')?.value ?? '',
      role: $('admin-cu-role')?.value ?? '',
      password: $('admin-cu-password')?.value ?? '',
      autoGrant: Boolean($('admin-cu-autogrant')?.checked),
      buildingId: $('admin-grant-building')?.value.trim() || buildingId,
      floorNumber: $('admin-cu-floor')?.value ?? '',
      floors: opState.floors,
    });
    if (!built.ok) {
      setModalError('admin-cu-error', t(built.errorKey));
      return;
    }
    let result = null;
    try {
      await adminSingle(async () => {
        result = await adminFetch(ADMIN_ENDPOINTS.createUser, built.payload);
        try { await adminFetchAll(); } catch { /* best-effort refresh */ }
      }, 'users/create');
    } catch { /* error captured in adminState.status */ }
    if (!result) {
      setModalError('admin-cu-error', t(adminState.status.key, adminState.status.vars));
      return;
    }
    if ($('admin-cu-password')) $('admin-cu-password').value = '';
    adminSetStatus('admin.user.createdOk', 'ok', { username: built.payload.username, role: built.payload.role });
    closeModal('admin-user-create-modal');
    if (result.oneTimePassword) {
      showSecretModal({
        kind: 'user',
        target: built.payload.username,
        secret: result.oneTimePassword,
        generated: true,
      });
    }
  });

  // Update User Role modal submit
  $('admin-user-role-form')?.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    if (adminState.busy) return;
    setModalError('admin-ur-error', '');
    const built = buildAdminUpdateRolePayload({
      username: $('admin-ur-username')?.value ?? '',
      role: $('admin-ur-role')?.value ?? '',
      autoGrant: Boolean($('admin-ur-autogrant')?.checked),
      buildingId: $('admin-grant-building')?.value.trim() || buildingId,
      floorNumber: $('admin-ur-floor')?.value ?? '',
      floors: opState.floors,
    });
    if (!built.ok) {
      setModalError('admin-ur-error', t(built.errorKey));
      return;
    }
    let result = null;
    await adminSingle(async () => {
      result = await adminFetch(ADMIN_ENDPOINTS.updateUserRole, built.payload);
      try { await adminFetchAll(); } catch { /* best-effort refresh */ }
    }, 'users/role');
    if (!result) {
      setModalError('admin-ur-error', t(adminState.status.key, adminState.status.vars));
      return;
    }
    adminSetStatus('admin.user.roleUpdatedOk', 'ok', { username: built.payload.username, role: built.payload.role });
    closeModal('admin-user-role-modal');
  });

  // Reset User Password modal submit
  $('admin-user-reset-form')?.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    if (adminState.busy) return;
    setModalError('admin-up-error', '');
    const built = buildAdminResetPasswordPayload({
      username: $('admin-up-username')?.value ?? '',
      password: $('admin-up-password')?.value ?? '',
    });
    if (!built.ok) {
      setModalError('admin-up-error', t(built.errorKey));
      return;
    }
    let result = null;
    await adminSingle(async () => {
      result = await adminFetch(ADMIN_ENDPOINTS.resetUserPassword, built.payload);
      try { await adminFetchAll(); } catch { /* best-effort refresh */ }
    }, 'users/reset-password');
    if (!result) {
      setModalError('admin-up-error', t(adminState.status.key, adminState.status.vars));
      return;
    }
    if ($('admin-up-password')) $('admin-up-password').value = '';
    adminSetStatus('admin.user.passwordResetOk', 'ok', { username: built.payload.username });
    closeModal('admin-user-reset-modal');
    if (result.oneTimePassword) {
      showSecretModal({
        kind: 'user',
        target: built.payload.username,
        secret: result.oneTimePassword,
        generated: true,
      });
    }
  });

  // Enroll Device modal submit (supports optional custom secret + QR Magic Link)
  $('admin-enroll-form')?.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    if (adminState.busy) return;
    setModalError('admin-enroll-error', '');
    const rawCustomSecret = $('admin-enroll-secret-input')?.value ?? '';
    const built = buildAdminEnrollDevicePayload({
      deviceCode: $('admin-enroll-code')?.value ?? '',
      floorNumber: $('admin-enroll-floor')?.value ?? '',
      zoneCode: $('admin-enroll-zone')?.value ?? '',
      secret: rawCustomSecret,
    });
    if (!built.ok) {
      setModalError('admin-enroll-error', t(built.errorKey));
      return;
    }
    let res = null;
    await adminSingle(async () => {
      res = await adminFetch(ADMIN_ENDPOINTS.enroll, built.payload);
      try { await adminFetchAll(); } catch { /* best-effort refresh */ }
    }, 'devices/enroll');
    if (!res) {
      setModalError('admin-enroll-error', t(adminState.status.key, adminState.status.vars));
      return;
    }
    if ($('admin-enroll-secret-input')) $('admin-enroll-secret-input').value = '';
    adminSetStatus('admin.devices.enrolledOk', 'ok', { code: built.payload.deviceCode });
    closeModal('admin-device-enroll-modal');
    const effectiveSecret = res.oneTimeSecret || built.payload.secret || '';
    showSecretModal({
      kind: 'device',
      target: built.payload.deviceCode,
      secret: effectiveSecret,
      generated: Boolean(res.oneTimeSecret),
    });
  });

  // Rotate Device Secret modal submit (supports optional custom secret + QR Magic Link)
  $('admin-device-rotate-form')?.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    if (adminState.busy) return;
    setModalError('admin-dr-error', '');
    const built = buildAdminRotateDeviceSecretPayload({
      deviceCode: $('admin-dr-code')?.value ?? '',
      secret: $('admin-dr-secret')?.value ?? '',
    });
    if (!built.ok) {
      setModalError('admin-dr-error', t(built.errorKey));
      return;
    }
    let res = null;
    await adminSingle(async () => {
      res = await adminFetch(ADMIN_ENDPOINTS.rotateDeviceSecret, built.payload);
      try { await adminFetchAll(); } catch { /* best-effort refresh */ }
    }, 'devices/rotate-secret');
    if (!res) {
      setModalError('admin-dr-error', t(adminState.status.key, adminState.status.vars));
      return;
    }
    if ($('admin-dr-secret')) $('admin-dr-secret').value = '';
    adminSetStatus('admin.devices.rotatedOk', 'ok', { code: built.payload.deviceCode });
    closeModal('admin-device-rotate-modal');
    const effectiveSecret = res.oneTimeSecret || built.payload.secret || '';
    showSecretModal({
      kind: 'device',
      target: built.payload.deviceCode,
      secret: effectiveSecret,
      generated: Boolean(res.oneTimeSecret),
    });
  });

  for (const id of [
    'admin-audit-action',
    'admin-audit-outcome',
    'admin-audit-limit',
    'admin-audit-incident-type',
    'admin-audit-severity',
    'admin-audit-floor',
    'admin-audit-exclude-dups',
  ]) {
    $(id)?.addEventListener('change', () => scheduleAdminAuditLoad(true));
  }

  $('admin-grant-form').addEventListener('submit', async (ev) => {
    ev.preventDefault();
    setModalError('admin-grant-error', '');
    const targetUsername = $('admin-grant-username').value.trim();
    const bId = $('admin-grant-building').value.trim() || buildingId;
    const floorValue = $('admin-grant-floor').value;
    if (!targetUsername || !bId) {
      setModalError('admin-grant-error', t('admin.grants.missing'));
      adminSetStatus('admin.grants.missing', 'error');
      renderAdmin();
      return;
    }
    const payload = buildAdminGrantPayload({
      username: targetUsername,
      buildingId: bId,
      floorValue,
      floors: opState.floors,
      scope: 'PUBLISH',
    });
    await adminGrant('approve', adminGrantBody(payload));
    if (adminState.status.kind === 'ok') {
      closeModal('admin-grant-modal');
    } else {
      setModalError('admin-grant-error', t(adminState.status.key, adminState.status.vars));
    }
  });

  $('admin-grants-table').querySelector('tbody').addEventListener('click', (ev) => {
    const btn = ev.target.closest?.('button[data-admin-action]');
    if (!btn || adminState.busy) return;
    const action = btn.dataset.adminAction;
    const body = adminGrantBody(action === 'approve' ? { username: btn.dataset.username } : {});
    if (action === 'revoke') {
      body.grantId = btn.dataset.grantId || undefined;
    } else {
      Object.assign(body, {
        buildingId: btn.dataset.buildingId,
        scope: btn.dataset.scope || 'PUBLISH',
      });
      if (btn.dataset.floorId) body.floorId = btn.dataset.floorId;
      if (btn.dataset.floorNumber) body.floorNumber = Number(btn.dataset.floorNumber);
    }
    adminGrant(action, body);
  });

  // --- init ------------------------------------------------------------------------

  opSetStatus('operator.idle');
  renderOperatorSession();
  opRenderTemplateOptions();
  opSyncLocalizedDefaults();
  adminRenderFloorOptions();
  refreshHealth();
  if (typeof setInterval === 'function') {
    setInterval(() => {
      if (typeof document === 'undefined' || !document.hidden) refreshHealth();
    }, 30000);
  }
  subscribe(() => {
    if (opState.statusKey) opSetStatus(opState.statusKey, opState.statusKind ?? '');
    renderOperatorSession();
    renderRollCallFeedback();
    renderHealthPills();
    opRenderTemplateOptions();
    opSyncLocalizedDefaults();
    opUpdateZoneOptionLabels();
    if (adminState.status.key) {
      adminSetStatus(adminState.status.key, adminState.status.kind, adminState.status.vars);
    }
    adminRenderFloorOptions();
    adminRenderUsers();
    adminRenderDevices();
    adminRenderAudit();
    adminRenderAuditVerify();
    adminRenderOffsite();
    renderAdminSession();
    if (!$('admin-hw-test-modal')?.hidden) renderHwTestResult();
    if (!$('webclient-qr-modal')?.hidden) renderWebClientQrModal();
    if (!$('admin-secret-modal')?.hidden && secretModalState.target) {
      const titleEl = $('admin-secret-title');
      if (titleEl) {
        titleEl.textContent = t(
          secretModalState.kind === 'device' ? 'admin.secret.modalTitleDevice' : 'admin.secret.modalTitleUser',
          { target: secretModalState.target },
        );
      }
    }
  });

  setTab('twin');
  return {
    setTab,
    setFeed,
    selectAlert,
    escalateFromSos,
    syncSensorPolicyFromFeed,
    sensorCountdownAction,
    targetZone,
    refresh,
    refreshIfActive,
    refreshHealth,
    updateCursor,
    openWebClientQr,
    hasOpenModal,
    closeAllModals,
    get activeTab() {
      return activeTab;
    },
  };
}
