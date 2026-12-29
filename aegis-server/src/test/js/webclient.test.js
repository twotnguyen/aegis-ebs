import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const WEBCLIENT_DIR = path.resolve(__dirname, '../../main/resources/webclient');

import {
  encodeQr,
  renderQrSvg,
  computeFormatBits,
  computeVersionBits,
  maxByteCapacity,
  rsComputeRemainder,
} from '../../main/resources/webclient/qr.js';

import {
  DICT,
  SUPPORTED_LANGS,
  t,
  formatRole,
  formatPriority,
  formatReportStatus,
  formatCategory,
} from '../../main/resources/webclient/i18n.js';

import {
  parseMagicFragment,
  buildRedactedUrl,
  buildMagicLink,
  normalizeClientBaseUrl,
  selectPrimaryLanUrl,
  buildDeviceWsUrl,
  suggestDeviceCode,
  priorityRank,
  isFullScreenPriority,
  mergeIncomingAlert,
  applyCancelOrTombstone,
  buildKnownLatestRevisionMap,
  selectActiveAlerts,
  selectBlockingEmergencyAlert,
  shouldAutoReconnectDevice,
  computeReconnectDelayMs,
  validateUsername,
  validateDeviceCode,
  validateOptionalSecret,
  evaluateRoleGrantRules,
  buildAdminUserCreatePayload,
  buildAdminUserRolePayload,
  buildAdminUserResetPayload,
  buildAdminDeviceEnrollPayload,
  buildAdminDeviceRotatePayload,
  buildAdminDevicesQueryUrl,
  computeRollCallPercent,
  DB_RESET_MODES,
  HW_TEST_COMPONENTS,
  buildAdminDbResetPayload,
  buildDeviceHwTestPayload,
  classifyHwTestOutcome,
  extractHwTelemetryChips,
} from '../../main/resources/webclient/logic.js';

// ---- Helper: independent QR reader/decoder to prove ISO/IEC 18004 compliance ----

function verifyFinderAt(modules, top, left) {
  for (let r = 0; r < 7; r++) {
    for (let c = 0; c < 7; c++) {
      const border = r === 0 || r === 6 || c === 0 || c === 6;
      const core = r >= 2 && r <= 4 && c >= 2 && c <= 4;
      const expected = border || core ? 1 : 0;
      assert.equal(
        modules[top + r][left + c],
        expected,
        `Finder mismatch at (${top + r}, ${left + c})`
      );
    }
  }
}

function gfEvalPoly(coeffs, x) {
  // GF(256) with 0x11d primitive polynomial
  const mul = (a, b) => {
    let p = 0;
    for (let i = 0; i < 8; i++) {
      if (b & 1) p ^= a;
      const hi = a & 0x80;
      a = (a << 1) & 0xff;
      if (hi) a ^= 0x1d;
      b >>>= 1;
    }
    return p;
  };
  let y = 0;
  for (let i = 0; i < coeffs.length; i++) {
    y = mul(y, x) ^ coeffs[i];
  }
  return y;
}

function decodeByteModeQr(qr) {
  const { version, ecLevel, mask, size, modules } = qr;
  // Read both copies of format info and confirm they match computeFormatBits
  const expectedFmt = computeFormatBits(ecLevel, mask);
  let copy1 = 0;
  const c1Coords = [
    [8, 0], [8, 1], [8, 2], [8, 3], [8, 4], [8, 5], [8, 7], [8, 8],
    [7, 8], [5, 8], [4, 8], [3, 8], [2, 8], [1, 8], [0, 8],
  ];
  for (const [r, c] of c1Coords) copy1 = (copy1 << 1) | modules[r][c];
  assert.equal(copy1, expectedFmt, 'Format info copy 1 mismatch');

  let copy2 = 0;
  for (let i = 0; i <= 6; i++) copy2 = (copy2 << 1) | modules[size - 1 - i][8];
  for (let i = 0; i <= 7; i++) copy2 = (copy2 << 1) | modules[8][size - 8 + i];
  assert.equal(copy2, expectedFmt, 'Format info copy 2 mismatch');

  // Verify dark module
  assert.equal(modules[4 * version + 9][8], 1, 'Dark module missing');

  // Verify version info for v >= 7
  if (version >= 7) {
    const expectedVer = computeVersionBits(version);
    let vTopRight = 0;
    let vBotLeft = 0;
    for (let i = 17; i >= 0; i--) {
      const a = Math.floor(i / 3);
      const b = size - 11 + (i % 3);
      vTopRight = (vTopRight << 1) | modules[a][b];
      vBotLeft = (vBotLeft << 1) | modules[b][a];
    }
    assert.equal(vTopRight, expectedVer, 'Top-right version info mismatch');
    assert.equal(vBotLeft, expectedVer, 'Bottom-left version info mismatch');
  }

  // Mark function modules to extract data bits in zig-zag order
  const isFunc = Array.from({ length: size }, () => new Uint8Array(size));
  const mark = (r, c) => {
    if (r >= 0 && c >= 0 && r < size && c < size) isFunc[r][c] = 1;
  };
  for (let i = 0; i < size; i++) { mark(6, i); mark(i, 6); }
  for (let r = 0; r < 9; r++) for (let c = 0; c < 9; c++) mark(r, c);
  for (let r = 0; r < 9; r++) for (let c = size - 8; c < size; c++) mark(r, c);
  for (let r = size - 8; r < size; r++) for (let c = 0; c < 9; c++) mark(r, c);
  const alignTable = [null, [], [6, 18], [6, 22], [6, 26], [6, 30], [6, 34], [6, 22, 38], [6, 24, 42], [6, 26, 46], [6, 28, 50]];
  const centers = alignTable[version];
  for (let i = 0; i < centers.length; i++) {
    for (let j = 0; j < centers.length; j++) {
      if ((i === 0 && j === 0) || (i === 0 && j === centers.length - 1) || (i === centers.length - 1 && j === 0)) continue;
      for (let dr = -2; dr <= 2; dr++) for (let dc = -2; dc <= 2; dc++) mark(centers[i] + dr, centers[j] + dc);
    }
  }
  if (version >= 7) {
    for (let i = 0; i < 18; i++) {
      const a = Math.floor(i / 3);
      const b = size - 11 + (i % 3);
      mark(a, b); mark(b, a);
    }
  }

  const maskFn = (r, c) => {
    switch (mask) {
      case 0: return (r + c) % 2 === 0;
      case 1: return r % 2 === 0;
      case 2: return c % 3 === 0;
      case 3: return (r + c) % 3 === 0;
      case 4: return (Math.floor(r / 2) + Math.floor(c / 3)) % 2 === 0;
      case 5: return ((r * c) % 2) + ((r * c) % 3) === 0;
      case 6: return (((r * c) % 2) + ((r * c) % 3)) % 2 === 0;
      case 7: return (((r + c) % 2) + ((r * c) % 3)) % 2 === 0;
    }
  };

  const bits = [];
  let upward = true;
  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5;
    for (let step = 0; step < size; step++) {
      const row = upward ? size - 1 - step : step;
      for (let dx = 0; dx < 2; dx++) {
        const col = right - dx;
        if (isFunc[row][col]) continue;
        const raw = modules[row][col];
        bits.push(maskFn(row, col) ? raw ^ 1 : raw);
      }
    }
    upward = !upward;
  }

  const bytes = new Uint8Array(Math.floor(bits.length / 8));
  for (let i = 0; i < bytes.length; i++) {
    let b = 0;
    for (let j = 0; j < 8; j++) b = (b << 1) | bits[i * 8 + j];
    bytes[i] = b;
  }

  // De-interleave & verify every RS block syndrome === 0
  const rsMeta = {
    L: [null, [19, 7, 1, 19, 0, 0], [34, 10, 1, 34, 0, 0], [55, 15, 1, 55, 0, 0], [80, 20, 1, 80, 0, 0], [108, 26, 1, 108, 0, 0], [136, 18, 2, 68, 0, 0], [156, 20, 2, 78, 0, 0], [194, 24, 2, 97, 0, 0], [232, 30, 2, 116, 0, 0], [274, 18, 2, 68, 2, 69]],
    M: [null, [16, 10, 1, 16, 0, 0], [28, 16, 1, 28, 0, 0], [44, 26, 1, 44, 0, 0], [64, 18, 2, 32, 0, 0], [86, 24, 2, 43, 0, 0], [108, 16, 4, 27, 0, 0], [124, 18, 4, 31, 0, 0], [154, 22, 2, 38, 2, 39], [182, 22, 3, 36, 2, 37], [216, 26, 4, 43, 1, 44]],
  }[ecLevel][version];
  const [totalData, ecPerBlock, g1B, g1D, g2B, g2D] = rsMeta;
  const totalBlocks = g1B + g2B;
  const blockData = Array.from({ length: totalBlocks }, (_, idx) => new Uint8Array(idx < g1B ? g1D : g2D));
  const blockEc = Array.from({ length: totalBlocks }, () => new Uint8Array(ecPerBlock));
  let pos = 0;
  const maxD = Math.max(g1D, g2D);
  for (let i = 0; i < maxD; i++) {
    for (let b = 0; b < totalBlocks; b++) {
      if (i < blockData[b].length) blockData[b][i] = bytes[pos++];
    }
  }
  for (let i = 0; i < ecPerBlock; i++) {
    for (let b = 0; b < totalBlocks; b++) {
      blockEc[b][i] = bytes[pos++];
    }
  }

  // Verify RS syndrome S(alpha^j) == 0 for every root j = 0..ecPerBlock-1 in every block
  for (let b = 0; b < totalBlocks; b++) {
    const codeword = new Uint8Array(blockData[b].length + ecPerBlock);
    codeword.set(blockData[b], 0);
    codeword.set(blockEc[b], blockData[b].length);
    let alpha = 1;
    for (let j = 0; j < ecPerBlock; j++) {
      assert.equal(gfEvalPoly(codeword, alpha), 0, `RS syndrome nonzero for block ${b}, root ${j}`);
      alpha = (alpha << 1) ^ (alpha & 0x80 ? 0x11d : 0);
    }
  }

  // Reassemble data bitstream and decode Byte mode payload
  const dataBytes = new Uint8Array(totalData);
  let off = 0;
  for (const blk of blockData) { dataBytes.set(blk, off); off += blk.length; }

  const dBits = [];
  for (const byte of dataBytes) {
    for (let i = 7; i >= 0; i--) dBits.push((byte >>> i) & 1);
  }
  let ptr = 0;
  const readBits = (n) => {
    let v = 0;
    for (let i = 0; i < n; i++) v = (v << 1) | dBits[ptr++];
    return v;
  };
  const mode = readBits(4);
  assert.equal(mode, 0b0100, 'Expected Byte mode (0100)');
  const len = readBits(version <= 9 ? 8 : 16);
  const rawPayload = new Uint8Array(len);
  for (let i = 0; i < len; i++) rawPayload[i] = readBits(8);
  return new TextDecoder().decode(rawPayload);
}

// ---- 1. QR Code Tests ------------------------------------------------------

test('qr.js: ISO/IEC 18004 format & version BCH vectors match standard', () => {
  assert.equal(computeFormatBits('L', 0), 0x77c4);
  assert.equal(computeFormatBits('M', 0), 0x5412);
  assert.equal(computeVersionBits(7), 0x07c94);
  assert.equal(computeVersionBits(8), 0x085bc);
  assert.equal(computeVersionBits(10), 0x0a4d3);
  assert.equal(maxByteCapacity(1, 'M'), 14);
  assert.equal(maxByteCapacity(10, 'M'), 213);
  assert.equal(maxByteCapacity(10, 'L'), 271);
});

test('qr.js: Reed-Solomon parity matches ISO/IEC 18004 v1-M example', () => {
  // Known RS remainder check: codeword + remainder evaluates to 0 at alpha^0..alpha^9
  const data = new Uint8Array([0x10, 0x20, 0x0c, 0x56, 0x61, 0x80, 0xec, 0x11, 0xec, 0x11, 0xec, 0x11, 0xec, 0x11, 0xec, 0x11]);
  const ec = rsComputeRemainder(data, 10);
  assert.equal(ec.length, 10);
  const full = new Uint8Array(data.length + ec.length);
  full.set(data, 0);
  full.set(ec, data.length);
  let alpha = 1;
  for (let j = 0; j < 10; j++) {
    assert.equal(gfEvalPoly(full, alpha), 0);
    alpha = (alpha << 1) ^ (alpha & 0x80 ? 0x11d : 0);
  }
});

test('qr.js: encodes LAN URLs & Magic Links up to 160+ chars with valid finders, RS & round-trip decode', () => {
  const samples = [
    'http://192.168.1.50:9445/client',
    'http://192.168.1.50:9445/client#device=DEV-A-F05-A-01&secret=XyZ9aBcDefGhIjKlMnOpQrSt',
    // 164-char Magic Link (forces v8/v9 with 2-group RS interleaving + version info blocks)
    'http://192.168.100.245:9445/client#device=DEV-A-F10-D-01&secret=' + 'A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8S9t0U1v2W3x4Y5z6a7b8c9d0e1f2g3h4i5j6k7l8m9n0o1p2q3r4s5t6u7v8w9x0',
    // 220-char payload (tests v10 16-bit byte length header + auto EC L fallback)
    'http://10.20.30.40:9445/client#device=DEV-A-F09-C-99&secret=' + 'Z'.repeat(160),
  ];

  for (const text of samples) {
    const qr = encodeQr(text);
    assert.equal(qr.size, 17 + 4 * qr.version);
    assert.equal(qr.modules.length, qr.size);
    verifyFinderAt(qr.modules, 0, 0);
    verifyFinderAt(qr.modules, 0, qr.size - 7);
    verifyFinderAt(qr.modules, qr.size - 7, 0);
    // Timing strips alternating dark/light between finders
    for (let i = 8; i < qr.size - 8; i++) {
      assert.equal(qr.modules[6][i], i % 2 === 0 ? 1 : 0);
      assert.equal(qr.modules[i][6], i % 2 === 0 ? 1 : 0);
    }
    const decoded = decodeByteModeQr(qr);
    assert.equal(decoded, text, `Round-trip decode failed for length=${text.length}`);
  }
});

test('qr.js: renderQrSvg outputs valid self-contained offline SVG with quiet zone', () => {
  const url = 'http://192.168.1.20:9445/client#device=DEV-A-F01-A-01&secret=Secret123456';
  const svg = renderQrSvg(url, { sizePx: 220, title: 'AEGIS LAN' });
  assert.match(svg, /^<svg xmlns="http:\/\/www\.w3\.org\/2000\/svg" viewBox="0 0 \d+ \d+" width="220" height="220"/);
  assert.ok(svg.includes('shape-rendering="crispEdges"'));
  assert.ok(svg.includes('<title>AEGIS LAN</title>'));
  assert.ok(svg.includes('<path d="M'));
  assert.ok(svg.endsWith('</svg>'));
});

// ---- 2. Logic Tests: Fragment Parsing, Redaction, WS URL & LAN URLs --------

test('logic.js: parseMagicFragment and buildRedactedUrl strip secrets safely', () => {
  const parsed = parseMagicFragment('#device=DEV-A-F05-A-01&secret=my%2Bsec%2Fret%3D123');
  assert.deepEqual(parsed, {
    deviceCode: 'DEV-A-F05-A-01',
    secret: 'my+sec/ret=123',
  });
  assert.deepEqual(parseMagicFragment('#device=DEV-A-F02-B-01'), {
    deviceCode: 'DEV-A-F02-B-01',
    secret: '',
  });
  assert.equal(parseMagicFragment(''), null);
  assert.equal(parseMagicFragment('#secret=orphan'), null);

  assert.equal(
    buildRedactedUrl('http://192.168.1.5:9445/client#device=DEV-A-F05-A-01&secret=TOPSECRET'),
    'http://192.168.1.5:9445/client'
  );
  assert.equal(buildRedactedUrl('http://localhost:9445/client'), 'http://localhost:9445/client');
});

test('logic.js: buildMagicLink, normalizeClientBaseUrl, selectPrimaryLanUrl, suggestDeviceCode', () => {
  assert.equal(
    buildMagicLink('http://192.168.1.10:9445', 'DEV-A-F05-A-01', 'abc+123'),
    'http://192.168.1.10:9445/client#device=DEV-A-F05-A-01&secret=abc%2B123'
  );
  assert.equal(
    buildMagicLink('http://192.168.1.10:9445/client/', 'DEV-A-F05-A-01', ''),
    'http://192.168.1.10:9445/client#device=DEV-A-F05-A-01'
  );
  assert.equal(normalizeClientBaseUrl('http://10.0.0.5:9445/'), 'http://10.0.0.5:9445/client');
  assert.equal(
    selectPrimaryLanUrl({ lanUrls: ['http://127.0.0.1:9445/client', 'http://192.168.1.25:9445/client'] }, 'http://localhost:9445'),
    'http://192.168.1.25:9445/client'
  );
  assert.equal(selectPrimaryLanUrl({ lanUrls: [] }, 'http://10.0.0.9:9445'), 'http://10.0.0.9:9445/client');
  assert.equal(suggestDeviceCode(5, 'F05-A'), 'DEV-A-F05-A-01');
  assert.equal(suggestDeviceCode(10, 'D'), 'DEV-A-F10-D-01');
});

test('logic.js: buildDeviceWsUrl builds ws/wss URL without token in query string', () => {
  assert.equal(
    buildDeviceWsUrl({ hostname: '192.168.1.12', wsPort: 9444, wsTls: false }),
    'ws://192.168.1.12:9444/device'
  );
  assert.equal(
    buildDeviceWsUrl({ hostname: 'aegis.local', wsPort: 9444, wsTls: true }),
    'wss://aegis.local:9444/device'
  );
  assert.equal(
    buildDeviceWsUrl({ hostname: '::1', wsPort: 9444, wsTls: false }),
    'ws://[::1]:9444/device'
  );
});

// ---- 3. Logic Tests: Durable Dedup, Revision Guard, Tombstones & Ranking ---

test('logic.js: mergeIncomingAlert dedups retries, enforces monotonic revision, and respects tombstones', () => {
  const store = new Map();
  const base = {
    alertId: 'a-1',
    revision: 1,
    deliveryId: 'd-1',
    priority: 'CRITICAL',
    category: 'FIRE',
    title: 'Fire Floor 5',
    instruction: 'Evacuate now',
    createdAt: '2026-12-28T10:00:00Z',
  };

  // First push -> UPSERT + popup
  const r1 = mergeIncomingAlert(store, base);
  assert.equal(r1.action, 'UPSERT');
  assert.equal(r1.shouldPopup, true);

  // Mark userAcked, then retry same (alertId, revision) -> DUPLICATE, no double-popup, preserves userAcked
  store.get('a-1').userAcked = true;
  const r2 = mergeIncomingAlert(store, { ...base, deliveryId: 'd-1-retry' });
  assert.equal(r2.action, 'DUPLICATE');
  assert.equal(r2.shouldPopup, false);
  assert.equal(store.get('a-1').userAcked, true);

  // Higher revision -> UPSERT + re-popup + resets userAcked
  const r3 = mergeIncomingAlert(store, { ...base, revision: 2, title: 'Fire Floor 5 (Updated)' });
  assert.equal(r3.action, 'UPSERT');
  assert.equal(r3.shouldPopup, true);
  assert.equal(store.get('a-1').userAcked, false);

  // Stale lower revision -> IGNORE_STALE
  const r4 = mergeIncomingAlert(store, { ...base, revision: 1 });
  assert.equal(r4.action, 'IGNORE_STALE');
  assert.equal(store.get('a-1').revision, 2);

  // Cancel tombstone -> removes from active alerts & blocks resurrection
  const c1 = applyCancelOrTombstone(store, { alertId: 'a-1', revision: 2, reason: 'Resolved' });
  assert.equal(c1.changed, true);
  assert.equal(c1.hadActive, true);
  assert.equal(selectActiveAlerts(store).length, 0);
  assert.deepEqual(buildKnownLatestRevisionMap(store), { 'a-1': 2 });

  const r5 = mergeIncomingAlert(store, { ...base, revision: 2 });
  assert.equal(r5.action, 'IGNORE_STALE');
  assert.equal(selectActiveAlerts(store).length, 0);
});

test('logic.js: priority ranking and blocking emergency overlay selection', () => {
  assert.ok(priorityRank('CRITICAL') > priorityRank('EMERGENCY'));
  assert.ok(priorityRank('EMERGENCY') > priorityRank('WARNING'));
  assert.ok(priorityRank('WARNING') > priorityRank('INFO'));
  assert.equal(isFullScreenPriority('CRITICAL'), true);
  assert.equal(isFullScreenPriority('EMERGENCY'), true);
  assert.equal(isFullScreenPriority('WARNING'), false);
  assert.equal(isFullScreenPriority('INFO'), false);

  const store = new Map();
  mergeIncomingAlert(store, { alertId: 'w1', revision: 1, priority: 'WARNING', title: 'Warn', createdAt: '2026-12-28T10:01:00Z' });
  mergeIncomingAlert(store, { alertId: 'e1', revision: 1, priority: 'EMERGENCY', title: 'Gas', createdAt: '2026-12-28T10:02:00Z' });
  mergeIncomingAlert(store, { alertId: 'c1', revision: 1, priority: 'CRITICAL', title: 'Fire', createdAt: '2026-12-28T10:00:00Z' });

  const ordered = selectActiveAlerts(store, Date.parse('2026-12-28T10:05:00Z'));
  assert.deepEqual(ordered.map((a) => a.alertId), ['c1', 'e1', 'w1']);

  const blocker = selectBlockingEmergencyAlert(store, new Set(), Date.parse('2026-12-28T10:05:00Z'));
  assert.equal(blocker.alertId, 'c1');
  store.get('c1').userAcked = true;
  assert.equal(selectBlockingEmergencyAlert(store, new Set(), Date.parse('2026-12-28T10:05:00Z')).alertId, 'e1');
});

// ---- 4. Logic Tests: Reconnect Guard (REPLACED_BY_NEW_SESSION) -------------

test('logic.js: shouldAutoReconnectDevice blocks reconnect on REPLACED_BY_NEW_SESSION & manual disconnect', () => {
  assert.equal(
    shouldAutoReconnectDevice({ manualDisconnect: false, replacedByNewSession: true, hasCredentials: true }),
    false
  );
  assert.equal(
    shouldAutoReconnectDevice({ manualDisconnect: true, replacedByNewSession: false, hasCredentials: true }),
    false
  );
  assert.equal(
    shouldAutoReconnectDevice({ sessionClosedByServer: true, hasCredentials: true }),
    false
  );
  assert.equal(
    shouldAutoReconnectDevice({ hasCredentials: false }),
    false
  );
  assert.equal(
    shouldAutoReconnectDevice({ manualDisconnect: false, replacedByNewSession: false, sessionClosedByServer: false, hasCredentials: true }),
    true
  );
  assert.equal(computeReconnectDelayMs(0, 0), 1000);
  assert.equal(computeReconnectDelayMs(2, 0), 4000);
  assert.ok(computeReconnectDelayMs(10, 0) <= 30_000);
});

// ---- 5. Logic Tests: Admin Role Grant Rules & Payload Builders -------------

test('logic.js: role grant rules & admin lifecycle payload validation', () => {
  assert.equal(validateUsername('secops_01'), true);
  assert.equal(validateUsername('a'), false);
  assert.equal(validateDeviceCode('DEV-A-F05-A-01'), true);
  assert.equal(validateDeviceCode('bad code!'), false);
  assert.equal(validateOptionalSecret(''), true);
  assert.equal(validateOptionalSecret('short'), false);
  assert.equal(validateOptionalSecret('LongEnough123'), true);

  // FLOOR_MANAGER requires floor when autoGrant or approving grant
  const fmNoFloor = evaluateRoleGrantRules('FLOOR_MANAGER', { autoGrant: true, floorNumber: null });
  assert.equal(fmNoFloor.valid, false);
  assert.equal(fmNoFloor.errorKey, 'errFloorRequired');

  const fmFloor5 = evaluateRoleGrantRules('FLOOR_MANAGER', { autoGrant: true, floorNumber: 5 });
  assert.equal(fmFloor5.valid, true);
  assert.equal(fmFloor5.effectiveFloorNumber, 5);

  // SECURITY_OPERATOR ignores floor (building-wide)
  const sec = evaluateRoleGrantRules('SECURITY_OPERATOR', { autoGrant: true, floorNumber: 3 });
  assert.equal(sec.valid, true);
  assert.equal(sec.effectiveFloorNumber, null);

  // EMPLOYEE cannot approve grant
  const emp = evaluateRoleGrantRules('EMPLOYEE', { forGrantApprove: true });
  assert.equal(emp.valid, false);
  assert.equal(emp.errorKey, 'errRoleCannotGrant');

  assert.deepEqual(
    buildAdminUserCreatePayload({ username: 'floor5mgr', role: 'FLOOR_MANAGER', autoGrant: true, floorNumber: 5 }),
    { username: 'floor5mgr', role: 'FLOOR_MANAGER', autoGrant: true, floorNumber: 5 }
  );
  assert.deepEqual(
    buildAdminUserRolePayload({ username: 'sec1', role: 'SECURITY_OPERATOR', autoGrant: true, floorNumber: 4 }),
    { username: 'sec1', role: 'SECURITY_OPERATOR', autoGrant: true }
  );
  assert.deepEqual(
    buildAdminUserResetPayload({ username: 'sec1', password: '' }),
    { username: 'sec1' }
  );
  assert.deepEqual(
    buildAdminDeviceEnrollPayload({ deviceCode: 'DEV-A-F05-B-09', floorNumber: 5, zoneCode: 'F05-B', secret: 'MySecret1234' }),
    { deviceCode: 'DEV-A-F05-B-09', floorNumber: 5, zoneCode: 'F05-B', secret: 'MySecret1234' }
  );
  assert.deepEqual(
    buildAdminDeviceRotatePayload({ deviceCode: 'DEV-A-F05-B-09' }),
    { deviceCode: 'DEV-A-F05-B-09' }
  );
  assert.equal(
    buildAdminDevicesQueryUrl({ query: 'F05', floor: 5, onlyEnabled: true, limit: 100 }),
    '/api/admin/devices?query=F05&floor=5&onlyEnabled=true&limit=100'
  );
  assert.equal(computeRollCallPercent({ targeted: 10, userAcked: 7 }), 70);
  assert.equal(computeRollCallPercent({ targeted: 0, userAcked: 0 }), 0);
});

// ---- 6. i18n Tests: Strict VI / EN Key Parity ------------------------------

test('i18n.js: VI and EN dictionaries have 100% key parity and non-empty strings', () => {
  assert.deepEqual(SUPPORTED_LANGS, ['vi', 'en']);
  const viKeys = Object.keys(DICT.vi).sort();
  const enKeys = Object.keys(DICT.en).sort();
  assert.deepEqual(viKeys, enKeys, 'VI and EN key sets must match identically');

  for (const key of viKeys) {
    assert.equal(typeof DICT.vi[key], 'string', `vi.${key} must be string`);
    assert.equal(typeof DICT.en[key], 'string', `en.${key} must be string`);
    assert.ok(DICT.vi[key].trim().length > 0, `vi.${key} must be non-empty`);
    assert.ok(DICT.en[key].trim().length > 0, `en.${key} must be non-empty`);
    // Verify placeholder tokens {foo} match between VI and EN
    const viVars = [...DICT.vi[key].matchAll(/\{([A-Za-z0-9_]+)\}/g)].map((m) => m[1]).sort();
    const enVars = [...DICT.en[key].matchAll(/\{([A-Za-z0-9_]+)\}/g)].map((m) => m[1]).sort();
    assert.deepEqual(viVars, enVars, `Placeholder mismatch for key "${key}"`);
  }

  assert.equal(t('vi', 'floorN', { n: 5 }), 'Tầng 5');
  assert.equal(t('en', 'floorN', { n: 5 }), 'Floor 5');
  assert.equal(formatRole('vi', 'SYSTEM_ADMIN'), 'Quản trị hệ thống');
  assert.equal(formatPriority('en', 'CRITICAL'), 'Critical');
  assert.equal(formatReportStatus('vi', 'RESOLVED'), 'Đã hoàn tất');
  assert.equal(formatCategory('en', 'FIRE'), 'Fire / Smoke');
});

// ---- 7. Exhaustive QR V1..V10 & Static Asset Integrity Tests ---------------

test('qr.js: every version V1..V10 across EC levels L and M round-trips with zero RS syndrome', () => {
  for (const ecLevel of ['M', 'L']) {
    for (let v = 1; v <= 10; v++) {
      const cap = maxByteCapacity(v, ecLevel);
      const payload = `http://10.0.0.${v}:9445/client#d=`.slice(0, cap).padEnd(cap, 'X');
      const qr = encodeQr(payload, { ecLevel, strictEc: true });
      assert.equal(qr.version, v, `Expected version ${v} for ${ecLevel} len=${cap}`);
      assert.equal(qr.ecLevel, ecLevel);
      assert.equal(qr.size, 17 + 4 * v);
      assert.equal(decodeByteModeQr(qr), payload, `Round-trip mismatch at V${v}-${ecLevel}`);
    }
  }
});

test('logic.js: expired alerts are excluded and invalid admin inputs throw expected i18n error keys', () => {
  const store = new Map();
  mergeIncomingAlert(store, {
    alertId: 'exp-1',
    revision: 1,
    priority: 'CRITICAL',
    title: 'Expired Drill',
    createdAt: '2026-12-28T09:00:00Z',
    expiresAt: '2026-12-28T09:10:00Z',
  });
  assert.equal(selectActiveAlerts(store, Date.parse('2026-12-28T09:05:00Z')).length, 1);
  assert.equal(selectActiveAlerts(store, Date.parse('2026-12-28T09:11:00Z')).length, 0);

  // Tombstone arriving before any prior alert push still records tombstone
  const tomb = applyCancelOrTombstone(store, { alertId: 'unseen-1', revision: 1, reason: 'Cancelled' });
  assert.equal(tomb.changed, true);
  assert.equal(tomb.hadActive, false);
  assert.equal(buildKnownLatestRevisionMap(store)['unseen-1'], 1);

  assert.throws(() => buildAdminUserCreatePayload({ username: 'a', role: 'EMPLOYEE' }), /errInvalidUsername/);
  assert.throws(
    () => buildAdminUserCreatePayload({ username: 'valid_user', role: 'FLOOR_MANAGER', autoGrant: true }),
    /errFloorRequired/
  );
  assert.throws(
    () => buildAdminUserCreatePayload({ username: 'valid_user', role: 'EMPLOYEE', password: '123' }),
    /errInvalidSecret/
  );
  assert.throws(
    () => buildAdminDeviceEnrollPayload({ deviceCode: 'bad code', floorNumber: 1, zoneCode: 'F01-A' }),
    /errInvalidDeviceCode/
  );
  assert.throws(
    () => buildAdminDeviceRotatePayload({ deviceCode: 'DEV-A-F01-A-01', secret: 'short' }),
    /errInvalidSecret/
  );
});

test('webclient static bundle: offline-only (zero CDN), /client/ paths, valid i18n keys & DOM IDs', () => {
  const html = fs.readFileSync(path.join(WEBCLIENT_DIR, 'index.html'), 'utf8');
  const css = fs.readFileSync(path.join(WEBCLIENT_DIR, 'styles.css'), 'utf8');
  const appJs = fs.readFileSync(path.join(WEBCLIENT_DIR, 'app.js'), 'utf8');

  // Absolute /client/... asset paths so both /client and /client/ work cleanly
  assert.ok(html.includes('href="/client/styles.css"'), 'index.html must reference /client/styles.css');
  assert.ok(html.includes('src="/client/app.js"'), 'index.html must reference /client/app.js');
  assert.ok(appJs.includes("from '/client/qr.js'"));
  assert.ok(appJs.includes("from '/client/i18n.js'"));
  assert.ok(appJs.includes("from '/client/logic.js'"));

  // Zero external CDNs or remote scripts/fonts
  for (const [name, content] of [['index.html', html], ['styles.css', css], ['app.js', appJs]]) {
    assert.doesNotMatch(
      content,
      /https?:\/\/(cdn\.|unpkg\.|cdnjs\.|fonts\.googleapis|fonts\.gstatic|jsdelivr)/i,
      `${name} must not reference external CDNs`
    );
  }

  // Every data-i18n & data-i18n-placeholder key in index.html must exist in both VI and EN
  for (const m of html.matchAll(/data-i18n(?:-placeholder)?="([A-Za-z0-9_]+)"/g)) {
    const key = m[1];
    assert.ok(Object.prototype.hasOwnProperty.call(DICT.vi, key), `Missing VI key in index.html: ${key}`);
    assert.ok(Object.prototype.hasOwnProperty.call(DICT.en, key), `Missing EN key in index.html: ${key}`);
  }

  // Every static t(state.lang, 'key') call in app.js must exist in both VI and EN
  for (const m of appJs.matchAll(/\bt\(\s*state\.lang\s*,\s*'([A-Za-z0-9_]+)'/g)) {
    const key = m[1];
    assert.ok(Object.prototype.hasOwnProperty.call(DICT.vi, key), `Missing VI key in app.js: ${key}`);
    assert.ok(Object.prototype.hasOwnProperty.call(DICT.en, key), `Missing EN key in app.js: ${key}`);
  }

  // Every top-level $('id') outside modal-created IDs must exist in index.html
  const htmlIds = new Set([...html.matchAll(/\bid="([A-Za-z0-9_-]+)"/g)].map((m) => m[1]));
  const modalIds = new Set([...appJs.matchAll(/\bid="([A-Za-z0-9_-]+)"/g)].map((m) => m[1]));
  for (const m of appJs.matchAll(/\$\('([A-Za-z0-9_-]+)'\)/g)) {
    const id = m[1];
    assert.ok(
      htmlIds.has(id) || modalIds.has(id),
      `DOM id $('${id}') referenced in app.js not found in index.html or modal templates`
    );
  }

  // Unified AEGIS design tokens present in styles.css
  for (const token of ['#F6F8FB', '#FFFFFF', '#0B1120', '#111827', '#0284C7', '#38BDF8', '#DC2626', '#059669']) {
    assert.ok(css.includes(token), `styles.css missing required AEGIS token ${token}`);
  }

  // Admin audit action filter includes actual AlertService/AdminService action names
  for (const action of [
    'PUBLISH',
    'UPDATE',
    'CANCEL',
    'USER_CREATED',
    'USER_ROLE_UPDATED',
    'USER_PASSWORD_RESET',
    'DEVICE_ENROLLED',
    'DEVICE_SECRET_ROTATED',
    'DEVICE_HW_TEST',
    'DB_RESET',
  ]) {
    assert.ok(html.includes(`value="${action}"`), `index.html missing audit filter option ${action}`);
  }

  // navigator.vibrate must be guarded by userActivation and vibrating state (0 Chrome console errors on boot)
  assert.ok(appJs.includes('navigator.userActivation.hasBeenActive'), 'app.js must guard vibrate/audio with userActivation');
  assert.ok(appJs.includes('if (this.vibrating)'), 'app.js stopSiren must only call navigator.vibrate(0) when vibrating');
});

// ---- 8. Phase 2 Tests: DB Reset & Remote Board Hardware Self-Test ----------

test('logic.js: buildAdminDbResetPayload enforces valid mode and exact RESET confirmation', () => {
  assert.deepEqual(DB_RESET_MODES, ['FACTORY', 'HISTORY_ONLY']);
  assert.deepEqual(buildAdminDbResetPayload({ mode: 'FACTORY', confirm: 'RESET' }), {
    mode: 'FACTORY',
    confirm: 'RESET',
  });
  assert.deepEqual(buildAdminDbResetPayload({ mode: 'history_only', confirm: 'RESET' }), {
    mode: 'HISTORY_ONLY',
    confirm: 'RESET',
  });
  assert.throws(() => buildAdminDbResetPayload({ mode: 'FACTORY', confirm: 'reset' }), /errResetConfirmMismatch/);
  assert.throws(() => buildAdminDbResetPayload({ mode: 'FACTORY', confirm: '' }), /errResetConfirmMismatch/);
  assert.throws(() => buildAdminDbResetPayload({ mode: 'DROP_ALL', confirm: 'RESET' }), /errInvalidResetMode/);
});

test('logic.js: buildDeviceHwTestPayload, classifyHwTestOutcome & extractHwTelemetryChips', () => {
  assert.equal(HW_TEST_COMPONENTS.length, 13);
  for (const c of [
    'ALL', 'LED_RED', 'LED_YELLOW', 'LED_GREEN', 'LED_ALL',
    'RGB', 'BUZZER', 'TFT', 'TOUCH', 'BUTTONS', 'SENSORS', 'FLASH', 'EXIT',
  ]) {
    assert.ok(HW_TEST_COMPONENTS.includes(c), `Missing component ${c}`);
    assert.ok(DICT.vi[`hwComp_${c}`], `Missing VI label for hwComp_${c}`);
    assert.ok(DICT.en[`hwComp_${c}`], `Missing EN label for hwComp_${c}`);
  }

  assert.deepEqual(buildDeviceHwTestPayload({ deviceCode: 'DEV-A-F05-A-01', component: 'all' }), {
    deviceCode: 'DEV-A-F05-A-01',
    component: 'ALL',
  });
  assert.deepEqual(
    buildDeviceHwTestPayload({ deviceCode: 'DEV-A-F05-A-01', component: 'BUZZER', durationMs: 1500 }),
    { deviceCode: 'DEV-A-F05-A-01', component: 'BUZZER', durationMs: 1500 }
  );
  assert.throws(() => buildDeviceHwTestPayload({ deviceCode: 'bad code', component: 'ALL' }), /errInvalidDeviceCode/);
  assert.throws(
    () => buildDeviceHwTestPayload({ deviceCode: 'DEV-A-F05-A-01', component: 'LASER' }),
    /errInvalidHwComponent/
  );

  // Outcome classification: PASS, FAIL, OFFLINE, TIMEOUT
  const passRes = classifyHwTestOutcome({
    ok: true,
    passed: true,
    summary: 'All 7 checks passed',
    durationMs: 3420,
    details: {
      ky026Do: 1,
      ky026AoMv: 3120,
      mq2AoMv: 420,
      mq2BaselineMv: 410,
      mq2DeltaMv: 10,
      flashOk: true,
      flashUsedBytes: 12288,
      flashTotalBytes: 131072,
      inboxCount: 2,
      rssiDbm: -54,
      freeHeap: 215040,
      freePsram: 8388608,
      touchCalibrated: true,
      btnAck: false,
      btnSos: false,
      btnBoot: false,
      items: [{ component: 'LED_ALL', passed: true, summary: 'R/Y/G pulsed' }],
    },
  });
  assert.equal(passRes.badge, 'PASS');
  assert.equal(passRes.tone, 'ok');
  assert.equal(passRes.durationMs, 3420);

  const chips = extractHwTelemetryChips(passRes.details);
  const chipMap = Object.fromEntries(chips.map((c) => [c.key, c.value]));
  assert.equal(chipMap['KY-026'], 'DO=HIGH / 3120 mV');
  assert.equal(chipMap['MQ-2'], '420 mV / base 410 / Δ10');
  assert.equal(chipMap['Flash'], 'OK (12/128 KB)');
  assert.equal(chipMap['Wi-Fi RSSI'], '-54 dBm');
  assert.equal(chipMap['Touch Cal'], 'NVS OK');

  const offlineRes = classifyHwTestOutcome({ code: 'DEVICE_OFFLINE', message: 'device is not online' });
  assert.equal(offlineRes.badge, 'OFFLINE');
  assert.equal(offlineRes.tone, 'warn');

  const timeoutRes = classifyHwTestOutcome({ code: 'TIMEOUT', message: 'timed out after 12s' });
  assert.equal(timeoutRes.badge, 'TIMEOUT');
  assert.equal(timeoutRes.tone, 'warn');

  const failRes = classifyHwTestOutcome({ ok: true, passed: false, summary: 'Blocked by active emergency alert' });
  assert.equal(failRes.badge, 'FAIL');
  assert.equal(failRes.tone, 'danger');
});
