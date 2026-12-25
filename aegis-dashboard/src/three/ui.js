// ---------------------------------------------------------------------------
// AEGIS Tower B01 — digital twin HUD (ui.js)
// DOM overlay per src/three/CONTRACT.md: status legend, floor selector,
// view toggles, zone tooltip, title bar + SIMULATION badge. Dark glassmorphism
// matching src/styles.css. Fully self-contained: creates its own DOM + <style>,
// no dependency on main.js and no scene geometry (group is an empty Group).
//
// build(ctx) -> { group, setStatus, bindCamera, showTooltip, hideTooltip, dispose }
//   ctx = { THREE, config, materials, root, helpers }
//   - helpers.uiHost: optional mount container (default: document.body)
//   - helpers.onFloorChange({ floor, floorNumber }) / helpers.onViewChange(view):
//     optional callbacks (floor is 0-based index, null = all floors)
//   - setStatus(status): live status/1 model (floors[].zones[]) -> legend counts
//     + per-floor worst-severity dots on the floor selector
//   - bindCamera(cameraApi): buttons call the first available method:
//       floor i (0-based): focusFloor | setFloor | flyToFloor | isolateFloor (i)
//       all floors:        showAll | showAllFloors | resetView | reset ()
//       view id:           setView | setMode (id), else cameraApi[id]()
//     Every click also emits a window CustomEvent — 'aegis-ui:floor'
//     (detail { floor, floorNumber }) and 'aegis-ui:view' (detail { view }) —
//     so the assembler can wire camera/lighting modules without coupling.
//   - showTooltip(zoneData, x, y): x/y are viewport (client) coords; zoneData is
//     a status/1 zone { zoneCode, devicesTotal, online, received, acknowledged,
//     failed, severity }. hideTooltip() hides it.
//   - dispose(): removes DOM, injected style, observers and listeners.
//
// Node-safe: importing this module never touches the DOM; build() returns a
// no-op API when `document` is undefined (dynamic-import verified).
// The HUD auto-hides when body[data-tab] != 'twin' (dashboard tab switch) and
// measures #hud-top / #hud-foot so it never overlaps the existing chrome.
// ---------------------------------------------------------------------------

import { BUILDING, STATUS_COLORS, zoneCode } from './config.js';
import { t, subscribe } from '../i18n.js';
import { resolveZoneVisualState, zoneLabelFor, parseZoneCode, readEcoGpuPref, writeEcoGpuPref } from '../logic.js';

const ROOT_ID = 'at3-hud';
const STYLE_ID = 'at3-hud-style';
const SEVS = ['online', 'info', 'warning', 'critical', 'offline'];
const SEV_RANK = { online: 0, offline: 1, info: 1.5, warning: 2, critical: 3 };
const RANK_MAP = [
  [0, 'online'],
  [1, 'offline'],
  [1.5, 'info'],
  [2, 'warning'],
  [3, 'critical'],
];
const sevForRank = (r) => RANK_MAP.find(([val]) => val === r)?.[1] ?? 'offline';
const VIEWS = [
  { id: 'overview', key: 'view.overview', glyph: '▦' },
  { id: 'cutaway', key: 'view.cutaway', glyph: '◧' },
  { id: 'explode', key: 'view.explode', glyph: '✳' },
  { id: 'night', key: 'view.night', glyph: '☾' },
];

const hex = (n) => `#${(Number(n) >>> 0).toString(16).padStart(6, '0')}`;
const fmt = (v) => (typeof v === 'number' && Number.isFinite(v) ? v.toLocaleString('en-US') : '–');
const floorLabel = (i) => `F${String(i + 1).padStart(2, '0')}`;

const CSS = `
.at3-root{position:fixed;inset:0;z-index:6;pointer-events:none;
  font-family:"Inter","Segoe UI",system-ui,-apple-system,sans-serif;
  color:var(--text,#dbe4f5);--at3-top:74px;--at3-bottom:44px;--at3-accent:#38bdf8;
  --at3-glass:rgba(13,19,38,.72);--at3-line:rgba(120,140,190,.22);--at3-muted:var(--muted,#8fa0c2);}
.at3-root[hidden]{display:none!important}
.at3-root .at3-card{background:linear-gradient(160deg,rgba(38,50,84,.5),rgba(13,19,38,.18)),var(--at3-glass);
  border:1px solid var(--at3-line);border-radius:14px;
  backdrop-filter:blur(14px) saturate(1.4);-webkit-backdrop-filter:blur(14px) saturate(1.4);
  box-shadow:0 10px 34px rgba(2,6,18,.5),inset 0 1px 0 rgba(190,210,255,.08);}
.at3-root .at3-card-head{margin:0;font-size:10px;font-weight:700;text-transform:uppercase;
  letter-spacing:1.6px;color:var(--at3-muted);display:flex;align-items:center;justify-content:space-between;gap:6px;}
.at3-root .at3-pill{background:rgba(120,140,190,.18);border-radius:999px;padding:1px 8px;
  font-size:10px;font-weight:600;color:var(--text,#dbe4f5);font-variant-numeric:tabular-nums;}

/* --- title bar --- */
.at3-root .at3-title{position:absolute;top:var(--at3-top);left:14px;padding:10px 14px;
  display:flex;flex-direction:column;gap:3px;max-width:min(460px,calc(100vw - 28px));pointer-events:none;}
.at3-root .at3-title-row{display:flex;align-items:center;gap:10px;}
.at3-root .at3-logo{width:20px;height:20px;flex:none;color:var(--at3-accent);
  filter:drop-shadow(0 0 6px rgba(56,189,248,.5));}
.at3-root .at3-title-text{margin:0;font-size:14.5px;font-weight:800;letter-spacing:2.2px;white-space:nowrap;
  text-shadow:0 1px 8px rgba(2,6,18,.6);}
.at3-root .at3-badge{display:inline-flex;align-items:center;gap:6px;font-size:9.5px;font-weight:800;
  letter-spacing:1.6px;color:var(--at3-accent);border:1px solid rgba(56,189,248,.55);
  background:rgba(56,189,248,.1);padding:3px 9px;border-radius:999px;white-space:nowrap;}
.at3-root .at3-badge-dot{width:6px;height:6px;border-radius:50%;background:var(--at3-accent);
  box-shadow:0 0 8px var(--at3-accent);animation:at3-pulse 1.6s ease-in-out infinite;}
.at3-root .at3-sub{font-size:10px;color:var(--at3-muted);letter-spacing:.9px;text-transform:uppercase;}
@keyframes at3-pulse{50%{opacity:.3}}

/* --- floor selector --- */
.at3-root .at3-floors{position:absolute;top:calc(var(--at3-top) + 76px);left:14px;width:134px;
  padding:10px;display:flex;flex-direction:column;gap:7px;pointer-events:auto;
  max-height:calc(100vh - var(--at3-top) - var(--at3-bottom) - 246px);}
.at3-root .at3-floor-list{display:flex;flex-direction:column;gap:3px;overflow-y:auto;padding-right:2px;
  scrollbar-width:thin;scrollbar-color:rgba(120,140,190,.35) transparent;}
.at3-root .at3-floor-list::-webkit-scrollbar{width:5px}
.at3-root .at3-floor-list::-webkit-scrollbar-thumb{background:rgba(120,140,190,.35);border-radius:3px}
.at3-root .at3-floor-btn{display:flex;align-items:center;justify-content:space-between;gap:8px;width:100%;
  padding:5px 9px;font:inherit;font-size:11.5px;font-weight:700;letter-spacing:.8px;
  font-variant-numeric:tabular-nums;color:var(--text,#dbe4f5);background:rgba(120,140,190,.07);
  border:1px solid transparent;border-radius:8px;cursor:pointer;
  transition:background .15s,border-color .15s,color .15s;}
.at3-root .at3-floor-btn:hover{background:rgba(120,140,190,.22)}
.at3-root .at3-floor-btn[aria-pressed="true"]{background:rgba(56,189,248,.16);
  border-color:rgba(56,189,248,.6);color:var(--at3-accent);}
.at3-root .at3-floor-btn[data-floor="all"]{margin-bottom:4px;background:rgba(120,140,190,.14);}
.at3-root .at3-floor-dot{width:8px;height:8px;border-radius:50%;flex:none;background:#64748b;}

/* --- legend --- */
.at3-root .at3-legend{position:absolute;left:14px;bottom:var(--at3-bottom);width:236px;
  padding:10px 12px;pointer-events:none;}
.at3-root .at3-legend-grid{display:flex;flex-direction:column;gap:5px;margin-top:8px;}
.at3-root .at3-legend-item{display:flex;align-items:center;gap:7px;font-size:11px;color:var(--at3-muted);}
.at3-root .at3-sw{width:10px;height:10px;border-radius:3px;flex:none;}
.at3-root .at3-legend-count{margin-left:auto;font-weight:700;color:var(--text,#dbe4f5);
  font-variant-numeric:tabular-nums;}

/* --- view toggles --- */
.at3-root .at3-views{position:absolute;left:50%;transform:translateX(-50%);bottom:calc(var(--at3-bottom) + 4px);
  display:flex;gap:4px;padding:5px;border-radius:999px;pointer-events:auto;}
.at3-root .at3-view-btn{display:inline-flex;align-items:center;gap:6px;border:0;background:transparent;
  color:var(--at3-muted);font:inherit;font-size:11px;font-weight:700;letter-spacing:1.1px;
  text-transform:uppercase;padding:7px 14px;border-radius:999px;cursor:pointer;white-space:nowrap;
  transition:background .15s,color .15s,box-shadow .15s;}
.at3-root .at3-view-btn:hover{color:var(--text,#dbe4f5);background:rgba(120,140,190,.16)}
.at3-root .at3-view-btn[aria-pressed="true"]{background:rgba(56,189,248,.18);color:var(--at3-accent);
  box-shadow:inset 0 0 0 1px rgba(56,189,248,.45);}
.at3-root .at3-views-sep{width:1px;align-self:stretch;margin:5px 2px;background:var(--at3-line);}
.at3-root .at3-eco-btn[aria-pressed="true"]{background:rgba(34,197,94,.18);color:#4ade80;
  box-shadow:inset 0 0 0 1px rgba(34,197,94,.45);}
.at3-root .at3-view-glyph{font-size:12px;line-height:1;}

/* --- zone tooltip --- */
.at3-root .at3-tooltip{position:absolute;z-index:30;min-width:236px;max-width:310px;padding:10px 12px;
  border-radius:12px;pointer-events:none;font-size:11.5px;
  background:linear-gradient(160deg,rgba(38,50,84,.65),rgba(13,19,38,.3)),var(--at3-glass);
  border:1px solid var(--at3-line);backdrop-filter:blur(14px) saturate(1.4);
  -webkit-backdrop-filter:blur(14px) saturate(1.4);
  box-shadow:0 12px 38px rgba(2,6,18,.55),inset 0 1px 0 rgba(190,210,255,.08);
  animation:at3-tt .12s ease;}
.at3-root .at3-tooltip[hidden]{display:none!important}
.at3-root .at3-tt-head{display:flex;align-items:center;justify-content:space-between;gap:8px;margin-bottom:3px;}
.at3-root .at3-tt-code{font-weight:800;font-size:13px;letter-spacing:1.2px;}
.at3-root .at3-tt-room{font-size:11.5px;font-weight:600;color:#e2ecff;margin-bottom:7px;line-height:1.3;}
.at3-root .at3-tt-chip{font-size:9px;font-weight:800;letter-spacing:1.2px;text-transform:uppercase;
  padding:2px 8px;border-radius:999px;border:1px solid currentColor;background:rgba(11,16,32,.4);}
.at3-root .at3-tt-bar{height:5px;border-radius:3px;background:rgba(120,140,190,.16);overflow:hidden;margin-bottom:8px;}
.at3-root .at3-tt-fill{height:100%;border-radius:3px;transition:width .2s ease;}
.at3-root .at3-tt-rows{display:grid;grid-template-columns:auto 1fr;gap:3px 12px;}
.at3-root .at3-tt-k{color:var(--at3-muted);}
.at3-root .at3-tt-v{text-align:right;font-weight:700;font-variant-numeric:tabular-nums;}
.at3-root .at3-tt-alert{margin-top:8px;padding:6px 8px;border-radius:8px;font-size:11px;line-height:1.35;
  border-left:3px solid rgba(120,140,190,.45);background:rgba(120,140,190,.1);color:var(--text,#dbe4f5);}
.at3-root .at3-tt-alert.is-critical{border-left-color:#ef4444;background:rgba(239,68,68,.16);color:#fecaca;}
.at3-root .at3-tt-alert.is-warning{border-left-color:#facc15;background:rgba(250,204,21,.14);color:#fef08a;}
.at3-root .at3-tt-alert.is-info{border-left-color:#38bdf8;background:rgba(56,189,248,.14);color:#bae6fd;}
.at3-root .at3-tt-alert.is-clear{border-left-color:#22c55e;background:rgba(34,197,94,.14);color:#bbf7d0;}
.at3-root .at3-tt-hint{margin-top:6px;font-size:10px;color:var(--at3-muted);letter-spacing:.3px;}
.at3-root .at3-bad{color:#ef4444}
.at3-root .at3-warn{color:#facc15}
.at3-root .at3-good{color:#22c55e}
.at3-root .at3-info{color:#38bdf8}
@keyframes at3-tt{from{opacity:0;transform:translateY(3px)}to{opacity:1;transform:none}}

/* --- selected room quick-action card (click 3D zone -> Target in Operator) --- */
.at3-root .at3-sel{position:absolute;left:50%;transform:translateX(-50%);bottom:calc(var(--at3-bottom) + 58px);
  width:min(420px,calc(100vw - 28px));padding:10px 12px;pointer-events:auto;z-index:25;
  display:flex;flex-direction:column;gap:6px;animation:at3-tt .15s ease;}
.at3-root .at3-sel[hidden]{display:none!important}
.at3-root .at3-sel-head{display:flex;align-items:center;justify-content:space-between;gap:8px;}
.at3-root .at3-sel-title{display:flex;align-items:center;gap:8px;min-width:0;}
.at3-root .at3-sel-room{font-size:12px;font-weight:700;color:#e2ecff;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;}
.at3-root .at3-sel-meta{font-size:11px;color:var(--at3-muted);display:flex;flex-wrap:wrap;gap:6px 12px;font-variant-numeric:tabular-nums;}
.at3-root .at3-sel-actions{display:flex;align-items:center;gap:6px;flex-wrap:wrap;margin-top:2px;}
.at3-root .at3-sel-btn{border:1px solid rgba(120,140,190,.35);background:rgba(120,140,190,.14);color:var(--text,#dbe4f5);
  font:inherit;font-size:11.5px;font-weight:700;padding:6px 11px;border-radius:8px;cursor:pointer;transition:background .15s;}
.at3-root .at3-sel-btn:hover{background:rgba(120,140,190,.28);}
.at3-root .at3-sel-btn-primary{background:rgba(220,38,38,.88);border-color:#ef4444;color:#fff;}
.at3-root .at3-sel-btn-primary:hover{background:#b91c1c;}
.at3-root .at3-sel-close{margin-left:auto;border:0;background:transparent;color:var(--at3-muted);font-size:14px;
  cursor:pointer;padding:2px 6px;border-radius:6px;}
.at3-root .at3-sel-close:hover{background:rgba(120,140,190,.2);color:var(--text,#dbe4f5);}

/* --- mid-width: lift view bar above the bottom-left legend --- */
@media (min-width:761px) and (max-width:1020px){
  .at3-root .at3-views{bottom:calc(var(--at3-bottom) + 166px);}
  .at3-root .at3-sel{bottom:calc(var(--at3-bottom) + 220px);}
}

/* --- small screens: stack the HUD under the header, keep the bottom free --- */
@media (max-width:760px){
  .at3-root .at3-sel{bottom:var(--at3-bottom);}
  .at3-root .at3-title{left:8px;right:8px;max-width:none;padding:8px 12px;}
  .at3-root .at3-title-text{font-size:12px;letter-spacing:1.4px;white-space:normal;}
  .at3-root .at3-sub{display:none;}
  .at3-root .at3-floors{top:calc(var(--at3-top) + var(--at3-m1,50px));left:8px;right:8px;width:auto;
    max-height:none;padding:8px;}
  .at3-root .at3-floor-list{flex-direction:row;overflow-x:auto;overflow-y:hidden;gap:4px;padding-bottom:2px;}
  .at3-root .at3-floor-btn{width:auto;min-width:48px;flex:none;justify-content:center;gap:5px;padding:5px 8px;}
  .at3-root .at3-floor-btn[data-floor="all"]{margin-bottom:0;}
  .at3-root .at3-views{top:calc(var(--at3-top) + var(--at3-m2,122px));bottom:auto;left:8px;right:8px;transform:none;
    justify-content:center;flex-wrap:wrap;border-radius:14px;}
  .at3-root .at3-view-btn{padding:6px 10px;font-size:10px;}
  .at3-root .at3-legend{top:calc(var(--at3-top) + var(--at3-m3,172px));bottom:auto;left:8px;right:8px;width:auto;padding:8px 12px;}
  .at3-root .at3-legend-grid{flex-direction:row;flex-wrap:wrap;gap:6px 10px;margin-top:6px;}
  .at3-root .at3-legend-item{font-size:10px;gap:4px;}
}

@media (prefers-reduced-motion:reduce){
  .at3-root .at3-badge-dot{animation:none}
  .at3-root .at3-tooltip{animation:none}
  .at3-root .at3-floor-btn,.at3-root .at3-view-btn,.at3-root .at3-tt-fill{transition:none}
}
`;

const LOGO_SVG =
  '<svg class="at3-logo" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">' +
  '<rect x="6" y="3" width="12" height="18" rx="1.5"/>' +
  '<path d="M6 7.5h12M6 12h12M6 16.5h12M12 3v18"/>' +
  '<path d="M3.5 21h17" stroke-linecap="round"/></svg>';

/** Create an element with class + text in one call. */
function el(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

export function build(ctx = {}) {
  // Empty scene group — the HUD lives in the DOM, not in the 3D scene.
  const THREE = ctx.THREE ?? null;
  const group = typeof THREE?.Group === 'function'
    ? new THREE.Group()
    : { name: ROOT_ID, children: [], add() {}, remove() {} };
  group.name = ROOT_ID;
  if (typeof ctx.root?.add === 'function') ctx.root.add(group);

  const noop = {
    group, setStatus() {}, bindCamera() {}, showTooltip() {}, hideTooltip() {},
    selectZone() {}, clearSelection() {}, getEcoMode: () => true, setEcoMode: (v) => Boolean(v), dispose() {},
  };
  if (typeof document === 'undefined') return noop; // Node / SSR guard

  // --- mount -----------------------------------------------------------------
  const helpers = ctx.helpers ?? {};
  const host = typeof helpers.uiHost?.appendChild === 'function' ? helpers.uiHost : (document.body ?? document.documentElement);
  document.getElementById(ROOT_ID)?.remove(); // idempotent re-build
  document.getElementById(STYLE_ID)?.remove();
  const style = document.createElement('style');
  style.id = STYLE_ID;
  style.textContent = CSS;
  document.head.appendChild(style);

  const root = el('div', 'at3-root');
  root.id = ROOT_ID;
  if (host !== document.body) root.style.position = 'absolute';
  host.appendChild(root);

  let disposed = false;
  let cameraApi = null;
  let lastStatus = null;
  let selectedZone = null;
  let selectedFloor = null;
  let lastTooltipArgs = null;
  let ecoGpu = typeof helpers.ecoGpu === 'boolean' ? helpers.ecoGpu : readEcoGpuPref();
  const viewState = { cutaway: false, explode: false, night: false };
  const sevLabels = {};
  const ttLabels = {};
  const viewLabels = new Map();
  const sevLabel = (sev) => (SEVS.includes(sev) ? t(`sev.${sev}`) : String(sev ?? '').toUpperCase());

  // --- title bar ---------------------------------------------------------------
  const title = el('section', 'at3-card at3-title');
  const titleRow = el('div', 'at3-title-row');
  const logoWrap = el('span');
  logoWrap.innerHTML = LOGO_SVG; // static markup, no user data
  const titleText = el('h1', 'at3-title-text', '');
  const badge = el('span', 'at3-badge');
  const badgeText = document.createTextNode('');
  badge.append(el('span', 'at3-badge-dot'), badgeText);
  titleRow.append(logoWrap.firstChild, titleText, badge);
  const sub = el('div', 'at3-sub', '');
  title.append(titleRow, sub);
  root.appendChild(title);

  // --- floor selector (ALL + F10..F01, worst-severity dot per floor) ------------
  const floorsCard = el('section', 'at3-card at3-floors');
  const floorsHead = el('h2', 'at3-card-head', '');
  floorsCard.append(floorsHead);
  const floorList = el('div', 'at3-floor-list');
  floorList.setAttribute('role', 'group');
  const floorBtns = new Map(); // 'all' | 0-based index -> { btn, dot }

  function makeFloorBtn(key) {
    const btn = el('button', 'at3-floor-btn');
    btn.type = 'button';
    btn.dataset.floor = String(key);
    btn.setAttribute('aria-pressed', String(key === 'all'));
    const dot = el('span', 'at3-floor-dot');
    const label = el('span', 'at3-floor-label', '');
    btn.append(label, dot);
    btn.addEventListener('click', () => selectFloor(key === 'all' ? null : Number(key)));
    floorList.appendChild(btn);
    floorBtns.set(key, { btn, dot, label });
  }
  makeFloorBtn('all');
  for (let i = BUILDING.floors - 1; i >= 0; i--) makeFloorBtn(i);
  floorsCard.appendChild(floorList);
  root.appendChild(floorsCard);

  // --- legend (live zone counts per severity) -----------------------------------
  const legend = el('section', 'at3-card at3-legend');
  const legendHead = el('h2', 'at3-card-head');
  const legendLabel = el('span', null, '');
  const legendTotal = el('span', 'at3-pill', '0');
  legendHead.append(legendLabel, legendTotal);
  const legendGrid = el('div', 'at3-legend-grid');
  const countEls = {};
  for (const s of SEVS) {
    const item = el('div', 'at3-legend-item');
    const sw = el('i', 'at3-sw');
    const c = hex(STATUS_COLORS[s]);
    sw.style.background = c;
    sw.style.boxShadow = `0 0 7px ${c}66`;
    const count = el('span', 'at3-legend-count', '0');
    countEls[s] = count;
    const label = el('span', null, '');
    sevLabels[s] = label;
    item.append(sw, label, count);
    legendGrid.appendChild(item);
  }
  legend.append(legendHead, legendGrid);
  root.appendChild(legend);

  // --- view toggles ---------------------------------------------------------------
  const viewsBar = el('nav', 'at3-card at3-views');
  const viewBtns = new Map();
  for (const v of VIEWS) {
    const btn = el('button', 'at3-view-btn');
    btn.type = 'button';
    btn.dataset.view = v.id;
    btn.setAttribute('aria-pressed', String(v.id === 'overview'));
    const label = el('span', null, '');
    btn.append(el('span', 'at3-view-glyph', v.glyph), label);
    btn.addEventListener('click', () => selectView(v.id));
    viewsBar.appendChild(btn);
    viewBtns.set(v.id, btn);
    viewLabels.set(v.id, { btn, label, key: v.key });
  }
  const viewsSep = el('span', 'at3-views-sep');
  viewsSep.setAttribute('aria-hidden', 'true');
  const ecoBtn = el('button', 'at3-view-btn at3-eco-btn');
  ecoBtn.type = 'button';
  ecoBtn.dataset.eco = 'toggle';
  ecoBtn.setAttribute('aria-pressed', String(ecoGpu));
  const ecoLabel = el('span', null, '');
  ecoBtn.append(el('span', 'at3-view-glyph', '⚡'), ecoLabel);
  ecoBtn.addEventListener('click', () => setEcoMode(!ecoGpu, true));
  viewsBar.append(viewsSep, ecoBtn);
  root.appendChild(viewsBar);

  function syncEcoButton() {
    ecoBtn.setAttribute('aria-pressed', String(ecoGpu));
    ecoLabel.textContent = t('view.ecoGpu');
    ecoBtn.title = t(ecoGpu ? 'hud.ecoGpuTitleOn' : 'hud.ecoGpuTitleOff');
  }

  function setEcoMode(next, emit = false) {
    if (disposed) return ecoGpu;
    ecoGpu = Boolean(next);
    writeEcoGpuPref(ecoGpu);
    syncEcoButton();
    if (emit) {
      try { helpers.onEcoChange?.(ecoGpu); } catch (err) { console.warn('[at3-hud] onEcoChange failed:', err); }
      window.dispatchEvent(new CustomEvent('aegis-ui:eco', { detail: { eco: ecoGpu } }));
    }
    return ecoGpu;
  }

  // --- zone tooltip ----------------------------------------------------------------
  const tt = el('div', 'at3-tooltip');
  tt.id = 'at3-tooltip';
  tt.hidden = true;
  tt.setAttribute('role', 'tooltip');
  const ttHead = el('div', 'at3-tt-head');
  const ttCode = el('span', 'at3-tt-code', '–');
  const ttChip = el('span', 'at3-tt-chip', '–');
  ttHead.append(ttCode, ttChip);
  const ttRoom = el('div', 'at3-tt-room', '');
  const ttBar = el('div', 'at3-tt-bar');
  const ttFill = el('div', 'at3-tt-fill');
  ttBar.appendChild(ttFill);
  const ttRows = el('div', 'at3-tt-rows');
  const ttVals = {};
  for (const [key, labelKey] of [
    ['onlineTotal', 'tooltip.onlineTotal'], ['received', 'tooltip.received'],
    ['acknowledged', 'tooltip.acknowledged'], ['userAck', 'tooltip.userAck'],
    ['failed', 'tooltip.failed'], ['unacked', 'tooltip.unacked'],
  ]) {
    const v = el('span', 'at3-tt-v', '–');
    const k = el('span', 'at3-tt-k', '');
    ttVals[key] = v;
    ttLabels[key] = { node: k, key: labelKey };
    ttRows.append(k, v);
  }
  const ttAlert = el('div', 'at3-tt-alert', '');
  const ttHint = el('div', 'at3-tt-hint', '');
  tt.append(ttHead, ttRoom, ttBar, ttRows, ttAlert, ttHint);
  root.appendChild(tt);

  // --- selected zone quick-action card (click 3D room -> Target in Operator) --------
  const selCard = el('section', 'at3-card at3-sel');
  selCard.id = 'at3-selected-zone';
  selCard.hidden = true;
  const selHead = el('div', 'at3-sel-head');
  const selTitle = el('div', 'at3-sel-title');
  const selCode = el('span', 'at3-tt-code', '–');
  const selRoom = el('span', 'at3-sel-room', '');
  const selChip = el('span', 'at3-tt-chip', '–');
  selTitle.append(selCode, selRoom);
  const selClose = el('button', 'at3-sel-close', '✕');
  selClose.type = 'button';
  selHead.append(selTitle, selChip, selClose);
  const selMeta = el('div', 'at3-sel-meta', '');
  const selAlert = el('div', 'at3-tt-alert', '');
  const selActions = el('div', 'at3-sel-actions');
  const selTargetBtn = el('button', 'at3-sel-btn at3-sel-btn-primary', '');
  selTargetBtn.type = 'button';
  const selFocusBtn = el('button', 'at3-sel-btn', '');
  selFocusBtn.type = 'button';
  selActions.append(selTargetBtn, selFocusBtn);
  selCard.append(selHead, selMeta, selAlert, selActions);
  root.appendChild(selCard);

  function renderSelectedCard() {
    if (!selectedZone) {
      selCard.hidden = true;
      return;
    }
    const z = selectedZone;
    const code = z.zoneCode ?? 'ZONE';
    const parsed = parseZoneCode(code);
    const floorNumber = Number.isFinite(z.floorNumber) ? z.floorNumber : (parsed?.floorNumber ?? null);
    const room = zoneLabelFor(code, z.zoneLabel);
    const vis = resolveZoneVisualState(z, lastStatus?.activeAlerts);
    const sev = vis.severity;
    const c = hex(STATUS_COLORS[sev] ?? STATUS_COLORS.offline);

    selCode.textContent = code;
    selRoom.textContent = room ? `· ${room}` : '';
    selChip.textContent = vis.allClear ? t('sev.allClear') : sevLabel(sev);
    selChip.style.color = c;

    const total = Number(z.devicesTotal) || 0;
    const online = Number(z.online) || 0;
    const pa = vis.primaryAlert;
    const userAckText = (pa && typeof pa.targeted === 'number' && pa.targeted > 0)
      ? `${fmt(pa.userAcknowledged ?? 0)}/${fmt(pa.targeted)}`
      : fmt(z.userAcknowledged ?? 0);
    selMeta.textContent = `${t('tooltip.onlineTotal')}: ${fmt(online)}/${fmt(total)} · ${t('tooltip.userAck')}: ${userAckText} · ${t('tooltip.failed')}: ${fmt(z.failed ?? 0)}`;

    renderAlertBox(selAlert, vis);
    selFocusBtn.hidden = !(floorNumber >= 1 && floorNumber <= BUILDING.floors);
    selCard.hidden = false;
  }

  selClose.addEventListener('click', () => {
    clearSelection();
    try { helpers.onZoneSelect?.(null); } catch (err) { console.warn('[at3-hud] onZoneSelect failed:', err); }
  });
  selTargetBtn.addEventListener('click', () => {
    if (!selectedZone) return;
    const code = selectedZone.zoneCode;
    const parsed = parseZoneCode(code);
    const detail = {
      zoneCode: code,
      floorNumber: Number.isFinite(selectedZone.floorNumber) ? selectedZone.floorNumber : parsed?.floorNumber,
      zoneLetter: parsed?.zoneLetter ?? null,
      zoneLabel: zoneLabelFor(code, selectedZone.zoneLabel),
    };
    try { helpers.onTargetZone?.(detail); } catch (err) { console.warn('[at3-hud] onTargetZone failed:', err); }
    window.dispatchEvent(new CustomEvent('aegis-ui:target-zone', { detail }));
  });
  selFocusBtn.addEventListener('click', () => {
    if (!selectedZone) return;
    const parsed = parseZoneCode(selectedZone.zoneCode);
    const fn = Number.isFinite(selectedZone.floorNumber) ? selectedZone.floorNumber : parsed?.floorNumber;
    if (fn >= 1 && fn <= BUILDING.floors) selectFloor(fn - 1);
  });

  function selectZone(zoneData) {
    if (disposed) return;
    selectedZone = zoneData ? { ...zoneData } : null;
    renderSelectedCard();
  }

  function clearSelection() {
    selectedZone = null;
    selCard.hidden = true;
  }

  // --- camera / event wiring ---------------------------------------------------------
  function callCamera(names, ...args) {
    if (!cameraApi) return false;
    for (const n of names) {
      if (typeof cameraApi[n] === 'function') {
        try { cameraApi[n](...args); return true; }
        catch (err) { console.warn(`[at3-hud] cameraApi.${n} failed:`, err); }
      }
    }
    return false;
  }

  function syncFloorButtons() {
    for (const [key, { btn }] of floorBtns) {
      btn.setAttribute('aria-pressed', String(key === (selectedFloor === null ? 'all' : selectedFloor)));
    }
  }

  function syncViewButtons() {
    if (typeof cameraApi?.getState === 'function') {
      try {
        const st = cameraApi.getState();
        if (st && typeof st === 'object') {
          if (typeof st.cutaway === 'boolean') viewState.cutaway = st.cutaway;
          if (typeof st.explode === 'boolean') viewState.explode = st.explode;
        }
      } catch { /* keep local state */ }
    }
    const isOverview = !viewState.cutaway && !viewState.explode && selectedFloor === null;
    viewBtns.get('overview')?.setAttribute('aria-pressed', String(isOverview));
    viewBtns.get('cutaway')?.setAttribute('aria-pressed', String(viewState.cutaway));
    viewBtns.get('explode')?.setAttribute('aria-pressed', String(viewState.explode));
    viewBtns.get('night')?.setAttribute('aria-pressed', String(viewState.night));
  }

  function selectFloor(i) {
    if (disposed) return;
    selectedFloor = i;
    syncFloorButtons();
    if (i === null) {
      if (!callCamera(['showAll', 'showAllFloors', 'resetView', 'reset'])) callCamera(['focusFloor'], null);
    } else {
      callCamera(['focusFloor', 'setFloor', 'flyToFloor', 'isolateFloor'], i);
    }
    syncViewButtons();
    const detail = { floor: i, floorNumber: i === null ? null : i + 1 };
    try { helpers.onFloorChange?.(detail); } catch (err) { console.warn('[at3-hud] onFloorChange failed:', err); }
    window.dispatchEvent(new CustomEvent('aegis-ui:floor', { detail }));
  }

  function selectView(id) {
    if (disposed) return;
    let emitView = id;
    if (id === 'overview') {
      selectedFloor = null;
      viewState.cutaway = false;
      viewState.explode = false;
      viewState.night = false;
      syncFloorButtons();
      if (!callCamera(['resetView', 'reset'])) {
        callCamera(['setCutaway'], false);
        callCamera(['setExplode'], false);
        if (!callCamera(['setView', 'setMode'], 'overview')) callCamera(['overview']);
      }
    } else if (id === 'cutaway') {
      viewState.cutaway = !viewState.cutaway;
      if (!callCamera(['setCutaway'], viewState.cutaway)) {
        if (!callCamera(['toggleCutaway'])) {
          if (!callCamera(['setView', 'setMode'], 'cutaway')) callCamera(['cutaway']);
        }
      }
    } else if (id === 'explode') {
      viewState.explode = !viewState.explode;
      if (!callCamera(['setExplode'], viewState.explode)) {
        if (!callCamera(['toggleExplode'])) {
          if (!callCamera(['setView', 'setMode'], 'explode')) callCamera(['explode']);
        }
      }
    } else if (id === 'night') {
      viewState.night = !viewState.night;
      emitView = viewState.night ? 'night' : 'day';
      if (!callCamera(['setView', 'setMode'], emitView)) callCamera([emitView]);
    } else {
      if (!callCamera(['setView', 'setMode'], id)) callCamera([id]);
    }
    syncViewButtons();
    try { helpers.onViewChange?.(emitView); } catch (err) { console.warn('[at3-hud] onViewChange failed:', err); }
    window.dispatchEvent(new CustomEvent('aegis-ui:view', { detail: { view: emitView, state: { ...viewState } } }));
  }

  // --- public API ---------------------------------------------------------------------
  function setStatus(status) {
    if (disposed || !Array.isArray(status?.floors)) return;
    lastStatus = status;
    const alerts = status.activeAlerts ?? [];
    const counts = { online: 0, info: 0, warning: 0, critical: 0, offline: 0 };
    const worst = new Map(); // 0-based floor index -> rank
    let refreshedSelected = null;
    status.floors.forEach((f, fi) => {
      const idx = Number.isFinite(f?.floorNumber) ? f.floorNumber - 1 : fi;
      for (const z of f?.zones ?? []) {
        const zWithFloor = Number.isFinite(z?.floorNumber) ? z : { ...z, floorNumber: idx + 1 };
        const vis = resolveZoneVisualState(zWithFloor, alerts);
        const s = vis.severity;
        counts[SEVS.includes(s) ? s : 'offline'] += 1;
        const r = SEV_RANK[s] ?? SEV_RANK.offline;
        if (r > (worst.get(idx) ?? -1)) worst.set(idx, r);
        if (selectedZone && z?.zoneCode === selectedZone.zoneCode) {
          refreshedSelected = zWithFloor;
        }
      }
    });
    let total = 0;
    for (const s of SEVS) { countEls[s].textContent = fmt(counts[s]); total += counts[s]; }
    legendTotal.textContent = fmt(total);
    for (const [key, { btn, dot }] of floorBtns) {
      if (key === 'all') {
        const ranks = [...worst.values()];
        const r = ranks.length ? Math.max(...ranks) : SEV_RANK.offline;
        const s = sevForRank(r);
        paintDot(dot, s);
        btn.title = t('hud.allWorst', { sev: t(`sev.${s}`) });
        continue;
      }
      const s = sevForRank(worst.get(key) ?? SEV_RANK.offline);
      paintDot(dot, s);
      btn.title = t('hud.floorWorst', { n: Number(key) + 1, sev: t(`sev.${s}`) });
    }
    if (refreshedSelected) {
      selectedZone = refreshedSelected;
      renderSelectedCard();
    }
  }

  function paintDot(dot, sev) {
    const c = hex(STATUS_COLORS[sev] ?? STATUS_COLORS.offline);
    dot.style.background = c;
    dot.style.boxShadow = `0 0 6px ${c}`;
  }

  function renderAlertBox(box, vis) {
    const pa = vis.primaryAlert;
    if (vis.hasPendingAlert && pa) {
      const cls = vis.severity === 'critical' ? 'is-critical'
        : vis.severity === 'warning' ? 'is-warning' : 'is-info';
      box.className = `at3-tt-alert ${cls}`;
      const tag = [pa.priority, pa.category].filter(Boolean).join(' · ') || sevLabel(pa.severity);
      const ackPart = (typeof pa.targeted === 'number' && pa.targeted > 0)
        ? ` · ACK_USER ${fmt(pa.userAcknowledged ?? 0)}/${fmt(pa.targeted)}` : '';
      const extra = vis.pendingAlerts.length > 1
        ? ` (${t('tooltip.moreAlerts', { count: vis.pendingAlerts.length - 1 })})` : '';
      box.textContent = `${tag ? `[${tag}] ` : ''}${pa.message ?? ''}${ackPart}${extra}`;
      return;
    }
    if (vis.allClear) {
      box.className = 'at3-tt-alert is-clear';
      box.textContent = pa?.message ? `${t('tooltip.allClearAlert')} · ${pa.message}` : t('tooltip.allClearAlert');
      return;
    }
    if (pa && typeof pa.targeted === 'number' && pa.targeted > 0) {
      box.className = 'at3-tt-alert is-clear';
      box.textContent = t('tooltip.confirmedAlert', {
        acked: fmt(pa.userAcknowledged ?? pa.targeted), targeted: fmt(pa.targeted),
      });
      return;
    }
    box.className = 'at3-tt-alert';
    box.textContent = t('tooltip.noActiveAlert');
  }

  function showTooltip(zoneData, x, y, alertsOverride) {
    if (disposed || !zoneData) return;
    lastTooltipArgs = [zoneData, x, y, alertsOverride];
    const code = zoneData.zoneCode
      ?? (Number.isFinite(zoneData.floor) && Number.isFinite(zoneData.zone)
        ? zoneCode(zoneData.floor, zoneData.zone) : 'ZONE');
    const vis = resolveZoneVisualState(zoneData, alertsOverride ?? lastStatus?.activeAlerts);
    const sev = vis.severity;
    const c = hex(STATUS_COLORS[sev] ?? STATUS_COLORS.offline);
    const room = zoneLabelFor(code, zoneData.zoneLabel);
    ttCode.textContent = code;
    ttRoom.textContent = room;
    ttRoom.hidden = !room;
    ttChip.textContent = vis.allClear ? t('sev.allClear') : sevLabel(sev);
    ttChip.style.color = c;
    const total = Number(zoneData.devicesTotal) || 0;
    const online = Number(zoneData.online) || 0;
    const received = Number(zoneData.received) || 0;
    const ack = Number(zoneData.acknowledged) || 0;
    const userAck = Number(zoneData.userAcknowledged) || 0;
    const failed = Number(zoneData.failed) || 0;
    const unacked = Math.max(0, received - ack);
    const pa = vis.primaryAlert;
    const hasAlertTarget = pa && typeof pa.targeted === 'number' && pa.targeted > 0;
    const barPct = hasAlertTarget
      ? Math.min(100, ((Number(pa.userAcknowledged) || 0) / pa.targeted) * 100)
      : (total > 0 ? Math.min(100, (online / total) * 100) : 0);
    ttFill.style.width = `${barPct}%`;
    ttFill.style.background = c;
    ttVals.onlineTotal.textContent = `${fmt(online)} / ${fmt(total)}`;
    ttVals.onlineTotal.className = `at3-tt-v ${online === 0 ? 'at3-bad' : online < total ? 'at3-warn' : 'at3-good'}`;
    ttVals.received.textContent = fmt(received);
    ttVals.acknowledged.textContent = fmt(ack);
    ttVals.acknowledged.className = `at3-tt-v ${received > 0 && ack >= received ? 'at3-good' : ''}`;
    if (hasAlertTarget) {
      const ua = Number(pa.userAcknowledged) || 0;
      ttVals.userAck.textContent = `${fmt(ua)} / ${fmt(pa.targeted)}`;
      ttVals.userAck.className = `at3-tt-v ${ua >= pa.targeted ? 'at3-good' : 'at3-warn'}`;
    } else {
      ttVals.userAck.textContent = fmt(userAck);
      ttVals.userAck.className = `at3-tt-v ${userAck > 0 ? 'at3-good' : ''}`;
    }
    ttVals.failed.textContent = fmt(failed);
    ttVals.failed.className = `at3-tt-v ${failed > 0 ? 'at3-bad' : ''}`;
    ttVals.unacked.textContent = fmt(unacked);
    ttVals.unacked.className = `at3-tt-v ${unacked > 0 ? 'at3-warn' : ''}`;
    renderAlertBox(ttAlert, vis);
    ttHint.textContent = t('tooltip.clickHint');
    tt.hidden = false;
    // Position in viewport space, then convert to root-local coords.
    const r = root.getBoundingClientRect();
    const w = tt.offsetWidth;
    const h = tt.offsetHeight;
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    let vx = x + 16;
    if (vx + w > vw - 8) vx = x - w - 16;
    vx = Math.max(8, Math.min(vx, vw - w - 8));
    let vy = y + 16;
    if (vy + h > vh - 8) vy = y - h - 16;
    vy = Math.max(8, Math.min(vy, vh - h - 8));
    tt.style.left = `${Math.round(vx - r.left)}px`;
    tt.style.top = `${Math.round(vy - r.top)}px`;
  }

  function hideTooltip() {
    tt.hidden = true;
    lastTooltipArgs = null;
  }

  /** Re-translate every dynamic HUD label (called on VI/EN switch). */
  function refreshTexts() {
    if (disposed) return;
    titleText.textContent = t('hud.title', { name: BUILDING.name.toUpperCase() });
    badgeText.textContent = t('hud.simulation');
    sub.textContent = t('hud.subtitle', {
      floors: BUILDING.floors,
      zones: BUILDING.zonesPerFloor,
      sectors: BUILDING.floors * BUILDING.zonesPerFloor,
    });
    floorsHead.textContent = t('hud.floor');
    floorList.setAttribute('aria-label', t('hud.floorSelector'));
    for (const [key, { btn, label }] of floorBtns) {
      label.textContent = key === 'all' ? t('hud.all') : floorLabel(Number(key));
      btn.title = key === 'all' ? t('hud.showAllFloors') : t('hud.floorN', { n: Number(key) + 1 });
    }
    legendLabel.textContent = t('hud.zoneStatus');
    for (const s of SEVS) sevLabels[s].textContent = t(`legend.${s}`);
    viewsBar.setAttribute('aria-label', t('hud.viewMode'));
    for (const { btn, label, key } of viewLabels.values()) {
      const text = t(key);
      label.textContent = text;
      btn.title = t('hud.viewTitle', { view: text });
    }
    syncEcoButton();
    for (const { node, key } of Object.values(ttLabels)) node.textContent = t(key);
    ttHint.textContent = t('tooltip.clickHint');
    selTargetBtn.textContent = t('zoneCard.targetOperator');
    selFocusBtn.textContent = t('zoneCard.focusFloor');
    selClose.title = t('zoneCard.close');
    selClose.setAttribute('aria-label', t('zoneCard.close'));
    if (selectedZone) renderSelectedCard();
    if (lastStatus) setStatus(lastStatus);
    if (!tt.hidden && lastTooltipArgs) showTooltip(...lastTooltipArgs);
  }
  refreshTexts();
  const unsubscribeI18n = subscribe(() => refreshTexts());

  function bindCamera(api) {
    cameraApi = api ?? null;
    syncViewButtons();
  }

  // --- responsive layout + tab awareness ------------------------------------------------
  function layout() {
    if (disposed) return;
    const header = document.getElementById('hud-top');
    const foot = document.getElementById('hud-foot');
    const hh = header ? header.getBoundingClientRect().height : 0;
    const footRect = foot ? foot.getBoundingClientRect() : null;
    const fh = footRect ? footRect.height : 0;
    const footBottomGap = (footRect && footRect.bottom > 0 && footRect.bottom <= window.innerHeight)
      ? Math.max(0, window.innerHeight - footRect.bottom) : 0;
    const topPx = `${Math.round(hh) + 10}px`;
    const botPx = `${Math.round(fh + footBottomGap) + 14}px`;
    root.style.setProperty('--at3-top', topPx);
    root.style.setProperty('--at3-bottom', botPx);
    document.documentElement?.style?.setProperty('--at3-top', topPx);
    document.documentElement?.style?.setProperty('--at3-bottom', botPx);
    // Mobile stack: derive offsets from actual card heights (view bar may wrap).
    if (window.innerWidth <= 760) {
      const gap = 8;
      const m1 = Math.round(title.offsetHeight + gap);
      const m2 = m1 + Math.round(floorsCard.offsetHeight + gap);
      const m3 = m2 + Math.round(viewsBar.offsetHeight + gap);
      root.style.setProperty('--at3-m1', `${m1}px`);
      root.style.setProperty('--at3-m2', `${m2}px`);
      root.style.setProperty('--at3-m3', `${m3}px`);
    }
  }
  function syncTab() {
    if (disposed) return;
    const tab = document.body?.dataset?.tab;
    root.hidden = tab != null && tab !== 'twin';
    if (root.hidden) hideTooltip();
  }
  function onKeyDown(ev) {
    if (ev.key === 'Escape' && selectedZone) {
      clearSelection();
      try { helpers.onZoneSelect?.(null); } catch (err) { console.warn('[at3-hud] onZoneSelect failed:', err); }
    }
  }
  window.addEventListener('keydown', onKeyDown);
  window.addEventListener('resize', layout);
  const mo = new MutationObserver(syncTab);
  if (document.body) mo.observe(document.body, { attributes: true, attributeFilter: ['data-tab'] });
  let ro = null;
  if (typeof ResizeObserver !== 'undefined') {
    ro = new ResizeObserver(layout);
    const header = document.getElementById('hud-top');
    const foot = document.getElementById('hud-foot');
    if (header) ro.observe(header);
    if (foot) ro.observe(foot);
  }
  layout();
  syncTab();
  if (document.fonts?.ready) document.fonts.ready.then(layout).catch(() => {});

  function dispose() {
    if (disposed) return;
    disposed = true;
    hideTooltip();
    mo.disconnect();
    ro?.disconnect();
    unsubscribeI18n();
    window.removeEventListener('keydown', onKeyDown);
    window.removeEventListener('resize', layout);
    root.remove();
    style.remove();
    cameraApi = null;
  }

  return {
    group, setStatus, bindCamera, showTooltip, hideTooltip, selectZone, clearSelection,
    getEcoMode: () => ecoGpu, setEcoMode, dispose,
  };
}
