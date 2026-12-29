/**
 * Pure ES-module ISO/IEC 18004 QR Code encoder & SVG renderer.
 * Zero external dependencies, 100% offline.
 *
 * Supports Byte mode (UTF-8), Versions 1..10, Error Correction Levels L and M,
 * Reed-Solomon error correction over GF(256), BCH(15,5) format info,
 * BCH(18,6) version info (v7..10), and all 8 masks with ISO penalty scoring.
 */

// ---- GF(256) arithmetic (primitive polynomial 0x11D) -------------------------

const GF_EXP = new Uint8Array(512);
const GF_LOG = new Uint8Array(256);
{
  let v = 1;
  for (let i = 0; i < 255; i++) {
    GF_EXP[i] = v;
    GF_LOG[v] = i;
    v <<= 1;
    if (v & 0x100) v ^= 0x11d;
  }
  for (let i = 255; i < 512; i++) {
    GF_EXP[i] = GF_EXP[i - 255];
  }
}

function gfMul(a, b) {
  if (a === 0 || b === 0) return 0;
  return GF_EXP[GF_LOG[a] + GF_LOG[b]];
}

/**
 * Computes Reed-Solomon generator polynomial of degree `degree` over GF(256).
 * Returns coefficients from x^(degree-1) down to x^0 (implicit leading 1).
 */
export function rsGeneratorPoly(degree) {
  let poly = new Uint8Array(degree);
  poly[degree - 1] = 1;
  let root = 1;
  for (let i = 0; i < degree; i++) {
    for (let j = 0; j < degree; j++) {
      poly[j] = gfMul(poly[j], root);
      if (j + 1 < degree) poly[j] ^= poly[j + 1];
    }
    root = gfMul(root, 2);
  }
  return poly;
}

/**
 * Computes `ecCount` Reed-Solomon parity bytes for `data`.
 */
export function rsComputeRemainder(data, ecCount) {
  const gen = rsGeneratorPoly(ecCount);
  const rem = new Uint8Array(ecCount);
  for (let i = 0; i < data.length; i++) {
    const factor = data[i] ^ rem[0];
    for (let j = 0; j < ecCount - 1; j++) {
      rem[j] = rem[j + 1] ^ gfMul(gen[j], factor);
    }
    rem[ecCount - 1] = gfMul(gen[ecCount - 1], factor);
  }
  return rem;
}

// ---- ISO/IEC 18004 Tables (Versions 1..10, EC Levels L & M) ----------------

/**
 * Alignment pattern center coordinates for Versions 1..10.
 */
const ALIGN_CENTERS = [
  null,
  [],            // v1
  [6, 18],       // v2
  [6, 22],       // v3
  [6, 26],       // v4
  [6, 30],       // v5
  [6, 34],       // v6
  [6, 22, 38],   // v7
  [6, 24, 42],   // v8
  [6, 26, 46],   // v9
  [6, 28, 50],   // v10
];

/**
 * RS block table for Versions 1..10, Levels L and M.
 * Entry: [totalDataCodewords, ecPerBlock, g1Blocks, g1Data, g2Blocks, g2Data]
 * Verified against ISO/IEC 18004 Table 9.
 */
const RS_TABLE = {
  L: [
    null,
    [19, 7, 1, 19, 0, 0],     // v1:  26 total
    [34, 10, 1, 34, 0, 0],    // v2:  44 total
    [55, 15, 1, 55, 0, 0],    // v3:  70 total
    [80, 20, 1, 80, 0, 0],    // v4: 100 total
    [108, 26, 1, 108, 0, 0],  // v5: 134 total
    [136, 18, 2, 68, 0, 0],   // v6: 172 total
    [156, 20, 2, 78, 0, 0],   // v7: 196 total
    [194, 24, 2, 97, 0, 0],   // v8: 242 total
    [232, 30, 2, 116, 0, 0],  // v9: 292 total
    [274, 18, 2, 68, 2, 69],  // v10: 346 total
  ],
  M: [
    null,
    [16, 10, 1, 16, 0, 0],    // v1:  26 total
    [28, 16, 1, 28, 0, 0],    // v2:  44 total
    [44, 26, 1, 44, 0, 0],    // v3:  70 total
    [64, 18, 2, 32, 0, 0],    // v4: 100 total
    [86, 24, 2, 43, 0, 0],    // v5: 134 total
    [108, 16, 4, 27, 0, 0],   // v6: 172 total
    [124, 18, 4, 31, 0, 0],   // v7: 196 total
    [154, 22, 2, 38, 2, 39],  // v8: 242 total
    [182, 22, 3, 36, 2, 37],  // v9: 292 total
    [216, 26, 4, 43, 1, 44],  // v10: 346 total
  ],
};

/** ISO/IEC 18004 Format EC indicator bits: L=01, M=00 */
const EC_FORMAT_BITS = { L: 0b01, M: 0b00 };

/**
 * Computes 15-bit masked format info (BCH(15,5) with generator 0x537, mask 0x5412).
 */
export function computeFormatBits(ecLevel, mask) {
  const ecBits = EC_FORMAT_BITS[ecLevel];
  if (ecBits === undefined) throw new Error(`Unsupported EC level: ${ecLevel}`);
  const data = (ecBits << 3) | (mask & 0x7);
  let rem = data;
  for (let i = 0; i < 10; i++) {
    rem = (rem << 1) ^ (((rem >>> 9) & 1) * 0x537);
  }
  return (((data << 10) | rem) ^ 0x5412) & 0x7fff;
}

/**
 * Computes 18-bit version info (BCH(18,6) with generator 0x1F25) for versions 7..10.
 */
export function computeVersionBits(version) {
  if (version < 7 || version > 10) return 0;
  let rem = version;
  for (let i = 0; i < 12; i++) {
    rem = (rem << 1) ^ (((rem >>> 11) & 1) * 0x1f25);
  }
  return ((version << 12) | rem) & 0x3ffff;
}

/**
 * Maximum UTF-8 byte capacity for Byte mode at given (version, ecLevel).
 */
export function maxByteCapacity(version, ecLevel) {
  const row = RS_TABLE[ecLevel]?.[version];
  if (!row) return 0;
  const totalDataBits = row[0] * 8;
  const countBits = version <= 9 ? 8 : 16;
  const headerBits = 4 + countBits;
  return Math.floor((totalDataBits - headerBits) / 8);
}

/**
 * Selects the smallest version (1..10) that fits `byteLength` bytes.
 * Prefers requested `ecLevel` ('M' default); if payload exceeds v10-M (213 B),
 * automatically falls back to 'L' (up to 271 B) unless `strictEc` is true.
 */
function chooseVersionAndEc(byteLength, preferredEc = 'M', strictEc = false) {
  const ec = preferredEc === 'L' ? 'L' : 'M';
  for (let v = 1; v <= 10; v++) {
    if (byteLength <= maxByteCapacity(v, ec)) {
      return { version: v, ecLevel: ec };
    }
  }
  if (!strictEc && ec === 'M') {
    for (let v = 1; v <= 10; v++) {
      if (byteLength <= maxByteCapacity(v, 'L')) {
        return { version: v, ecLevel: 'L' };
      }
    }
  }
  throw new RangeError(`QR payload too large (${byteLength} bytes; max 271 bytes for v10-L)`);
}

// ---- Bit buffer & codeword interleaving ------------------------------------

function buildDataCodewords(utf8Bytes, version, ecLevel) {
  const totalDataCodewords = RS_TABLE[ecLevel][version][0];
  const capacityBits = totalDataCodewords * 8;
  const bits = [];

  const pushBits = (value, count) => {
    for (let i = count - 1; i >= 0; i--) {
      bits.push((value >>> i) & 1);
    }
  };

  // Mode indicator: Byte mode = 0100
  pushBits(0b0100, 4);
  // Character count indicator: 8 bits (v1..9) or 16 bits (v10)
  pushBits(utf8Bytes.length, version <= 9 ? 8 : 16);
  // Payload bytes
  for (let i = 0; i < utf8Bytes.length; i++) {
    pushBits(utf8Bytes[i], 8);
  }
  // Terminator (up to 4 zero bits)
  const term = Math.min(4, capacityBits - bits.length);
  for (let i = 0; i < term; i++) bits.push(0);
  // Pad to byte boundary
  while (bits.length % 8 !== 0) bits.push(0);

  // Convert to byte array + pad with 0xEC / 0x11
  const out = new Uint8Array(totalDataCodewords);
  let idx = 0;
  for (let i = 0; i < bits.length; i += 8) {
    let b = 0;
    for (let j = 0; j < 8; j++) b = (b << 1) | bits[i + j];
    out[idx++] = b;
  }
  const padBytes = [0xec, 0x11];
  let padToggle = 0;
  while (idx < totalDataCodewords) {
    out[idx++] = padBytes[padToggle];
    padToggle ^= 1;
  }
  return out;
}

function interleaveBlocks(dataCodewords, version, ecLevel) {
  const [, ecPerBlock, g1Blocks, g1Data, g2Blocks, g2Data] = RS_TABLE[ecLevel][version];
  const dataBlocks = [];
  const ecBlocks = [];
  let offset = 0;

  for (let b = 0; b < g1Blocks; b++) {
    const slice = dataCodewords.subarray(offset, offset + g1Data);
    offset += g1Data;
    dataBlocks.push(slice);
    ecBlocks.push(rsComputeRemainder(slice, ecPerBlock));
  }
  for (let b = 0; b < g2Blocks; b++) {
    const slice = dataCodewords.subarray(offset, offset + g2Data);
    offset += g2Data;
    dataBlocks.push(slice);
    ecBlocks.push(rsComputeRemainder(slice, ecPerBlock));
  }

  const totalBlocks = g1Blocks + g2Blocks;
  const maxDataLen = Math.max(g1Data, g2Data);
  const totalBytes = dataCodewords.length + totalBlocks * ecPerBlock;
  const result = new Uint8Array(totalBytes);
  let pos = 0;

  for (let i = 0; i < maxDataLen; i++) {
    for (let b = 0; b < totalBlocks; b++) {
      if (i < dataBlocks[b].length) {
        result[pos++] = dataBlocks[b][i];
      }
    }
  }
  for (let i = 0; i < ecPerBlock; i++) {
    for (let b = 0; b < totalBlocks; b++) {
      result[pos++] = ecBlocks[b][i];
    }
  }
  return result;
}

// ---- Matrix construction & masking -----------------------------------------

function createEmptyGrid(size) {
  return Array.from({ length: size }, () => new Uint8Array(size));
}

function setFunctionModule(modules, isFunc, r, c, dark) {
  if (r < 0 || c < 0 || r >= modules.length || c >= modules.length) return;
  modules[r][c] = dark ? 1 : 0;
  isFunc[r][c] = 1;
}

function drawFinderPattern(modules, isFunc, topRow, leftCol) {
  for (let dr = -1; dr <= 7; dr++) {
    for (let dc = -1; dc <= 7; dc++) {
      const r = topRow + dr;
      const c = leftCol + dc;
      if (r < 0 || c < 0 || r >= modules.length || c >= modules.length) continue;
      const inOuter = dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6;
      const onBorder = dr === 0 || dr === 6 || dc === 0 || dc === 6;
      const inCore = dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4;
      setFunctionModule(modules, isFunc, r, c, inOuter && (onBorder || inCore));
    }
  }
}

function drawAlignmentPattern(modules, isFunc, centerRow, centerCol) {
  for (let dr = -2; dr <= 2; dr++) {
    for (let dc = -2; dc <= 2; dc++) {
      const dist = Math.max(Math.abs(dr), Math.abs(dc));
      setFunctionModule(modules, isFunc, centerRow + dr, centerCol + dc, dist !== 1);
    }
  }
}

function drawFunctionPatterns(modules, isFunc, version) {
  const size = modules.length;

  // Timing patterns (drawn first; finders overwrite ends cleanly)
  for (let i = 0; i < size; i++) {
    setFunctionModule(modules, isFunc, 6, i, i % 2 === 0);
    setFunctionModule(modules, isFunc, i, 6, i % 2 === 0);
  }

  // 3 Finder patterns + separators
  drawFinderPattern(modules, isFunc, 0, 0);
  drawFinderPattern(modules, isFunc, 0, size - 7);
  drawFinderPattern(modules, isFunc, size - 7, 0);

  // Alignment patterns
  const centers = ALIGN_CENTERS[version];
  const n = centers.length;
  for (let i = 0; i < n; i++) {
    for (let j = 0; j < n; j++) {
      // Skip the 3 corners occupied by finder patterns
      if ((i === 0 && j === 0) || (i === 0 && j === n - 1) || (i === n - 1 && j === 0)) {
        continue;
      }
      drawAlignmentPattern(modules, isFunc, centers[i], centers[j]);
    }
  }

  // Reserve format info slots (values written after mask selection)
  drawFormatBits(modules, isFunc, 0);

  // Dark module at (4*v + 9, 8)
  setFunctionModule(modules, isFunc, 4 * version + 9, 8, true);

  // Version info (v7..10)
  if (version >= 7) {
    const vBits = computeVersionBits(version);
    for (let i = 0; i < 18; i++) {
      const bit = ((vBits >>> i) & 1) === 1;
      const a = Math.floor(i / 3);
      const b = size - 11 + (i % 3);
      setFunctionModule(modules, isFunc, a, b, bit);
      setFunctionModule(modules, isFunc, b, a, bit);
    }
  }
}

function drawFormatBits(modules, isFunc, formatBits) {
  const size = modules.length;
  // Copy 1: around top-left finder
  // Horizontal strip (row 8): bits 14..9 -> cols 0..5; bit 8 -> col 7; bit 7 -> col 8
  for (let i = 0; i <= 5; i++) {
    setFunctionModule(modules, isFunc, 8, i, ((formatBits >>> (14 - i)) & 1) === 1);
  }
  setFunctionModule(modules, isFunc, 8, 7, ((formatBits >>> 8) & 1) === 1);
  setFunctionModule(modules, isFunc, 8, 8, ((formatBits >>> 7) & 1) === 1);
  setFunctionModule(modules, isFunc, 7, 8, ((formatBits >>> 6) & 1) === 1);
  // Vertical strip (col 8): bits 5..0 -> rows 5..0
  for (let i = 0; i <= 5; i++) {
    setFunctionModule(modules, isFunc, 5 - i, 8, ((formatBits >>> (5 - i)) & 1) === 1);
  }

  // Copy 2: bottom-left (bits 14..8) & top-right (bits 7..0)
  for (let i = 0; i <= 6; i++) {
    setFunctionModule(modules, isFunc, size - 1 - i, 8, ((formatBits >>> (14 - i)) & 1) === 1);
  }
  for (let i = 0; i <= 7; i++) {
    setFunctionModule(modules, isFunc, 8, size - 8 + i, ((formatBits >>> (7 - i)) & 1) === 1);
  }
}

function drawCodewords(modules, isFunc, codewords) {
  const size = modules.length;
  let bitIndex = 0;
  const totalBits = codewords.length * 8;
  let upward = true;

  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5; // skip vertical timing column
    for (let step = 0; step < size; step++) {
      const row = upward ? size - 1 - step : step;
      for (let dx = 0; dx < 2; dx++) {
        const col = right - dx;
        if (isFunc[row][col]) continue;
        let dark = false;
        if (bitIndex < totalBits) {
          dark = ((codewords[bitIndex >>> 3] >>> (7 - (bitIndex & 7))) & 1) === 1;
          bitIndex++;
        }
        modules[row][col] = dark ? 1 : 0;
      }
    }
    upward = !upward;
  }
}

function maskCondition(mask, r, c) {
  switch (mask) {
    case 0: return (r + c) % 2 === 0;
    case 1: return r % 2 === 0;
    case 2: return c % 3 === 0;
    case 3: return (r + c) % 3 === 0;
    case 4: return (Math.floor(r / 2) + Math.floor(c / 3)) % 2 === 0;
    case 5: return ((r * c) % 2) + ((r * c) % 3) === 0;
    case 6: return (((r * c) % 2) + ((r * c) % 3)) % 2 === 0;
    case 7: return (((r + c) % 2) + ((r * c) % 3)) % 2 === 0;
    default: return false;
  }
}

function applyMask(modules, isFunc, mask) {
  const size = modules.length;
  for (let r = 0; r < size; r++) {
    for (let c = 0; c < size; c++) {
      if (!isFunc[r][c] && maskCondition(mask, r, c)) {
        modules[r][c] ^= 1;
      }
    }
  }
}

function countFinderLikePatterns(line) {
  let count = 0;
  const n = line.length;
  for (let i = 0; i <= n - 11; i++) {
    // 10111010000
    if (
      line[i] === 1 && line[i + 1] === 0 && line[i + 2] === 1 && line[i + 3] === 1 &&
      line[i + 4] === 1 && line[i + 5] === 0 && line[i + 6] === 1 && line[i + 7] === 0 &&
      line[i + 8] === 0 && line[i + 9] === 0 && line[i + 10] === 0
    ) {
      count++;
    }
    // 00001011101
    if (
      line[i] === 0 && line[i + 1] === 0 && line[i + 2] === 0 && line[i + 3] === 0 &&
      line[i + 4] === 1 && line[i + 5] === 0 && line[i + 6] === 1 && line[i + 7] === 1 &&
      line[i + 8] === 1 && line[i + 9] === 0 && line[i + 10] === 1
    ) {
      count++;
    }
  }
  return count;
}

function evaluatePenalty(modules) {
  const size = modules.length;
  let penalty = 0;

  // Rule 1: Adjacent modules in row/column with same color (>= 5)
  for (let r = 0; r < size; r++) {
    let runColor = modules[r][0];
    let runLen = 1;
    for (let c = 1; c < size; c++) {
      if (modules[r][c] === runColor) {
        runLen++;
      } else {
        if (runLen >= 5) penalty += 3 + (runLen - 5);
        runColor = modules[r][c];
        runLen = 1;
      }
    }
    if (runLen >= 5) penalty += 3 + (runLen - 5);
    penalty += countFinderLikePatterns(modules[r]) * 40;
  }

  const colBuf = new Uint8Array(size);
  for (let c = 0; c < size; c++) {
    let runColor = modules[0][c];
    let runLen = 1;
    colBuf[0] = runColor;
    for (let r = 1; r < size; r++) {
      const v = modules[r][c];
      colBuf[r] = v;
      if (v === runColor) {
        runLen++;
      } else {
        if (runLen >= 5) penalty += 3 + (runLen - 5);
        runColor = v;
        runLen = 1;
      }
    }
    if (runLen >= 5) penalty += 3 + (runLen - 5);
    penalty += countFinderLikePatterns(colBuf) * 40;
  }

  // Rule 2: 2x2 blocks of same color
  for (let r = 0; r < size - 1; r++) {
    for (let c = 0; c < size - 1; c++) {
      const v = modules[r][c];
      if (v === modules[r][c + 1] && v === modules[r + 1][c] && v === modules[r + 1][c + 1]) {
        penalty += 3;
      }
    }
  }

  // Rule 4: Dark/light balance
  let darkCount = 0;
  for (let r = 0; r < size; r++) {
    for (let c = 0; c < size; c++) darkCount += modules[r][c];
  }
  const total = size * size;
  const k = Math.floor(Math.abs(darkCount * 20 - total * 10) / total);
  penalty += k * 10;

  return penalty;
}

// ---- Public API ------------------------------------------------------------

/**
 * Encodes `text` (UTF-8) into a spec-compliant QR matrix.
 * @param {string} text
 * @param {{ ecLevel?: 'L'|'M', strictEc?: boolean }} [options]
 * @returns {{ version: number, ecLevel: 'L'|'M', mask: number, size: number, modules: Uint8Array[] }}
 */
export function encodeQr(text, options = {}) {
  if (typeof text !== 'string') throw new TypeError('QR text must be a string');
  const utf8Bytes = new TextEncoder().encode(text);
  const { version, ecLevel } = chooseVersionAndEc(
    utf8Bytes.length,
    options.ecLevel || 'M',
    Boolean(options.strictEc)
  );
  const size = 17 + 4 * version;
  const dataCodewords = buildDataCodewords(utf8Bytes, version, ecLevel);
  const allCodewords = interleaveBlocks(dataCodewords, version, ecLevel);

  const modules = createEmptyGrid(size);
  const isFunc = createEmptyGrid(size);
  drawFunctionPatterns(modules, isFunc, version);
  drawCodewords(modules, isFunc, allCodewords);

  // Choose optimal mask (0..7)
  let bestMask = 0;
  let bestPenalty = Infinity;
  for (let m = 0; m < 8; m++) {
    applyMask(modules, isFunc, m);
    drawFormatBits(modules, isFunc, computeFormatBits(ecLevel, m));
    const p = evaluatePenalty(modules);
    if (p < bestPenalty) {
      bestPenalty = p;
      bestMask = m;
    }
    applyMask(modules, isFunc, m); // XOR is self-inverse
  }

  applyMask(modules, isFunc, bestMask);
  drawFormatBits(modules, isFunc, computeFormatBits(ecLevel, bestMask));

  return { version, ecLevel, mask: bestMask, size, modules };
}

/**
 * Renders `text` directly as a crisp, self-contained offline SVG string
 * with a standard 4-module white quiet zone.
 * @param {string} text
 * @param {{ ecLevel?: 'L'|'M', margin?: number, sizePx?: number, fg?: string, bg?: string, title?: string }} [options]
 * @returns {string}
 */
export function renderQrSvg(text, options = {}) {
  const qr = encodeQr(text, options);
  const margin = Number.isInteger(options.margin) && options.margin >= 0 ? options.margin : 4;
  const fg = options.fg || '#0F172A';
  const bg = options.bg || '#FFFFFF';
  const total = qr.size + margin * 2;
  const sizeAttr = options.sizePx
    ? ` width="${options.sizePx}" height="${options.sizePx}"`
    : '';
  const titleMarkup = options.title
    ? `<title>${escapeXml(options.title)}</title>`
    : '';

  // Run-length horizontal merge for compact, ultra-crisp SVG paths
  const parts = [];
  for (let r = 0; r < qr.size; r++) {
    const row = qr.modules[r];
    let c = 0;
    while (c < qr.size) {
      if (!row[c]) {
        c++;
        continue;
      }
      let run = 1;
      while (c + run < qr.size && row[c + run]) run++;
      parts.push(`M${c + margin},${r + margin}h${run}v1h-${run}z`);
      c += run;
    }
  }

  return (
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${total} ${total}"${sizeAttr}` +
    ` role="img" shape-rendering="crispEdges" aria-label="QR Code">${titleMarkup}` +
    `<rect width="${total}" height="${total}" fill="${escapeXml(bg)}"/>` +
    `<path d="${parts.join('')}" fill="${escapeXml(fg)}"/></svg>`
  );
}

function escapeXml(str) {
  return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}
