// ---------------------------------------------------------------------------
// Aegis EBS — Pure ES module ISO/IEC 18004 QR Code generator (Byte mode).
// Zero external dependencies / zero CDN. Supports Versions 1–10 (EC Level M
// default, automatic L fallback for long Magic Links up to 271 UTF-8 bytes)
// with Reed-Solomon ECC, BCH(15,5) format info, Golay BCH(18,6) version info,
// and full 8-mask penalty evaluation.
// ---------------------------------------------------------------------------

// GF(256) with primitive polynomial x^8 + x^4 + x^3 + x^2 + 1 (0x11D).
const GF_EXP = new Uint8Array(512);
const GF_LOG = new Uint8Array(256);
{
  let x = 1;
  for (let i = 0; i < 255; i += 1) {
    GF_EXP[i] = x;
    GF_LOG[x] = i;
    x <<= 1;
    if (x & 0x100) x ^= 0x11d;
  }
  for (let i = 255; i < 512; i += 1) GF_EXP[i] = GF_EXP[i - 255];
}

function gfMul(a, b) {
  return (a === 0 || b === 0) ? 0 : GF_EXP[GF_LOG[a] + GF_LOG[b]];
}

const RS_POLY_CACHE = new Map();
function rsGeneratorPoly(degree) {
  const cached = RS_POLY_CACHE.get(degree);
  if (cached) return cached;
  let poly = [1];
  for (let i = 0; i < degree; i += 1) {
    const next = new Array(poly.length + 1).fill(0);
    const factor = GF_EXP[i];
    for (let j = 0; j < poly.length; j += 1) {
      next[j] ^= poly[j];
      next[j + 1] ^= gfMul(poly[j], factor);
    }
    poly = next;
  }
  RS_POLY_CACHE.set(degree, poly);
  return poly;
}

function rsRemainder(data, ecLen) {
  const gen = rsGeneratorPoly(ecLen);
  const rem = new Uint8Array(ecLen);
  for (let i = 0; i < data.length; i += 1) {
    const factor = data[i] ^ rem[0];
    for (let j = 0; j < ecLen - 1; j += 1) {
      rem[j] = rem[j + 1] ^ gfMul(gen[j + 1], factor);
    }
    rem[ecLen - 1] = gfMul(gen[ecLen], factor);
  }
  return rem;
}

// ISO/IEC 18004 Annex E Table E.1 alignment pattern coordinates (versions 1..10).
const ALIGNMENT_POS = [
  null,
  [],
  [6, 18],
  [6, 22],
  [6, 26],
  [6, 30],
  [6, 34],
  [6, 22, 38],
  [6, 24, 42],
  [6, 26, 46],
  [6, 28, 50],
];

// ISO/IEC 18004 Table 9: [ecPerBlock, g1Blocks, g1DataCW, g2Blocks, g2DataCW].
const EC_TABLE = {
  M: [
    null,
    [10, 1, 16, 0, 0],
    [16, 1, 28, 0, 0],
    [26, 1, 44, 0, 0],
    [18, 2, 32, 0, 0],
    [24, 2, 43, 0, 0],
    [16, 4, 27, 0, 0],
    [18, 4, 31, 0, 0],
    [22, 2, 38, 2, 39],
    [22, 3, 36, 2, 37],
    [26, 4, 43, 1, 44],
  ],
  L: [
    null,
    [7, 1, 19, 0, 0],
    [10, 1, 34, 0, 0],
    [15, 1, 55, 0, 0],
    [20, 1, 80, 0, 0],
    [26, 1, 108, 0, 0],
    [18, 2, 68, 0, 0],
    [20, 2, 78, 0, 0],
    [24, 2, 97, 0, 0],
    [30, 2, 116, 0, 0],
    [18, 2, 68, 2, 69],
  ],
};

// Format info 2-bit EC indicators (ISO/IEC 18004 Table 12).
const EC_FORMAT_BITS = { L: 0b01, M: 0b00 };

function byteCapacity(version, ecLevel) {
  const [, g1B, g1D, g2B, g2D] = EC_TABLE[ecLevel][version];
  const totalDataCW = g1B * g1D + g2B * g2D;
  const headerBits = 4 + (version <= 9 ? 8 : 16);
  return Math.floor((totalDataCW * 8 - headerBits) / 8);
}

function selectVersion(byteLen, preferredEc = 'M') {
  const ecOrder = preferredEc === 'L' ? ['L'] : ['M', 'L'];
  for (const ecLevel of ecOrder) {
    for (let v = 1; v <= 10; v += 1) {
      if (byteLen <= byteCapacity(v, ecLevel)) return { version: v, ecLevel };
    }
  }
  throw new RangeError(`QR payload too long (${byteLen} bytes; max 271 bytes)`);
}

function encodeDataCodewords(bytes, version, ecLevel) {
  const [, g1B, g1D, g2B, g2D] = EC_TABLE[ecLevel][version];
  const totalDataCW = g1B * g1D + g2B * g2D;
  const totalDataBits = totalDataCW * 8;
  const bits = [];

  const pushBits = (val, count) => {
    for (let i = count - 1; i >= 0; i -= 1) bits.push((val >>> i) & 1);
  };

  // Mode indicator 0100 (Byte mode) + char count indicator (8 or 16 bits).
  pushBits(0b0100, 4);
  pushBits(bytes.length, version <= 9 ? 8 : 16);
  for (let i = 0; i < bytes.length; i += 1) pushBits(bytes[i], 8);

  // Terminator (up to 4 zero bits) + zero-pad to byte boundary.
  const term = Math.min(4, totalDataBits - bits.length);
  for (let i = 0; i < term; i += 1) bits.push(0);
  while (bits.length % 8 !== 0) bits.push(0);

  const cw = new Uint8Array(totalDataCW);
  const byteCount = bits.length / 8;
  for (let i = 0; i < byteCount; i += 1) {
    let b = 0;
    for (let j = 0; j < 8; j += 1) b = (b << 1) | bits[i * 8 + j];
    cw[i] = b;
  }
  // Alternate pad codewords 0xEC, 0x11.
  for (let i = byteCount; i < totalDataCW; i += 1) {
    cw[i] = ((i - byteCount) & 1) === 0 ? 0xec : 0x11;
  }
  return cw;
}

function buildFinalCodewords(dataCW, version, ecLevel) {
  const [ecPerBlock, g1B, g1D, g2B, g2D] = EC_TABLE[ecLevel][version];
  const dataBlocks = [];
  const ecBlocks = [];
  let offset = 0;
  for (let i = 0; i < g1B; i += 1) {
    const blk = dataCW.subarray(offset, offset + g1D);
    offset += g1D;
    dataBlocks.push(blk);
    ecBlocks.push(rsRemainder(blk, ecPerBlock));
  }
  for (let i = 0; i < g2B; i += 1) {
    const blk = dataCW.subarray(offset, offset + g2D);
    offset += g2D;
    dataBlocks.push(blk);
    ecBlocks.push(rsRemainder(blk, ecPerBlock));
  }

  const maxDataLen = Math.max(g1D, g2D);
  const out = [];
  for (let i = 0; i < maxDataLen; i += 1) {
    for (let b = 0; b < dataBlocks.length; b += 1) {
      if (i < dataBlocks[b].length) out.push(dataBlocks[b][i]);
    }
  }
  for (let i = 0; i < ecPerBlock; i += 1) {
    for (let b = 0; b < ecBlocks.length; b += 1) {
      out.push(ecBlocks[b][i]);
    }
  }
  return Uint8Array.from(out);
}

function formatBitsFor(ecLevel, mask) {
  const data = (EC_FORMAT_BITS[ecLevel] << 3) | (mask & 0x7);
  let rem = data << 10;
  for (let i = 4; i >= 0; i -= 1) {
    if (rem & (1 << (i + 10))) rem ^= (0x537 << i);
  }
  return ((data << 10) | rem) ^ 0x5412;
}

function versionBitsFor(version) {
  let rem = version << 12;
  for (let i = 5; i >= 0; i -= 1) {
    if (rem & (1 << (i + 12))) rem ^= (0x1f25 << i);
  }
  return (version << 12) | rem;
}

function drawFormatBits(modules, size, ecLevel, mask) {
  const bits = formatBitsFor(ecLevel, mask);
  const bit = (pos) => (bits >>> pos) & 1;

  // Top-left copy (MSB bit 14 -> LSB bit 0).
  const tlCoords = [
    [8, 0], [8, 1], [8, 2], [8, 3], [8, 4], [8, 5], [8, 7], [8, 8],
    [7, 8], [5, 8], [4, 8], [3, 8], [2, 8], [1, 8], [0, 8],
  ];
  for (let k = 0; k < 15; k += 1) {
    const [r, c] = tlCoords[k];
    modules[r][c] = bit(14 - k);
  }

  // Split copy: bottom-left (bits 14..8) + top-right (bits 7..0).
  for (let k = 0; k < 7; k += 1) {
    modules[size - 1 - k][8] = bit(14 - k);
  }
  for (let k = 0; k < 8; k += 1) {
    modules[8][size - 8 + k] = bit(7 - k);
  }
}

function maskPredicate(mask, r, c) {
  switch (mask) {
    case 0: return ((r + c) & 1) === 0;
    case 1: return (r & 1) === 0;
    case 2: return (c % 3) === 0;
    case 3: return ((r + c) % 3) === 0;
    case 4: return (((r >> 1) + Math.floor(c / 3)) & 1) === 0;
    case 5: return (((r * c) & 1) + ((r * c) % 3)) === 0;
    case 6: return ((((r * c) & 1) + ((r * c) % 3)) & 1) === 0;
    case 7: return ((((r + c) & 1) + ((r * c) % 3)) & 1) === 0;
    default: return false;
  }
}

function penaltyScore(modules, size) {
  let score = 0;

  // N1: adjacent same-colored modules in rows and columns (run >= 5).
  for (let r = 0; r < size; r += 1) {
    let runVal = modules[r][0];
    let runLen = 1;
    for (let c = 1; c < size; c += 1) {
      if (modules[r][c] === runVal) {
        runLen += 1;
      } else {
        if (runLen >= 5) score += 3 + (runLen - 5);
        runVal = modules[r][c];
        runLen = 1;
      }
    }
    if (runLen >= 5) score += 3 + (runLen - 5);
  }
  for (let c = 0; c < size; c += 1) {
    let runVal = modules[0][c];
    let runLen = 1;
    for (let r = 1; r < size; r += 1) {
      if (modules[r][c] === runVal) {
        runLen += 1;
      } else {
        if (runLen >= 5) score += 3 + (runLen - 5);
        runVal = modules[r][c];
        runLen = 1;
      }
    }
    if (runLen >= 5) score += 3 + (runLen - 5);
  }

  // N2: 2x2 blocks of same color.
  for (let r = 0; r < size - 1; r += 1) {
    for (let c = 0; c < size - 1; c += 1) {
      const v = modules[r][c];
      if (v === modules[r][c + 1] && v === modules[r + 1][c] && v === modules[r + 1][c + 1]) {
        score += 3;
      }
    }
  }

  // N3: 1:1:3:1:1 finder-like patterns preceded or followed by 4 light modules.
  const isPat = (arr) => {
    let count = 0;
    for (let i = 0; i <= arr.length - 11; i += 1) {
      // 10111010000 or 00001011101
      if (
        (arr[i] === 1 && arr[i + 1] === 0 && arr[i + 2] === 1 && arr[i + 3] === 1 && arr[i + 4] === 1 &&
          arr[i + 5] === 0 && arr[i + 6] === 1 && arr[i + 7] === 0 && arr[i + 8] === 0 && arr[i + 9] === 0 && arr[i + 10] === 0) ||
        (arr[i] === 0 && arr[i + 1] === 0 && arr[i + 2] === 0 && arr[i + 3] === 0 && arr[i + 4] === 1 &&
          arr[i + 5] === 0 && arr[i + 6] === 1 && arr[i + 7] === 1 && arr[i + 8] === 1 && arr[i + 9] === 0 && arr[i + 10] === 1)
      ) {
        count += 1;
      }
    }
    return count;
  };
  const colBuf = new Uint8Array(size);
  for (let r = 0; r < size; r += 1) score += isPat(modules[r]) * 40;
  for (let c = 0; c < size; c += 1) {
    for (let r = 0; r < size; r += 1) colBuf[r] = modules[r][c];
    score += isPat(colBuf) * 40;
  }

  // N4: dark module ratio deviation from 50%.
  let dark = 0;
  for (let r = 0; r < size; r += 1) {
    for (let c = 0; c < size; c += 1) dark += modules[r][c];
  }
  const total = size * size;
  const k = Math.floor(Math.abs(dark * 20 - total * 10) / total);
  score += k * 10;
  return score;
}

/**
 * Encode `text` into a QR Code matrix (`modules[row][col]` of 0 | 1).
 * @param {string} text
 * @param {{ ecLevel?: 'M' | 'L' }} [opts]
 * @returns {{ version: number, size: number, ecLevel: string, mask: number, modules: number[][] }}
 */
export function encodeQrMatrix(text, opts = {}) {
  if (typeof text !== 'string' || text.length === 0) {
    throw new TypeError('QR payload must be a non-empty string');
  }
  const bytes = new TextEncoder().encode(text);
  const { version, ecLevel } = selectVersion(bytes.length, opts.ecLevel === 'L' ? 'L' : 'M');
  const size = 17 + 4 * version;

  const base = Array.from({ length: size }, () => new Uint8Array(size));
  const isFunc = Array.from({ length: size }, () => new Uint8Array(size));

  const setFunc = (r, c, val) => {
    if (r >= 0 && r < size && c >= 0 && c < size) {
      base[r][c] = val ? 1 : 0;
      isFunc[r][c] = 1;
    }
  };

  // 1. Finder patterns (7x7) + 1-module white separator.
  const drawFinder = (top, left) => {
    for (let dr = -1; dr <= 7; dr += 1) {
      for (let dc = -1; dc <= 7; dc += 1) {
        const r = top + dr;
        const c = left + dc;
        if (r < 0 || r >= size || c < 0 || c >= size) continue;
        const inBox = dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6;
        const edge = dr === 0 || dr === 6 || dc === 0 || dc === 6;
        const inner = dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4;
        setFunc(r, c, inBox && (edge || inner) ? 1 : 0);
      }
    }
  };
  drawFinder(0, 0);
  drawFinder(0, size - 7);
  drawFinder(size - 7, 0);

  // 2. Timing patterns.
  for (let i = 8; i < size - 8; i += 1) {
    setFunc(6, i, (i & 1) === 0 ? 1 : 0);
    setFunc(i, 6, (i & 1) === 0 ? 1 : 0);
  }

  // 3. Alignment patterns (versions >= 2).
  const centers = ALIGNMENT_POS[version];
  for (const cr of centers) {
    for (const cc of centers) {
      const overlapsFinder = (cr === 6 && cc === 6) ||
        (cr === 6 && cc === size - 7) ||
        (cr === size - 7 && cc === 6);
      if (overlapsFinder) continue;
      for (let dr = -2; dr <= 2; dr += 1) {
        for (let dc = -2; dc <= 2; dc += 1) {
          setFunc(cr + dr, cc + dc, Math.max(Math.abs(dr), Math.abs(dc)) !== 1 ? 1 : 0);
        }
      }
    }
  }

  // 4. Reserve format info + fixed dark module.
  for (let i = 0; i <= 8; i += 1) {
    if (i !== 6) {
      setFunc(8, i, 0);
      setFunc(i, 8, 0);
    }
  }
  for (let i = 0; i < 8; i += 1) {
    setFunc(8, size - 1 - i, 0);
    setFunc(size - 1 - i, 8, 0);
  }
  setFunc(4 * version + 9, 8, 1); // dark module

  // 5. Version info blocks (versions >= 7).
  if (version >= 7) {
    const vBits = versionBitsFor(version);
    for (let i = 0; i < 18; i += 1) {
      const bit = (vBits >>> i) & 1;
      const a = Math.floor(i / 3);
      const b = size - 11 + (i % 3);
      setFunc(a, b, bit);
      setFunc(b, a, bit);
    }
  }

  // 6. Encode data + RS ECC + interleave and place in zig-zag order.
  const dataCW = encodeDataCodewords(bytes, version, ecLevel);
  const codewords = buildFinalCodewords(dataCW, version, ecLevel);
  const totalBits = codewords.length * 8;
  let bitIdx = 0;
  let upward = true;
  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5;
    for (let step = 0; step < size; step += 1) {
      const r = upward ? (size - 1 - step) : step;
      for (let dx = 0; dx < 2; dx += 1) {
        const c = right - dx;
        if (!isFunc[r][c]) {
          const bit = bitIdx < totalBits
            ? ((codewords[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1)
            : 0;
          base[r][c] = bit;
          bitIdx += 1;
        }
      }
    }
    upward = !upward;
  }

  // 7. Evaluate all 8 mask patterns and pick the lowest penalty.
  let bestMask = 0;
  let bestScore = Infinity;
  let bestGrid = null;
  for (let mask = 0; mask < 8; mask += 1) {
    const grid = base.map((row) => Uint8Array.from(row));
    for (let r = 0; r < size; r += 1) {
      for (let c = 0; c < size; c += 1) {
        if (!isFunc[r][c] && maskPredicate(mask, r, c)) {
          grid[r][c] ^= 1;
        }
      }
    }
    drawFormatBits(grid, size, ecLevel, mask);
    const sc = penaltyScore(grid, size);
    if (sc < bestScore) {
      bestScore = sc;
      bestMask = mask;
      bestGrid = grid;
    }
  }

  return {
    version,
    size,
    ecLevel,
    mask: bestMask,
    modules: bestGrid.map((row) => Array.from(row)),
  };
}

function escapeXmlAttr(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

/**
 * Render `text` into a crisp, self-contained offline SVG QR code with a
 * standard 4-module quiet zone and merged horizontal path runs.
 */
export function renderQrSvg(text, opts = {}) {
  const quiet = Number.isInteger(opts.quietZone) && opts.quietZone >= 0 ? opts.quietZone : 4;
  const fg = typeof opts.fg === 'string' && opts.fg ? opts.fg : '#000000';
  const bg = typeof opts.bg === 'string' && opts.bg ? opts.bg : '#FFFFFF';
  const label = typeof opts.label === 'string' && opts.label ? opts.label : 'QR code';

  const qr = encodeQrMatrix(text, opts);
  const dim = qr.size + quiet * 2;
  const segments = [];
  for (let r = 0; r < qr.size; r += 1) {
    const row = qr.modules[r];
    let c = 0;
    while (c < qr.size) {
      if (row[c] === 1) {
        const start = c;
        while (c < qr.size && row[c] === 1) c += 1;
        const len = c - start;
        segments.push(`M${start + quiet},${r + quiet}h${len}v1h-${len}z`);
      } else {
        c += 1;
      }
    }
  }

  return (
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${dim} ${dim}" ` +
    `shape-rendering="crispEdges" role="img" aria-label="${escapeXmlAttr(label)}">` +
    `<rect width="${dim}" height="${dim}" fill="${escapeXmlAttr(bg)}"/>` +
    `<path d="${segments.join('')}" fill="${escapeXmlAttr(fg)}"/>` +
    `</svg>`
  );
}
