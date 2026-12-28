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
} from './logic.js';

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
        if (!adminState.busy) adminLoadAll();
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
    const tag = document.activeElement?.tagName;
    if (tag === 'INPUT' || tag === 'SELECT' || tag === 'TEXTAREA') return;
    const i = Number(ev.key);
    if (i >= 1 && i <= TABS.length) setTab(TABS[i - 1]);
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

  const OP_DEFAULT_HOST = (globalThis.location?.hostname === '127.0.0.1')
    ? '127.0.0.1' : 'localhost';
  const OP_DEFAULT_BRIDGE = `http://${OP_DEFAULT_HOST}:9445`;
  const OP_BUTTONS = ['op-login', 'op-logout', 'op-ping', 'op-fleet-start', 'op-fleet-stop', 'op-publish', 'op-update', 'op-all-clear', 'op-retry-demo', 'op-cancel', 'op-rollcall-btn', 'op-report-html', 'op-report-csv'];
  const BRIDGE_BASE = (() => {
    let override = '';
    try {
      override = new URLSearchParams(globalThis.location?.search ?? '').get('bridge')?.trim() ?? '';
    } catch { /* keep default */ }
    return (override || OP_DEFAULT_BRIDGE).replace(/\/+$/, '');
  })();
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
    const timer = setTimeout(() => controller.abort(), 15000);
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
    try {
      opState.stats = await opFetch('/api/fleet/stats');
      renderOperator();
      opLogLine(`${t('operator.fleetStats')} · ${JSON.stringify(opState.stats)}`);
    } catch (err) {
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
    const data = await opRequest('/api/fleet/start', body);
    opLogLine(t('operator.logFleetStartOk', {
      count,
      data: data ? ` · ${JSON.stringify(data)}` : '',
    }), 'ok');
    await opShowStats();
  }));

  $('op-fleet-stop').addEventListener('click', () => opWithBusy(t('operator.fleetStop'), async () => {
    const data = await opRequest('/api/fleet/stop', {});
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
    approve: '/api/admin/grants/approve',
    revoke: '/api/admin/grants/revoke',
    enroll: '/api/admin/devices/enroll',
    toggleDevice: '/api/admin/devices/toggle',
    toggleUser: '/api/admin/users/toggle',
  };
  const ADMIN_SENSITIVE_RE = /(pass(word|hash)?|secret|credential|token|authorization)/i;
  const adminState = {
    loaded: false, busy: false, token: null, formSeeded: false,
    overview: null, fleet: null, users: [], grants: [], devices: [], devicesTotal: 0, devicesTruncated: false, audit: [],
    auditVerify: null,
    status: { key: 'admin.idle', kind: '', vars: undefined },
  };
  let adminDevicesSearchTimer = null;
  let adminDevicesSearchPending = false;

  function renderAdminSession() {
    const logoutBtn = $('admin-logout');
    if (logoutBtn) logoutBtn.disabled = adminState.busy || !adminClient.hasToken();
  }

  function clearAdminViewForSignOut() {
    if (adminDevicesSearchTimer !== null) {
      clearTimeout(adminDevicesSearchTimer);
      adminDevicesSearchTimer = null;
    }
    adminDevicesSearchPending = false;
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
    for (const id of ['admin-overview-refresh', 'admin-grants-refresh', 'admin-devices-refresh', 'admin-audit-refresh', 'admin-audit-verify', 'admin-grant-submit', 'admin-enroll-submit']) {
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
        const enabled = u.enabled === true || u.enabled === 1;
        for (const value of [
          uname,
          adminText(adminPick(u, ['role', 'authority'])),
          adminBool(u.enabled),
          adminText(adminPick(u, ['created_at', 'createdAt'])),
        ]) {
          const td = document.createElement('td');
          td.textContent = value;
          tr.append(td);
        }
        const act = document.createElement('td');
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'admin-row-btn';
        btn.textContent = enabled ? t('admin.toggle.disable') : t('admin.toggle.enable');
        btn.dataset.userToggle = uname;
        btn.dataset.nextEnabled = enabled ? '0' : '1';
        act.append(btn);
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
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'admin-row-btn';
        btn.textContent = enabled ? t('admin.toggle.disable') : t('admin.toggle.enable');
        btn.dataset.deviceToggle = d.deviceCode;
        btn.dataset.nextEnabled = enabled ? '0' : '1';
        act.append(btn);
        tr.append(act);
        return tr;
      }),
    );
    if (!rows.length) adminEmptyRow(tbody, 5, t('admin.devices.empty'));
  }

  function adminRenderFloorOptions() {
    const sel = $('admin-grant-floor');
    if (!sel) return;
    const prev = sel.value;
    const floors = opState.floors;
    const opts = [];
    const allOpt = document.createElement('option');
    allOpt.value = '';
    allOpt.textContent = t('admin.grants.allFloors');
    opts.push(allOpt);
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
    const raw = Number($('admin-audit-limit').value);
    return Number.isFinite(raw) ? Math.max(1, Math.min(500, Math.trunc(raw))) : 50;
  }

  function adminRenderAudit() {
    const tbody = $('admin-audit-table').querySelector('tbody');
    const action = $('admin-audit-action').value;
    const outcome = $('admin-audit-outcome').value;
    const rows = adminState.audit.filter((row) => {
      const a = String(adminPick(row, ['action']) ?? '').toUpperCase();
      const o = String(adminPick(row, ['outcome', 'result']) ?? '').toUpperCase();
      return (action === 'ALL' || a === action) && (outcome === 'ALL' || o === outcome);
    }).slice(0, adminAuditLimit());
    tbody.replaceChildren(
      ...rows.map((row) => {
        const tr = document.createElement('tr');
        const result = String(adminPick(row, ['outcome', 'result']) ?? '').toUpperCase();
        if (/DENIED|FORBIDDEN|CONFLICT|FAILED|FAIL|ERROR|REJECT/.test(result)) tr.className = 'admin-audit-bad';
        for (const value of [
          adminText(adminPick(row, ['occurred_at', 'occurredAt', 'ts'])),
          adminText(adminPick(row, ['actor', 'actor_id', 'actorId'])),
          adminText(adminPick(row, ['action'])),
          adminText(adminPick(row, ['scope'])),
          adminText(adminPick(row, ['outcome', 'result'])),
        ]) {
          const td = document.createElement('td');
          td.textContent = value;
          tr.append(td);
        }
        return tr;
      }),
    );
    if (!rows.length) adminEmptyRow(tbody, 5, t('admin.audit.empty'));
    $('admin-audit-count').textContent = t('admin.audit.count', { count: rows.length });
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
    const params = new URLSearchParams();
    if ($('admin-audit-action').value !== 'ALL') params.set('action', $('admin-audit-action').value);
    if ($('admin-audit-outcome').value !== 'ALL') params.set('outcome', $('admin-audit-outcome').value);
    params.set('limit', String(adminAuditLimit()));
    const data = await adminFetch(`${ADMIN_ENDPOINTS.audit}?${params.toString()}`);
    adminState.audit = adminRows(data, ['audit', 'auditEvents', 'events', 'rows']);
    renderAdmin();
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
    const results = await Promise.allSettled([adminLoadOverview(), adminLoadGrants(), adminLoadDevices(), adminLoadAudit()]);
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
    }
  }

  async function adminSingle(loader, path) {
    if (adminState.busy) return;
    adminState.busy = true;
    adminButtonsDisabled(true);
    for (const id of ['admin-audit-action', 'admin-audit-outcome', 'admin-audit-limit']) {
      const el = $(id);
      if (el) el.disabled = true;
    }
    adminSetStatus('admin.loading');
    try {
      await loader();
      adminSetStatus('admin.ok', 'ok');
    } catch (err) {
      const info = adminErrorState(err, path);
      adminSetStatus(info.key, 'error', info.vars);
    } finally {
      adminState.busy = false;
      adminButtonsDisabled(false);
      for (const id of ['admin-audit-action', 'admin-audit-outcome', 'admin-audit-limit']) {
        const el = $(id);
        if (el) el.disabled = false;
      }
      renderAdmin();
      flushPendingAdminDeviceSearch();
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
  $('admin-audit-refresh').addEventListener('click', () => adminLoadAll());
  $('admin-audit-verify')?.addEventListener('click', () => adminSingle(adminVerifyAuditChain, 'audit/verify'));

  $('admin-users-table').querySelector('tbody').addEventListener('click', async (ev) => {
    const btn = ev.target.closest?.('button[data-user-toggle]');
    if (!btn || adminState.busy) return;
    await adminSingle(async () => {
      await adminFetch(ADMIN_ENDPOINTS.toggleUser, {
        username: btn.dataset.userToggle,
        enabled: btn.dataset.nextEnabled === '1',
      });
      await adminFetchAll();
    }, 'users/toggle');
  });

  $('admin-devices-table')?.querySelector('tbody').addEventListener('click', async (ev) => {
    const btn = ev.target.closest?.('button[data-device-toggle]');
    if (!btn || adminState.busy) return;
    await adminSingle(async () => {
      await adminFetch(ADMIN_ENDPOINTS.toggleDevice, {
        deviceCode: btn.dataset.deviceToggle,
        enabled: btn.dataset.nextEnabled === '1',
      });
      await adminFetchAll();
    }, 'devices/toggle');
  });

  $('admin-enroll-form')?.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    const deviceCode = $('admin-enroll-code').value.trim();
    const floorNumber = Number($('admin-enroll-floor').value);
    const zoneCode = $('admin-enroll-zone').value;
    if (!deviceCode) return;
    await adminSingle(async () => {
      const res = await adminFetch(ADMIN_ENDPOINTS.enroll, { deviceCode, floorNumber, zoneCode });
      const box = $('admin-enroll-secret');
      if (box && res?.oneTimeSecret) {
        box.hidden = false;
        box.textContent = `${t('admin.devices.secretOnce', { code: deviceCode })}: ${res.oneTimeSecret}`;
      }
      await adminFetchAll();
    }, 'devices/enroll');
  });
  for (const id of ['admin-audit-action', 'admin-audit-outcome', 'admin-audit-limit']) {
    $(id).addEventListener('change', () => adminSingle(adminLoadAudit, 'audit'));
  }

  $('admin-grant-form').addEventListener('submit', (ev) => {
    ev.preventDefault();
    const targetUsername = $('admin-grant-username').value.trim();
    const bId = $('admin-grant-building').value.trim() || buildingId;
    const floorValue = $('admin-grant-floor').value;
    if (!targetUsername || !bId) {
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
    adminGrant('approve', adminGrantBody(payload));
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
    adminRenderDevices();
    adminRenderAuditVerify();
    renderAdminSession();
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
    get activeTab() {
      return activeTab;
    },
  };
}
