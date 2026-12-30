// ---------------------------------------------------------------------------
// Aegis EBS — digital twin dashboard (Vite + Three.js)
// AEGIS Tower B01: 10 floors x 4 zones (2x2), assembled from the independent
// 3D modules in src/three/ (see CONTRACT.md). Each module build(ctx) adds its
// own group to ctx.root and returns { group, update?, setStatus?, dispose? }.
// Zone severity colors / heatmaps / device markers / alert beacons / ACK
// particles are owned by statusViz.js; the HUD legend + floor selector + view
// toggles + tooltip are owned by ui.js; navigation (orbit / fly-to-floor /
// cutaway / explode / isolation) by camera.js; day/night rig by lighting.js.
// Data: src/ws.js (live WebSocket → mock fallback), contract in src/data.js.
// Views (tabs, keys 1–7): Twin · Incidents (timeline/replay) · Chaos ·
// Reports (p50/p95/p99 + CSV/JSON) · Funnel (per-alert delivery funnel) ·
// Operator (REAL publish/cancel/fleet via the HTTP bridge at :9445; the
// Chaos tab remains mock-only) · Admin (overview, RBAC grants, audit log via
// the same bridge).
// The 3D twin keeps rendering behind every panel; replay repaints it from
// INCIDENT_EVENT payload counters. If WebGL is unavailable the panels still
// work (a notice replaces the scene).
// ---------------------------------------------------------------------------

import * as THREE from 'three';
import './styles.css';
import {
  WS_URL,
  BUILDING_ID,
  SEVERITY_COLORS,
  applyDelta,
} from './data.js';
import { createStatusFeed } from './ws.js';
import { createEventStore, eventsFromDelta, makeEvent, makeMockIncident } from './events.js';
import { createReplay } from './replay.js';
import { createChaosEngine } from './chaos.js';
import { createFunnelTracker } from './funnel.js';
import { createMetricsHistory } from './reports.js';
import { createPanels } from './panels.js';
import { t, applyStatic, getLang, setLang, subscribe } from './i18n.js';
import {
  resolveZoneVisualState,
  zoneLabelFor,
  alertScopeLabel,
  alertVisualKind,
  computeTargetFps,
  computePixelRatio,
  readEcoGpuPref,
  writeEcoGpuPref,
  extractHealthBadges,
  classifySosSource,
  parseWallboardFromSearch,
  buildWallboardUrl,
  readPanelThemePref,
  writePanelThemePref,
  resolveSafeWsUrl,
} from './logic.js';

// --- 3D modules (foundation + 9 base modules + extras) -----------------------
import * as config from './three/config.js';
import { makeMaterials } from './three/materials.js';
import { build as buildStructure } from './three/structure.js';
import { build as buildFacade } from './three/facade.js';
import { build as buildInterior } from './three/interior.js';
import { build as buildSafety } from './three/safety.js';
import { build as buildEnvironment } from './three/environment.js';
import { build as buildLighting, applyRenderer as applyLightingRenderer, SKY } from './three/lighting.js';
import { build as buildStatusViz } from './three/statusViz.js';
import { build as buildCamera, attach as attachCamera } from './three/camera.js';
import { build as buildUi } from './three/ui.js';
import { build as buildRoofMech } from './three/roofMech.js';
import { build as buildCityContext } from './three/cityContext.js';
import { build as buildDecals } from './three/decals.js';
// weather.js: not present in src/three/ — skipped (no weather module to wire).

// --- DOM --------------------------------------------------------------------

const $ = (id) => document.getElementById(id);
const canvas = $('scene');
const badgeEl = $('conn-badge');
const alertsEl = $('alerts');
const alertCountEl = $('alert-count');
const sosPanelEl = $('sos-panel');
const sosListEl = $('sos-list');
const sosCountEl = $('sos-count');
const seenSos = new Set();
const facilityPanelEl = $('facility-panel');
const facilityListEl = $('facility-list');
const facilityCountEl = $('facility-count');
const tooltipEl = $('tooltip');
const feedModeEl = $('feed-mode');
const lastUpdateEl = $('last-update');
const replayBadgeEl = $('replay-badge');
const healthPillsEl = $('health-pills');
const sensorCountdownBarEl = $('sensor-countdown-bar');
const wallboardToggleEl = $('wallboard-toggle');
const wallboardBadgeEl = $('wallboard-badge');
const themeToggleEl = $('theme-toggle');
const webclientQrBtnEl = $('webclient-qr-btn');
let lastHealth = null;
let wallboardMode = false;
let panelTheme = readPanelThemePref();
let pendingSensorCountdowns = [];
let sensorCountdownTickTimer = null;

// --- i18n: apply stored language before the first render --------------------
setLang(getLang()); // sync <html lang> and storage with the resolved default
applyStatic(document);
let lastMode = 'connecting';

// --- core objects -------------------------------------------------------------

let state = null;
let panels = null;
let demoCount = 0;

const store = createEventStore({ limit: 1000 });
const history = createMetricsHistory({ limit: 900 });
const funnel = createFunnelTracker({ limit: 100 });
const replay = createReplay({ tickMs: 800 });
const chaos = createChaosEngine({
  emit: (partial) => store.append(makeEvent(partial)),
  onLog: () => panels?.refreshIfActive('chaos'),
});

const replayActive = () => replay.playing || replay.index >= 0;

function appendDemo() {
  demoCount += 1;
  store.appendMany(
    makeMockIncident({
      incidentId: `INC-DEMO-${String(demoCount).padStart(3, '0')}`,
      startTs: Date.now() - 180000,
    }),
  );
}

// --- responsive chrome metrics (--at3-top / --at3-bottom for panels & HUD) ---
function syncChromeMetrics() {
  const header = $('hud-top');
  const foot = $('hud-foot');
  const hh = header ? header.getBoundingClientRect().height : 0;
  const footRect = foot ? foot.getBoundingClientRect() : null;
  const fh = footRect ? footRect.height : 0;
  const footBottomGap = (footRect && footRect.bottom > 0 && footRect.bottom <= window.innerHeight)
    ? Math.max(0, window.innerHeight - footRect.bottom) : 0;
  if (hh > 0) document.documentElement.style.setProperty('--at3-top', `${Math.round(hh) + 10}px`);
  if (fh > 0) document.documentElement.style.setProperty('--at3-bottom', `${Math.round(fh + footBottomGap) + 14}px`);
}
syncChromeMetrics();
window.addEventListener('resize', syncChromeMetrics);
if (typeof ResizeObserver !== 'undefined') {
  const chromeRo = new ResizeObserver(syncChromeMetrics);
  if ($('hud-top')) chromeRo.observe($('hud-top'));
  if ($('hud-foot')) chromeRo.observe($('hud-foot'));
}
if (document.fonts?.ready) document.fonts.ready.then(syncChromeMetrics).catch(() => {});

// --- 3D twin ------------------------------------------------------------------

const ZONE_CODE_RE = /^F(\d{1,2})-([A-D])$/;
const SEVERITY_RANK = { online: 0, offline: 1, info: 1.5, warning: 2, critical: 3 };
const OVERLAY_TABS = new Set(['incidents', 'chaos', 'reports', 'funnel', 'operator', 'admin']);

function initTwin() {
  let ecoGpu = readEcoGpuPref();
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true });
  const applyPixelRatio = () => renderer.setPixelRatio(computePixelRatio(window.devicePixelRatio, ecoGpu));
  applyPixelRatio();
  renderer.setSize(window.innerWidth, window.innerHeight);
  applyLightingRenderer(renderer); // PCF shadows + ACESFilmic tone mapping

  let interactingUntil = performance.now() + 1800;
  let dirtyFrame = true;
  let lastRenderMs = 0;

  function isPanelOpen() {
    const tab = panels?.activeTab ?? document.body?.dataset?.tab ?? 'twin';
    return OVERLAY_TABS.has(tab);
  }

  function wakeTwin(durationMs = 1500, { forceDirty = true } = {}) {
    if (forceDirty) dirtyFrame = true;
    const until = performance.now() + durationMs;
    if (until > interactingUntil) interactingUntil = until;
  }

  const scene = new THREE.Scene();
  scene.background = new THREE.Color(SKY.day.background);
  // Sky dome (r=480) and skyline silhouettes are fog:false; fog only hazes the
  // far city geometry. lighting.js cross-fades the fog color day <-> night.
  scene.fog = new THREE.Fog(SKY.day.fog, 150, 470);

  const root = new THREE.Group();
  root.name = 'aegis-twin-root';
  scene.add(root);

  const materials = makeMaterials();
  const camera = new THREE.PerspectiveCamera(45, window.innerWidth / window.innerHeight, 0.1, 1600);
  camera.name = 'twin-camera';
  const controls = attachCamera(camera, canvas); // tuned OrbitControls (camera.js)

  const api = {};            // module name -> build() result
  const moduleErrors = [];   // [{ module, message }] — reported, never fatal

  function setEcoMode(next) {
    ecoGpu = writeEcoGpuPref(Boolean(next));
    applyPixelRatio();
    api.ui?.setEcoMode?.(ecoGpu, false);
    wakeTwin(1200);
    return ecoGpu;
  }

  const helpers = {
    ecoGpu,
    // ui.js view toggles: 'night'/'day' is owned by lighting.js, 'overview' returns
    // to day; cutaway/explode are camera modes and leave the lighting alone.
    onViewChange: (view) => {
      wakeTwin(1800);
      if (view === 'night') api.lighting?.setMode?.('night');
      else if (view === 'day' || view === 'overview') api.lighting?.setMode?.('day');
    },
    onFloorChange: () => {
      wakeTwin(1800);
    },
    onEcoChange: (enabled) => {
      setEcoMode(enabled);
    },
    onTargetZone: (detail) => {
      if (detail?.zoneCode) highlight(detail.zoneCode);
      panels?.targetZone?.(detail);
    },
    onZoneSelect: (zone) => {
      wakeTwin(1000);
      if (!zone && !replayActive()) highlight(null);
    },
  };

  const ctx = {
    THREE, config, materials, root, helpers,
    camera, controls, domElement: canvas, renderer,
    aspect: window.innerWidth / window.innerHeight,
  };

  function safeBuild(name, fn) {
    try {
      api[name] = fn(ctx);
    } catch (err) {
      moduleErrors.push({ module: name, message: String(err?.message ?? err) });
      console.error(`[twin] module "${name}" failed to build:`, err);
    }
    return api[name];
  }

  // Build order: surroundings → structure → envelope → interiors → safety →
  // paint → roof mechanics → light rig → status overlays → camera → DOM HUD.
  // Every module adds its own group to ctx.root (CONTRACT.md).
  safeBuild('environment', buildEnvironment);
  safeBuild('cityContext', buildCityContext);
  safeBuild('structure', buildStructure);
  safeBuild('facade', buildFacade);
  safeBuild('interior', buildInterior);
  safeBuild('safety', buildSafety);
  safeBuild('decals', buildDecals);
  safeBuild('roofMech', buildRoofMech);
  safeBuild('lighting', buildLighting);
  safeBuild('statusViz', buildStatusViz);
  safeBuild('camera', buildCamera);
  safeBuild('ui', buildUi);

  // Fallbacks so a single broken module never blacks out the twin.
  if (!api.lighting) {
    const hemi = new THREE.HemisphereLight(SKY.day.hemiSky, SKY.day.hemiGround, 1.0);
    const sun = new THREE.DirectionalLight(0xfff2dd, 3.0);
    sun.position.set(70, 95, 45);
    root.add(hemi, sun);
  }
  const cameraApi = api.camera ?? null;
  const lightingApi = api.lighting ?? null;
  const statusVizApi = api.statusViz ?? null;
  const uiApi = api.ui ?? null;
  if (uiApi?.bindCamera && cameraApi) uiApi.bindCamera(cameraApi);

  // --- tagged zone meshes (interior floor plates) for tooltip + highlight ----
  const zoneMeshes = new Map(); // zoneCode -> mesh
  const zoneMeshList = [];
  root.traverse((obj) => {
    // Only bind real zone floor plates (ignore statusViz proxies and safety strobes/evac-routes)
    if (obj.isMesh && typeof obj.userData?.zoneCode === 'string'
        && ZONE_CODE_RE.test(obj.userData.zoneCode)
        && !obj.userData.statusVizProxy && !obj.userData.kind) {
      zoneMeshes.set(obj.userData.zoneCode, obj);
      zoneMeshList.push(obj);
    }
  });
  const zoneData = new Map(); // zoneCode -> live status/1 zone (for tooltips)

  // --- roof severity beacon (assembler-owned; worst severity in building) ----
  const B = config.BUILDING;
  const H = config.totalHeight();
  const beaconMat = new THREE.MeshStandardMaterial({
    color: SEVERITY_COLORS.offline,
    emissive: SEVERITY_COLORS.offline,
    emissiveIntensity: 0.6,
    roughness: 0.3,
    transparent: true,
    opacity: 0.95,
  });
  const beaconGroup = new THREE.Group();
  beaconGroup.name = 'twin-severity-beacon';
  beaconGroup.userData = { floor: 'roof', part: 'severity-beacon' };
  const beaconBase = new THREE.Mesh(new THREE.CylinderGeometry(0.14, 0.2, 0.5, 12), materials.steel);
  beaconBase.position.y = 0.25;
  beaconBase.castShadow = true;
  const beaconBulb = new THREE.Mesh(new THREE.SphereGeometry(0.3, 16, 12), beaconMat);
  beaconBulb.position.y = 0.72;
  beaconGroup.add(beaconBase, beaconBulb);
  // Front-left roof quadrant, clear of the facade shield mast (-11, +7.5),
  // helipad (+11, +6.5), core overrun and HVAC units.
  beaconGroup.position.set(-B.width / 4, H, B.depth / 4 - 6);
  root.add(beaconGroup);

  // --- replay highlight cage (scene-level: camera.js must not move it) -------
  const zr = config.zoneRect(0);
  const highlightMesh = new THREE.Mesh(
    new THREE.BoxGeometry(zr.w + 0.4, B.floorHeight * 0.92, zr.d + 0.4),
    new THREE.MeshBasicMaterial({ color: 0x38bdf8, wireframe: true, transparent: true, opacity: 0.9, depthWrite: false }),
  );
  highlightMesh.name = 'replay-highlight';
  highlightMesh.visible = false;
  highlightMesh.renderOrder = 6;
  scene.add(highlightMesh);
  let highlightTarget = null;
  const _hlPos = new THREE.Vector3();

  // --- painting ---------------------------------------------------------------
  let paintedState = null; // last model handed to paint() (live or replay)

  function paint(s) {
    if (!s) return;
    paintedState = s;
    zoneData.clear();
    let worst = 'online';
    const alerts = s.activeAlerts ?? [];
    for (const floor of s.floors ?? []) {
      for (const zone of floor.zones ?? []) {
        if (!zone?.zoneCode) continue;
        const zoneWithFloor = Number.isFinite(zone.floorNumber)
          ? zone : { ...zone, floorNumber: floor.floorNumber };
        zoneData.set(zone.zoneCode, zoneWithFloor);
        const mesh = zoneMeshes.get(zone.zoneCode);
        if (mesh) mesh.userData.zone = zoneWithFloor;
        const vis = resolveZoneVisualState(zoneWithFloor, alerts);
        if ((SEVERITY_RANK[vis.severity] ?? 0) > (SEVERITY_RANK[worst] ?? 0)) worst = vis.severity;
      }
    }
    if (statusVizApi) {
      statusVizApi.setStatus(s); // zone tint + heatmap + markers + beacons + ACK
    } else {
      // Fallback: direct plate recolor (interior plates own unique materials).
      for (const [code, mesh] of zoneMeshes) {
        const zone = zoneData.get(code);
        if (!zone) continue;
        const vis = resolveZoneVisualState(zone, alerts);
        const color = SEVERITY_COLORS[vis.severity] ?? SEVERITY_COLORS.offline;
        mesh.material.color.setHex(color);
        mesh.material.emissive.setHex(color);
        mesh.material.emissiveIntensity = vis.severity === 'critical' ? 0.35 : 0.12;
      }
    }
    uiApi?.setStatus?.(s); // HUD legend counts + per-floor severity dots
    const beaconColor = SEVERITY_COLORS[worst] ?? SEVERITY_COLORS.offline;
    beaconMat.color.setHex(beaconColor);
    beaconMat.emissive.setHex(beaconColor);
    // Immediate repaint; only bump 30 FPS interaction window when 3D scene is uncovered.
    if (isPanelOpen()) dirtyFrame = true;
    else wakeTwin(1500);
  }

  function highlight(zoneCode) {
    if (!zoneCode) {
      highlightTarget = null;
      highlightMesh.visible = false;
      return;
    }
    const mesh = zoneMeshes.get(zoneCode);
    if (!mesh) {
      highlightTarget = null;
      highlightMesh.visible = false;
      return;
    }
    highlightTarget = mesh;
    highlightMesh.visible = true;
  }

  // --- hover tooltip + click-to-target room (raycast zone plates) ------------
  const raycaster = new THREE.Raycaster();
  const pointer = new THREE.Vector2();
  let pointerPx = { x: 0, y: 0 };
  let pointerDirty = false;
  let downPx = null;

  canvas.addEventListener('pointerdown', (ev) => {
    wakeTwin(1800);
    if (ev.button === 0) downPx = { x: ev.clientX, y: ev.clientY };
  });
  canvas.addEventListener('pointerup', (ev) => {
    if (!downPx || ev.button !== 0) return;
    const dist = Math.hypot(ev.clientX - downPx.x, ev.clientY - downPx.y);
    downPx = null;
    if (dist >= 6) return; // orbit drag, not a room click
    const ndc = new THREE.Vector2(
      (ev.clientX / window.innerWidth) * 2 - 1,
      -(ev.clientY / window.innerHeight) * 2 + 1,
    );
    raycaster.setFromCamera(ndc, camera);
    const hits = raycaster.intersectObjects(zoneMeshList, false);
    const hit = hits.find((h) => chainVisible(h.object));
    const code = hit?.object.userData.zoneCode;
    const zone = code ? (zoneData.get(code) ?? hit.object.userData.zoneStatus ?? hit.object.userData.zone) : null;
    if (zone) {
      highlight(zone.zoneCode);
      uiApi?.selectZone?.(zone);
    } else {
      uiApi?.clearSelection?.();
      if (!replayActive()) highlight(null);
    }
  });

  canvas.addEventListener('pointermove', (ev) => {
    wakeTwin(1200, { forceDirty: false });
    pointer.x = (ev.clientX / window.innerWidth) * 2 - 1;
    pointer.y = -(ev.clientY / window.innerHeight) * 2 + 1;
    pointerPx = { x: ev.clientX, y: ev.clientY };
    pointerDirty = true;
  });
  canvas.addEventListener('wheel', () => wakeTwin(1500), { passive: true });
  canvas.addEventListener('touchstart', () => wakeTwin(1800), { passive: true });
  canvas.addEventListener('touchmove', () => wakeTwin(1200, { forceDirty: false }), { passive: true });
  controls.addEventListener('change', () => wakeTwin(1200));
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) {
      lastRenderMs = 0;
      lastTickMs = null;
      wakeTwin(1200);
    }
  });
  canvas.addEventListener('pointerleave', () => {
    tooltipEl.hidden = true;
    uiApi?.hideTooltip?.();
    pointerDirty = false;
    downPx = null;
  });

  function chainVisible(obj) {
    let o = obj;
    while (o) {
      if (!o.visible) return false;
      if (o === root || o === scene) return true;
      o = o.parent;
    }
    return false;
  }

  function updateTooltip() {
    if (!pointerDirty) return;
    pointerDirty = false;
    raycaster.setFromCamera(pointer, camera);
    const hits = raycaster.intersectObjects(zoneMeshList, false);
    const hit = hits.find((h) => chainVisible(h.object));
    const code = hit?.object.userData.zoneCode;
    const zone = code ? (zoneData.get(code) ?? hit.object.userData.zoneStatus ?? hit.object.userData.zone) : null;
    if (!zone) {
      uiApi?.hideTooltip?.();
      tooltipEl.hidden = true;
      return;
    }
    if (uiApi?.showTooltip) {
      uiApi.showTooltip(zone, pointerPx.x, pointerPx.y, paintedState?.activeAlerts);
      tooltipEl.hidden = true;
      return;
    }
    // Legacy fallback tooltip (ui.js unavailable).
    const vis = resolveZoneVisualState(zone, paintedState?.activeAlerts);
    const room = zoneLabelFor(zone.zoneCode, zone.zoneLabel);
    const sevKey = vis.severity ?? 'offline';
    const sevText = vis.allClear ? t('sev.allClear') : t(`sev.${sevKey}`);
    tooltipEl.innerHTML = '';
    const title = document.createElement('div');
    title.className = 'tt-title';
    title.textContent = `${zone.zoneCode}${room ? ` · ${room}` : ''} · ${sevText}`;
    const body = document.createElement('div');
    body.textContent = t('tooltip.body', {
      devices: zone.online,
      total: zone.devicesTotal,
      received: zone.received,
      acknowledged: zone.acknowledged,
      userAck: zone.userAcknowledged ?? 0,
      failed: zone.failed,
    });
    tooltipEl.append(title, body);
    tooltipEl.style.left = `${Math.min(pointerPx.x + 14, window.innerWidth - 320)}px`;
    tooltipEl.style.top = `${Math.min(pointerPx.y + 14, window.innerHeight - 70)}px`;
    tooltipEl.hidden = false;
  }

  // --- resize -------------------------------------------------------------------
  window.addEventListener('resize', () => {
    const w = window.innerWidth;
    const h = window.innerHeight;
    applyPixelRatio();
    renderer.setSize(w, h);
    if (cameraApi?.resize) cameraApi.resize(w, h);
    else {
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
    }
    wakeTwin(1000);
  });

  // --- adaptive frame-paced render loop -----------------------------------------
  function currentTargetFps(now = performance.now()) {
    return computeTargetFps({
      eco: ecoGpu,
      hidden: Boolean(document.hidden),
      panelOpen: isPanelOpen(),
      activeAlerts: paintedState?.activeAlerts ?? [],
      interacting: now < interactingUntil,
      replaying: Boolean(replay.playing),
    });
  }

  let lastTickMs = null;
  let elapsedSec = 0;
  renderer.setAnimationLoop((nowRaw) => {
    const now = Number.isFinite(nowRaw) ? nowRaw : performance.now();
    const targetFps = currentTargetFps(now);
    if (targetFps <= 0) lastTickMs = null;
    if (targetFps <= 0) return; // document.hidden -> pause completely (0 FPS)

    if (!dirtyFrame && targetFps < 60 && lastRenderMs > 0) {
      const minInterval = (1000 / targetFps) - 2; // 2 ms tolerance avoids 60 Hz double-skip
      if ((now - lastRenderMs) < minInterval) return;
    }
    dirtyFrame = false;
    lastRenderMs = now;

    const dt = lastTickMs === null ? 0 : Math.min(Math.max((now - lastTickMs) / 1000, 0), 0.1);
    lastTickMs = now;
    elapsedSec += dt;
    const t = elapsedSec;
    const s = paintedState;

    if (cameraApi) cameraApi.update(dt); // flights, explode, re-scan, controls
    else controls.update();
    lightingApi?.update?.(dt);           // day/night cross-fade + exposure
    statusVizApi?.update?.(s, dt);       // pulses, beacons, ACK particles
    api.facade?.update?.(s, dt);         // roof shield-logo pulse
    api.safety?.update?.(s, dt);         // alarm strobes per zone severity
    api.roofMech?.update?.(s, dt);       // HVAC fans + aviation beacons

    beaconMat.emissiveIntensity = 0.55 + 0.45 * (0.5 + 0.5 * Math.sin(t * 2.4));

    if (highlightMesh.visible && highlightTarget) {
      highlightTarget.getWorldPosition(_hlPos);
      highlightMesh.position.set(_hlPos.x, _hlPos.y + B.floorHeight / 2 - 0.03, _hlPos.z);
      highlightMesh.material.opacity = 0.55 + 0.35 * (0.5 + 0.5 * Math.sin(t * 6));
    }

    updateTooltip();
    renderer.render(scene, camera);
  });

  // Debug/verification handle (used by smoke tests; harmless in production).
  window.__AEGIS_DEBUG__ = {
    renderer, scene, camera, root, controls, api, moduleErrors, zoneMeshes,
    paint, highlight, wake: wakeTwin, getEcoMode: () => ecoGpu, setEcoMode, getTargetFps: () => currentTargetFps(),
  };

  if (moduleErrors.length) {
    console.warn('[twin] modules failed:', moduleErrors.map((e) => `${e.module}: ${e.message}`).join(' | '));
  }
  return { paint, highlight, wake: wakeTwin, getEcoMode: () => ecoGpu, setEcoMode, getTargetFps: () => currentTargetFps(), moduleErrors };
}

let twin = null;
try {
  twin = initTwin();
} catch (err) {
  console.error('WebGL init failed — panels remain usable:', err);
  const notice = document.createElement('div');
  notice.className = 'panel webgl-notice';
  notice.textContent = t('webgl.notice', { message: err.message });
  $('app').append(notice);
}

const paint = (s = state) => twin?.paint(s);
const highlightZone = (code) => twin?.highlight(code);

// --- HUD ------------------------------------------------------------------------

const fmt = (v) => (typeof v === 'number' ? v.toLocaleString('en-US') : '–');
function renderHud(s = state) {
  if (!s) return;
  const m = s.metrics ?? {};
  $('m-connected').textContent = fmt(m.connected);
  $('m-p50').textContent = fmt(m.p50);
  $('m-p95').textContent = fmt(m.p95);
  $('m-p99').textContent = fmt(m.p99);
  $('m-retry').textContent = fmt(m.retryCount);

  const alerts = s.activeAlerts ?? [];
  alertCountEl.textContent = String(alerts.length);
  alertsEl.replaceChildren(
    ...alerts.map((a) => {
      const li = document.createElement('li');
      const kind = alertVisualKind(a);
      const cls = kind === 'all_clear' ? 'clear' : kind;
      li.className = `alert alert-${cls}`;
      li.title = t('alerts.openFunnel');
      const head = document.createElement('strong');
      head.textContent = alertScopeLabel(a);
      const ackBadge = (typeof a.targeted === 'number' && a.targeted > 0)
        ? ` · ACK_USER ${a.userAcknowledged ?? 0}/${a.targeted}` : '';
      li.append(head, document.createTextNode(` ${a.message}${ackBadge}`));
      li.addEventListener('click', () => {
        if (wallboardMode) {
          if (a.zoneCode) highlightZone(a.zoneCode);
        } else {
          panels?.selectAlert(a.alertId);
        }
      });
      return li;
    }),
  );
  if (alerts.length === 0) {
    const li = document.createElement('li');
    li.className = 'alert alert-none';
    li.textContent = t('alerts.none');
    alertsEl.replaceChildren(li);
  }
  lastUpdateEl.textContent = t('footer.lastUpdate', { time: new Date(s.ts).toLocaleTimeString() });
  renderSos(s.sosReports ?? []);
  renderFacilityReports(s.facilityReports ?? []);
  renderSensorCountdowns(s.pendingSensorCountdowns ?? []);
  if (s.sensorPolicy) panels?.syncSensorPolicyFromFeed?.(s.sensorPolicy);
}

function renderSensorCountdowns(list) {
  pendingSensorCountdowns = Array.isArray(list) ? list : [];
  if (!sensorCountdownBarEl) return;
  if (pendingSensorCountdowns.length === 0) {
    sensorCountdownBarEl.hidden = true;
    sensorCountdownBarEl.replaceChildren();
    if (sensorCountdownTickTimer !== null) {
      clearInterval(sensorCountdownTickTimer);
      sensorCountdownTickTimer = null;
    }
    return;
  }
  const paintBar = () => {
    if (!pendingSensorCountdowns.length) return;
    const nowMs = Date.now();
    sensorCountdownBarEl.replaceChildren(
      ...pendingSensorCountdowns.map((item) => {
        const triggerMs = Date.parse(item.triggerAt ?? '');
        const remSec = Number.isFinite(triggerMs)
          ? Math.max(0, Math.ceil((triggerMs - nowMs) / 1000))
          : Math.max(0, Number(item.remainingSeconds ?? 0));
        const isFire = String(item.category ?? '').toUpperCase() === 'SENSOR_FIRE';
        const row = document.createElement('div');
        row.className = `sensor-cd-item ${isFire ? 'sensor-cd-fire' : 'sensor-cd-gas'}`;

        const info = document.createElement('div');
        info.className = 'sensor-cd-info';
        const badge = document.createElement('strong');
        badge.textContent = `${isFire ? t('sos.badge.sensorFire') : t('sos.badge.sensorGas')} · ${t('sensor.countdown.bannerTitle')}`;
        const detail = document.createElement('div');
        detail.className = 'sensor-cd-detail';
        detail.textContent = t('sensor.countdown.autoText', {
          priority: item.targetPriority ?? (isFire ? 'CRITICAL' : 'EMERGENCY'),
          scope: item.targetScope === 'BUILDING'
            ? t('sensor.policy.scope.BUILDING')
            : t('sensor.policy.scope.FLOOR'),
          sec: remSec,
          device: item.deviceCode ?? 'ESP32',
          floor: item.floorNumber ?? '–',
          zone: item.zoneLabel || item.zoneCode || '–',
        });
        info.append(badge, detail);

        const actions = document.createElement('div');
        actions.className = 'sensor-cd-actions';
        const timerPill = document.createElement('span');
        timerPill.className = 'sensor-cd-timer';
        timerPill.textContent = `${remSec}s`;

        const fireBtn = document.createElement('button');
        fireBtn.type = 'button';
        fireBtn.className = 'btn-danger';
        fireBtn.textContent = t('sensor.countdown.fireNow');
        fireBtn.addEventListener('click', () => panels?.sensorCountdownAction?.('fire', item.reportId));

        const dismissBtn = document.createElement('button');
        dismissBtn.type = 'button';
        dismissBtn.className = 'btn-allclear';
        dismissBtn.textContent = t('sensor.countdown.dismiss');
        dismissBtn.addEventListener('click', () => panels?.sensorCountdownAction?.('dismiss', item.reportId));

        actions.append(timerPill, fireBtn, dismissBtn);
        row.append(info, actions);
        return row;
      }),
    );
    sensorCountdownBarEl.hidden = false;
  };
  paintBar();
  if (sensorCountdownTickTimer === null) {
    sensorCountdownTickTimer = setInterval(paintBar, 250);
  }
}

// Device SOS (ESP32 button held 3 s, KY-026/MQ-2 sensor pre-alarm, or workstation SOS): newest first; 1-click Escalate to Operator tab.
function renderSos(reports) {
  sosPanelEl.hidden = reports.length === 0;
  sosCountEl.textContent = String(reports.length);
  sosListEl.replaceChildren(
    ...reports.map((r) => {
      const src = classifySosSource(r);
      const li = document.createElement('li');
      li.className = `alert alert-critical alert-sos${src.cardClass ? ` ${src.cardClass}` : ''}`;
      li.title = t('sos.locate');
      const headRow = document.createElement('div');
      headRow.className = 'sos-head';
      const head = document.createElement('strong');
      head.textContent = `SOS ${r.deviceCode}`;
      headRow.append(head);
      if (src.isSensor && src.badgeKey) {
        const badge = document.createElement('span');
        badge.className = `sos-sensor-badge ${src.badgeClass}`;
        badge.dataset.sosKind = src.kind;
        badge.textContent = t(src.badgeKey);
        headRow.append(badge);
      }
      const where = document.createElement('div');
      const room = r.zoneLabel ? ` · ${r.zoneLabel}` : '';
      where.textContent = t('sos.item', {
        floor: r.floorNumber, zone: `${r.zoneCode ?? '–'}${room}`, time: new Date(r.at).toLocaleTimeString(),
      });
      li.append(headRow, where);
      if (r.note) {
        const note = document.createElement('div');
        note.className = 'sos-note';
        note.textContent = r.note;
        li.append(note);
      }
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'sos-escalate-btn';
      btn.textContent = t('sos.escalate');
      btn.addEventListener('click', (ev) => {
        ev.stopPropagation();
        panels?.escalateFromSos(r);
      });
      li.append(btn);
      li.addEventListener('click', () => r.zoneCode && highlightZone(r.zoneCode));
      return li;
    }),
  );
  for (const r of reports) {
    const id = r.sosId ?? r.reportId;
    if (!id || seenSos.has(id)) continue;
    seenSos.add(id);
    if (r.zoneCode) highlightZone(r.zoneCode);
  }
}

// Operational Facility Reports (network/power/water/hardware): shown separately from life-safety SOS.
function renderFacilityReports(reports) {
  if (!facilityPanelEl || !facilityListEl || !facilityCountEl) return;
  const openCount = reports.filter((r) => (r.status ?? 'OPEN') !== 'RESOLVED').length;
  facilityPanelEl.hidden = reports.length === 0;
  facilityCountEl.textContent = String(openCount || reports.length);
  facilityListEl.replaceChildren(
    ...reports.slice(0, 8).map((r) => {
      const li = document.createElement('li');
      const st = String(r.status ?? 'OPEN').toUpperCase();
      li.className = `alert alert-facility ${st === 'RESOLVED' ? 'alert-facility-resolved' : 'alert-warning'}`;
      li.title = t('facility.locate');
      const head = document.createElement('strong');
      head.textContent = `[${st}] ${r.category ?? r.kind ?? 'FACILITY'}`;
      const where = document.createElement('div');
      const targetZone = r.affectedZone ?? r.zoneCode ?? '–';
      const targetLabel = r.affectedZoneLabel ? ` · ${r.affectedZoneLabel}` : (r.zoneLabel ? ` · ${r.zoneLabel}` : '');
      where.textContent = t('facility.item', {
        floor: r.affectedFloor ?? r.floorNumber ?? '–',
        zone: `${targetZone}${targetLabel}`,
        device: r.deviceCode ?? '–',
        time: new Date(r.at).toLocaleTimeString(),
      });
      li.append(head, where);
      if (r.affectedAsset) {
        const asset = document.createElement('div');
        asset.className = 'facility-meta';
        asset.textContent = t('facility.asset', { asset: r.affectedAsset });
        li.append(asset);
      }
      if (r.note) {
        const note = document.createElement('div');
        note.className = 'sos-note';
        note.textContent = r.note;
        li.append(note);
      }
      li.addEventListener('click', () => {
        const z = r.affectedZone ?? r.zoneCode;
        if (z) highlightZone(z);
      });
      return li;
    }),
  );
}

const BADGE = {
  connecting: ['badge.connecting', 'badge-connecting'],
  live: ['badge.live', 'badge-live'],
  reconnecting: ['badge.reconnecting', 'badge-reconnecting'],
  mock: ['badge.mock', 'badge-mock'],
  closed: ['badge.closed', 'badge-offline'],
};

function setMode(mode) {
  const [key, cls] = BADGE[mode] ?? BADGE.connecting;
  lastMode = BADGE[mode] ? mode : 'connecting';
  badgeEl.textContent = t(key);
  badgeEl.className = `badge ${cls}`;
  feedModeEl.textContent =
    mode === 'live' ? t('feed.liveWithUrl', { url: feed.url })
      : mode === 'mock' ? t('feed.mockOffline')
      : t('feed.generic', { mode });
  panels?.refreshIfActive('chaos');
}

// --- replay wiring ----------------------------------------------------------------

replay.onPaint = (replayState, event) => {
  if (replayState) {
    paint(replayState);
    renderHud(replayState);
    highlightZone(event?.payload?.zoneCode ?? null);
    replayBadgeEl.hidden = false;
  } else {
    paint(state);
    renderHud(state);
    highlightZone(null);
    replayBadgeEl.hidden = true;
  }
};

function renderTopHealthPills(health = lastHealth) {
  lastHealth = health ?? null;
  if (!healthPillsEl) return;
  const items = extractHealthBadges(lastHealth).filter((b) => b.topBar);
  if (!items.length) {
    healthPillsEl.hidden = true;
    healthPillsEl.replaceChildren();
    return;
  }
  healthPillsEl.replaceChildren(
    ...items.map((b) => {
      const span = document.createElement('span');
      span.className = `health-pill hp-${b.tone}`;
      span.textContent = t(b.shortKey, b.vars);
      span.title = b.fullTitle || t(b.labelKey, b.vars);
      return span;
    }),
  );
  healthPillsEl.hidden = false;
}

// --- panels ------------------------------------------------------------------------

panels = createPanels({
  store,
  chaos,
  funnel,
  history,
  replay,
  feed: null, // assigned right after createStatusFeed below
  getState: () => state,
  buildingId: BUILDING_ID,
  appendDemo,
  onHealthUpdate: renderTopHealthPills,
  onTabChange: (tab) => {
    if (tab === 'twin') twin?.wake?.(1200);
  },
});
replay.onCursor = (cursor) => panels.updateCursor(cursor);
store.subscribe(() => panels.refreshIfActive('incidents'));

// --- data feed ---------------------------------------------------------------------

const wsUrl = resolveSafeWsUrl(window.location.search, window.location, WS_URL);

const feed = createStatusFeed({
  url: wsUrl,
  mockTransform: (prev, delta) => chaos.transformDelta(prev, delta),
  onSnapshot: (snapshot, meta) => {
    state = snapshot;
    history.sample(state);
    funnel.update(state);
    if (meta.source === 'mock' && store.size === 0) appendDemo(); // seed timeline in mock mode
    afterData();
  },
  onDelta: (delta) => {
    if (!state) return; // server must send a snapshot first
    const prev = state;
    state = applyDelta(state, delta);
    for (const evt of eventsFromDelta(prev, state)) store.append(evt);
    history.sample(state);
    funnel.update(state);
    afterData();
  },
  onEvent: (evt) => store.append(evt), // live INCIDENT_EVENT frames
  onMode: setMode,
});
panels.setFeed(feed);

// --- read-only Wallboard mode (?mode=wallboard) ------------------------------
function applyWallboardUi() {
  document.body.dataset.wallboard = wallboardMode ? 'true' : 'false';
  if (wallboardBadgeEl) wallboardBadgeEl.hidden = !wallboardMode;
  if (wallboardToggleEl) {
    wallboardToggleEl.setAttribute('aria-pressed', String(wallboardMode));
    wallboardToggleEl.classList.toggle('active', wallboardMode);
    wallboardToggleEl.textContent = t(wallboardMode ? 'wallboard.exit' : 'wallboard.enter');
    wallboardToggleEl.title = t(wallboardMode ? 'wallboard.exitTitle' : 'wallboard.enterTitle');
  }
}

function setWallboardMode(next, { syncUrl = true } = {}) {
  wallboardMode = Boolean(next);
  if (wallboardMode) {
    panels?.closeAllModals?.();
    if (panels?.activeTab !== 'twin') panels?.setTab('twin');
  }
  applyWallboardUi();
  if (syncUrl && typeof window !== 'undefined' && window.history?.replaceState) {
    const nextUrl = buildWallboardUrl(window.location.href, wallboardMode);
    if (nextUrl && nextUrl !== window.location.href) {
      try { window.history.replaceState(null, '', nextUrl); } catch { /* sandboxed */ }
    }
  }
  syncChromeMetrics();
  twin?.wake?.(1200);
}

wallboardToggleEl?.addEventListener('click', () => setWallboardMode(!wallboardMode));
webclientQrBtnEl?.addEventListener('click', () => panels?.openWebClientQr?.());

// --- panel surface theme toggle (Clean Light / Refined Dark) -----------------
function applyPanelThemeUi() {
  document.body.dataset.theme = panelTheme;
  if (themeToggleEl) {
    const isLight = panelTheme === 'light';
    themeToggleEl.setAttribute('aria-pressed', String(isLight));
    themeToggleEl.classList.toggle('active', isLight);
    themeToggleEl.textContent = t(isLight ? 'theme.toDark' : 'theme.toLight');
    themeToggleEl.title = t('theme.toggleAria');
  }
}

function setPanelTheme(next) {
  panelTheme = writePanelThemePref(next);
  applyPanelThemeUi();
}

themeToggleEl?.addEventListener('click', () => {
  setPanelTheme(panelTheme === 'light' ? 'dark' : 'light');
});
applyPanelThemeUi();

window.addEventListener('keydown', (ev) => {
  if (ev.key === 'Escape') {
    if (panels?.hasOpenModal?.()) {
      panels.closeAllModals();
      return;
    }
    if (wallboardMode) setWallboardMode(false);
  }
});
setWallboardMode(parseWallboardFromSearch(window.location.search), { syncUrl: false });

// --- language toggle ----------------------------------------------------------
function syncLangToggle() {
  $('lang-vi')?.classList.toggle('lang-active', getLang() === 'vi');
  $('lang-en')?.classList.toggle('lang-active', getLang() === 'en');
}

subscribe(() => {
  applyStatic(document);   // static nodes first
  syncLangToggle();
  applyPanelThemeUi();     // restore Light/Dark button label
  applyWallboardUi();      // restore Wallboard button & badge label
  setMode(lastMode);       // restore dynamic top-bar text
  renderTopHealthPills();  // restore top-bar HA/DB/TLS pills
  renderHud();             // alerts + footer
  panels?.refreshIfActive(panels.activeTab); // dynamic panel text
});

$('lang-toggle')?.addEventListener('click', () => {
  setLang(getLang() === 'vi' ? 'en' : 'vi');
});
syncLangToggle();

function afterData() {
  if (!replayActive()) {
    paint();
    renderHud();
  }
  panels.refreshIfActive(panels.activeTab, { fromFeed: true });
}