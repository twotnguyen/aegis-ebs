# 3D Building Module Contract (`aegis-dashboard/src/three/`)

Goal: a realistic, GPU-efficient office tower (**AEGIS Tower B01**, 10 floors × 4 named zones = 40 rooms, `72 × 50 m` footprint) rendered with Three.js (`^0.187.0`), composed from independent ESM modules.

## Shared foundation (DO NOT hardcode sizes/colors elsewhere)
- `config.js`: `BUILDING` dimensions (`width: 72`, `depth: 50`, `floors: 10`, `floorHeight: 3.4`, `slabThickness: 0.4`, `zonesPerFloor: 4`), `STATUS_COLORS` (`{ online, warning, critical, offline, info }`), `ZONE_CODES`, `floorY(i)`, `pitch()`, `zoneRect(zi)`, `zoneCode(floor, zi)`, `totalHeight()`.
- `materials.js`: `makeMaterials()` returns the shared PBR library `{ concrete, concreteDark, slab, steel, mullion, glass, glassDark, floor, wall, wood, grass, asphalt, water, exitSign, fireRed, status(s), emissive(hex, i), beacon(hex) }`. Modules must NOT dispose shared library materials (only geometries/materials they create themselves).

## Module interface (each component file)
Each module file (e.g. `structure.js`) MUST export:
```js
export function build(ctx) {
  // ctx = { THREE, config, materials, root, helpers, camera, controls, domElement, renderer, aspect }
  // Create meshes and add them to ctx.root (or a sub-Group added to ctx.root).
  return {
    group,                 // THREE.Group containing this module's objects
    update(status, dt),    // optional: per-frame animation (status = live STATUS_SNAPSHOT/DELTA model)
    setStatus(status),     // optional: react to zone/alert status changes
    dispose(),             // optional: free module-owned geometries/materials/listeners
  };
}
```
- Import Three.js via `import * as THREE from 'three'`; import shared foundation from `./config.js` / `./materials.js`.
- Add objects to `ctx.root`. Name meshes (`mesh.name`) and tag interactive zone floor plates with `userData = { floor, zone, zoneCode }` so `statusViz.js`, `camera.js`, and `main.js` raycasting can locate them.
- **Performance & Rendering Rules:**
  - Reuse geometries/materials and prefer `InstancedMesh` for repeated elements. Target `< 300k` triangles total scene.
  - **Zero Three.js deprecation warnings:** do NOT use `THREE.Clock` (use `dt` passed from `main.js`'s `performance.now()` / `setAnimationLoop` loop) and do NOT use `THREE.PCFSoftShadowMap` (`lighting.js` configures `THREE.PCFShadowMap` + `THREE.ACESFilmicToneMapping`).
  - Cap real `PointLight` count at `MAX_POINT_LIGHTS = 12` (`lighting.js`); use emissive meshes for additional fixtures.

## Composition & Eco GPU Render Loop (`src/main.js`)
`src/main.js` creates `root = new THREE.Group()`, builds modules in deterministic order (`environment → cityContext → structure → facade → interior → safety → decals → roofMech → lighting → statusViz → camera → ui`) with error isolation (`safeBuild`), and drives `renderer.setAnimationLoop`:
- **Eco GPU Adaptive Frame Pacing (`computeTargetFps` & `computePixelRatio` in `src/logic.js`):**
  - `0` FPS when `document.hidden` (render loop skips `renderer.render()`).
  - `2` FPS when an overlay tab (`Incidents..Admin`) covers the 3D scene while idle.
  - `10` FPS in idle `Twin` view with no active alerts.
  - `30` FPS while interacting (pointer/wheel/touch/orbit/floor/view change), replaying, or when active alerts exist.
  - `60` FPS when Eco GPU (`aegis.ecoGpu`) is turned OFF.
  - Device pixel ratio capped at `1.5` (Eco ON) or `2.0` (Eco OFF).
- **Day / Night Cross-Fade & Night Sky Dome:**
  - `lighting.js` exports `build(ctx)`, `applyRenderer(renderer)`, and `SKY` palettes (`day`/`night`).
  - `environment.js` builds the gradient sky dome mesh named `env-sky-dome` exposing `setNightMix(m)` on both its return API and `sky.userData.setNightMix`.
  - When `lighting.setMode('night' | 'day')` transitions, `lighting.js` smoothly cross-fades sun/moon light, shadows, hemisphere/ambient/interior/lobby/plaza lights, `scene.background`, `scene.fog`, ACESFilmic exposure, distant terrain, lamp glow, and **`env-sky-dome`** into the dark **Night Sky Dome** (`#040712` zenith → `#101c36` horizon).

## Modules in `src/three/`
- `structure.js`: floor slabs, column grid, beams, central elevator/stair core, podium.
- `facade.js`: glass curtain wall + mullions per floor, entrance canopy, roof parapet, AEGIS shield signage (`update(s, dt)`).
- `interior.js`: per-floor 2×2 zone floor plates (tagged `userData.zoneCode` for raycasting/tooltips), partitions, corridors, instanced office furniture.
- `safety.js`: emergency exit signs, stairwells, fire extinguishers, sprinklers, alarm strobes (`update(s, dt)`), evacuation path lines.
- `environment.js`: ground lawn, entrance plaza + fountain, main road, near trees/street lamps, and gradient **`env-sky-dome`** with `setNightMix(m)` for Night Mode.
- `lighting.js`: sun/moon directional shadow light (`PCFShadowMap` 2048), hemisphere/ambient, capped 12 point lights, emissive ceiling/lamp/bollard instances, day↔night cross-fade (`SKY`, `applyRenderer`).
- `statusViz.js`: zone severity tinting (via `resolveZoneVisualState` supporting `online`/`info`/`warning`/`critical`/`offline` and `ALL_CLEAR`), alert beacons, device markers, ACK particles, heatmap.
- `camera.js`: `OrbitControls` (`attach`), fly-to-floor, cutaway/explode views, floor isolation, preset views.
- `ui.js`: self-contained DOM HUD overlay (title bar + `SIMULATION` badge, floor selector with worst-severity dots, 5-state legend, view toggles `Overview`/`Cutaway`/`Explode`/`Night` + **⚡ Eco GPU** button, rich zone tooltip & click-to-target selection). Node-safe (no-op when `document` is undefined).
- `roofMech.js`: rooftop HVAC units with spinning fans, elevator overrun, helipad, lightning rods, aviation obstruction beacons (`update(s, dt)`).
- `decals.js`: procedural `CanvasTexture` floor/zone markings, evacuation arrows, elevator floor signs (`F01..F10`), crosswalks, lobby medallion.
- `cityContext.js`: intentionally empty stub (`build(ctx) -> { group, dispose }`) preserving module contract after far-city geometry was removed for GPU efficiency.
- `weather.js`: optional standalone atmosphere module (sky/clouds/rain) retained for experiments; **not wired** in `src/main.js` (day/night sky is handled by `environment.js` + `lighting.js`).

## Verification
Run from `aegis-dashboard/`:
```bash
npm test         # 61/61 PASS (node --test: pure logic, Eco GPU, Night Sky Dome, deprecation guards, i18n)
npm run build    # Vite 8 production bundle check
```
