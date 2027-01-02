// i18n regression tests (node --test) — headless: no DOM, no network.
// Run: npm test (logic.test.js + i18n.test.js)

import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

import { DICT, langList, getLang, setLang, t, applyStatic, subscribe } from '../src/i18n.js';

/** Restore the process language after each test that changes it. */
function withLang(fn) {
  const original = getLang();
  try {
    return fn();
  } finally {
    setLang(original);
  }
}

test('DICT.vi and DICT.en have exactly the same key set', () => {
  const vi = Object.keys(DICT.vi).sort();
  const en = Object.keys(DICT.en).sort();
  assert.deepEqual(vi, en);
  assert.ok(vi.length > 150, `expected a complete dictionary, got ${vi.length} keys`);
  for (const key of vi) {
    assert.equal(typeof DICT.vi[key], 'string', `vi.${key}`);
    assert.equal(typeof DICT.en[key], 'string', `en.${key}`);
    assert.ok(DICT.vi[key].trim(), `empty vi value for ${key}`);
    assert.ok(DICT.en[key].trim(), `empty en value for ${key}`);
  }
});

test('interpolation substitutes every {var} and survives missing vars', () => {
  withLang(() => {
    setLang('en');
    assert.equal(t('reports.samples', { count: 7 }), '7 samples');
    assert.equal(t('incidents.showingLast', { count: 5, total: 20 }), 'showing last 5 of 20 events');
    assert.equal(t('funnel.chip.ackRate', { value: '80%' }), 'ack rate 80%');
    assert.equal(t('operator.bridge', { bridge: 'http://localhost:9445' }), 'bridge: http://localhost:9445');
    // a token without a supplied value stays verbatim (visible, not silently dropped)
    assert.equal(t('reports.samples', {}), '{count} samples');
    setLang('vi');
    assert.equal(t('reports.samples', { count: 7 }), '7 mẫu');
    assert.equal(t('funnel.chip.ackRate', { value: '80%' }), 'tỷ lệ ACK 80%');
  });
});

test('missing keys fall back to English, then to the key itself', () => {
  withLang(() => {
    setLang('vi');
    assert.equal(t('__not_a_real_key__'), '__not_a_real_key__');
    // structurally guarantee fallback behaviour with a temporary en-only key
    DICT.en.__fallback_probe__ = 'EN FALLBACK';
    try {
      assert.equal(t('__fallback_probe__'), 'EN FALLBACK');
    } finally {
      delete DICT.en.__fallback_probe__;
    }
  });
});

test('getLang/setLang work headlessly, default to vi and persist the choice', () => {
  withLang(() => {
    assert.deepEqual(langList, ['vi', 'en']);
    assert.ok(langList.includes(getLang()));
    assert.equal(setLang('en'), 'en');
    assert.equal(getLang(), 'en');
    assert.equal(t('metrics.title'), 'Metrics');
    assert.equal(setLang('vi'), 'vi');
    assert.equal(getLang(), 'vi');
    assert.equal(t('metrics.title'), 'Chỉ số');
    // unknown input normalises to the documented default instead of throwing
    assert.equal(setLang('fr'), 'vi');
    assert.equal(getLang(), 'vi');
    // headless DOM helpers are inert but callable
    assert.equal(applyStatic(null), 0);
    assert.equal(applyStatic(), 0);
  });
});

test('subscribe notifies on language change and can be detached', () => {
  withLang(() => {
    const seen = [];
    const off = subscribe((lang) => seen.push(lang));
    setLang('en');
    setLang('vi');
    off();
    setLang('en');
    assert.deepEqual(seen, ['en', 'vi']);
    assert.equal(getLang(), 'en');
  });
});

test('every data-i18n key in index.html exists in the dictionary', () => {
  const here = new URL('.', import.meta.url);
  const html = readFileSync(fileURLToPath(new URL('../index.html', here)), 'utf8');
  const attrs = [...html.matchAll(/data-i18n(?:-(?:html|title|placeholder|aria-label))?="([^"]+)"/g)].map((m) => m[1]);
  assert.ok(attrs.length >= 100, `expected annotated static UI, got ${attrs.length} attributes`);
  const known = new Set([...Object.keys(DICT.vi), ...Object.keys(DICT.en)]);
  const unknown = [...new Set(attrs.filter((key) => !known.has(key)))];
  assert.deepEqual(unknown, []);
});

test('every literal t(...) key referenced in src/**/*.js exists in DICT.vi and DICT.en', () => {
  const srcRoot = fileURLToPath(new URL('../src', import.meta.url));
  const files = [];
  const walk = (dir) => {
    for (const ent of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, ent.name);
      if (ent.isDirectory()) walk(full);
      else if (ent.isFile() && ent.name.endsWith('.js')) files.push(full);
    }
  };
  walk(srcRoot);
  const missing = [];
  for (const file of files) {
    const src = readFileSync(file, 'utf8');
    for (const m of src.matchAll(/\bt\(\s*'([a-zA-Z0-9._-]+)'/g)) {
      const key = m[1];
      if (!Object.hasOwn(DICT.vi, key) || !Object.hasOwn(DICT.en, key)) {
        missing.push(`${file}: ${key}`);
      }
    }
  }
  assert.deepEqual(missing, []);
});

test('DICT.en contains zero Vietnamese diacritics and panels.js has no hardcoded Vietnamese strings', () => {
  const viDiacritic = /[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]/i;
  const leakedEn = Object.entries(DICT.en)
    .filter(([, val]) => viDiacritic.test(val))
    .map(([k, val]) => `${k}: ${val}`);
  assert.deepEqual(leakedEn, []);

  const panelsSrc = readFileSync(fileURLToPath(new URL('../src/panels.js', import.meta.url)), 'utf8');
  const leakedPanels = panelsSrc
    .split('\n')
    .map((line, i) => [i + 1, line.trim()])
    .filter(([, line]) => line && !line.startsWith('//') && !line.startsWith('*') && viDiacritic.test(line))
    .map(([ln, line]) => `panels.js:${ln}: ${line}`);
  assert.deepEqual(leakedPanels, []);
});

test('Tier-2 dynamic i18n keys (Eco GPU, Operator session, Health pills, Audit verify) have full VI/EN parity and matching placeholders', () => {
  const requiredKeys = [
    'view.ecoGpu',
    'hud.ecoGpuTitleOn',
    'hud.ecoGpuTitleOff',
    'operator.login',
    'operator.logout',
    'operator.sessionSignedOut',
    'operator.sessionActive',
    'operator.logLoginOk',
    'operator.logLogoutOk',
    'operator.reauthRequired',
    'operator.missingCreds',
    'health.ha.STANDALONE',
    'health.ha.PRIMARY',
    'health.ha.STANDBY',
    'health.ha.PROMOTED',
    'health.haShort.STANDALONE',
    'health.haShort.PRIMARY',
    'health.haShort.STANDBY',
    'health.haShort.PROMOTED',
    'health.db.SQLITE',
    'health.db.POSTGRESQL',
    'health.dbShort.SQLITE',
    'health.dbShort.POSTGRESQL',
    'health.wsTlsOn',
    'health.wsTlsOff',
    'health.wsTlsShortOn',
    'health.wsTlsShortOff',
    'health.mtlsOn',
    'health.mtlsOff',
    'health.mtlsShortOn',
    'health.mtlsShortOff',
    'health.auditHead',
    'admin.audit.verify',
    'admin.audit.verifyIntact',
    'admin.audit.verifyIntactLegacy',
    'admin.audit.verifyTampered',
  ];
  const placeholders = (str) => [...str.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();
  for (const key of requiredKeys) {
    assert.ok(Object.hasOwn(DICT.vi, key), `missing DICT.vi.${key}`);
    assert.ok(Object.hasOwn(DICT.en, key), `missing DICT.en.${key}`);
    assert.deepEqual(placeholders(DICT.vi[key]), placeholders(DICT.en[key]), `placeholder mismatch for ${key}`);
  }
});

test('Polish VI/EN i18n parity: zero literal "giao hàng" regressions and localized Chaos/Admin labels', () => {
  const i18nSrc = readFileSync(fileURLToPath(new URL('../src/i18n.js', import.meta.url)), 'utf8');
  assert.equal(
    /giao hàng/i.test(i18nSrc),
    false,
    'src/i18n.js must not contain literal "giao hàng" translations',
  );
  for (const [k, val] of Object.entries(DICT.vi)) {
    assert.equal(/giao hàng/i.test(val), false, `DICT.vi.${k} contains literal "giao hàng": ${val}`);
  }

  // Chaos ACTIVE / IDLE must be localized in VI (not untranslated English)
  assert.notEqual(DICT.vi['common.active'], 'ACTIVE', 'DICT.vi["common.active"] must be localized');
  assert.notEqual(DICT.vi['common.idle'], 'IDLE', 'DICT.vi["common.idle"] must be localized');
  assert.equal(DICT.en['common.active'], 'ACTIVE');
  assert.equal(DICT.en['common.idle'], 'IDLE');

  // All new Polish keys must exist in both VI and EN with matching placeholders
  const polishKeys = [
    'admin.logout',
    'admin.signedOut',
    'admin.devices.searchPlaceholder',
    'admin.devices.searchAria',
    'admin.devices.floorAria',
    'admin.devices.allFloors',
    'admin.devices.summary',
    'admin.devices.summaryTruncated',
    'chaos.status.sent',
    'chaos.status.acknowledged',
    'chaos.result.okMock',
  ];
  const placeholders = (str) => [...str.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();
  for (const key of polishKeys) {
    assert.ok(Object.hasOwn(DICT.vi, key), `missing DICT.vi.${key}`);
    assert.ok(Object.hasOwn(DICT.en, key), `missing DICT.en.${key}`);
    assert.deepEqual(placeholders(DICT.vi[key]), placeholders(DICT.en[key]), `placeholder mismatch for ${key}`);
  }
});

test('Phase 3 VI/EN parity: Post-Incident Report & Sensor SOS keys match placeholders with zero diacritics in EN', () => {
  const viDiacritic = /[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]/i;
  const phase3Keys = [
    'sos.badge.sensorFire',
    'sos.badge.sensorGas',
    'operator.reportHtml',
    'operator.reportHtmlTitle',
    'operator.reportCsv',
    'operator.reportCsvTitle',
    'operator.reportNoAlert',
    'operator.reportAuthRequired',
    'operator.reportGenerating',
    'operator.reportHtmlReady',
    'operator.reportHtmlPopupFallback',
    'operator.reportCsvReady',
    'operator.reportNotFound',
    'operator.reportFailed',
  ];
  const placeholders = (str) => [...str.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();
  for (const key of phase3Keys) {
    assert.ok(Object.hasOwn(DICT.vi, key), `missing DICT.vi.${key}`);
    assert.ok(Object.hasOwn(DICT.en, key), `missing DICT.en.${key}`);
    assert.deepEqual(placeholders(DICT.vi[key]), placeholders(DICT.en[key]), `placeholder mismatch for ${key}`);
    assert.equal(viDiacritic.test(DICT.en[key]), false, `DICT.en.${key} leaked Vietnamese diacritics: ${DICT.en[key]}`);
  }
  assert.equal(DICT.vi['sos.badge.sensorFire'], '🔥 Cảm biến lửa KY-026');
  assert.equal(DICT.en['sos.badge.sensorFire'], '🔥 Flame Sensor KY-026');
  assert.equal(DICT.vi['sos.badge.sensorGas'], '💨 Cảm biến khí/khói MQ-2');
  assert.equal(DICT.en['sos.badge.sensorGas'], '💨 Gas/Smoke Sensor MQ-2');
});

test('Web Client QR, Light/Dark theme, and Admin Lifecycle VI/EN parity with matching placeholders', () => {
  const viDiacritic = /[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]/i;
  const requiredKeys = [
    'theme.toLight',
    'theme.toDark',
    'theme.toggleAria',
    'webclient.btn',
    'webclient.btnTitle',
    'webclient.modalTitle',
    'webclient.modalDesc',
    'webclient.urlLabel',
    'webclient.openTab',
    'webclient.copyLink',
    'webclient.copied',
    'webclient.scanHint',
    'disclosure.operatorTech',
    'disclosure.sensorPolicy',
    'disclosure.bridgeLog',
    'disclosure.adminTech',
    'admin.user.createBtn',
    'admin.user.createTitle',
    'admin.user.username',
    'admin.user.role',
    'admin.user.passwordOpt',
    'admin.user.passwordPlaceholder',
    'admin.user.autoGrant',
    'admin.user.grantFloor',
    'admin.user.createSubmit',
    'admin.user.roleBtn',
    'admin.user.roleTitle',
    'admin.user.roleSubmit',
    'admin.user.resetBtn',
    'admin.user.resetTitle',
    'admin.user.resetSubmit',
    'admin.user.createdOk',
    'admin.user.roleUpdatedOk',
    'admin.user.passwordResetOk',
    'admin.grant.openBtn',
    'admin.devices.openEnrollBtn',
    'admin.devices.secretOpt',
    'admin.devices.secretPlaceholder',
    'admin.devices.rotateBtn',
    'admin.devices.rotateTitle',
    'admin.devices.rotateSubmit',
    'admin.devices.enrolledOk',
    'admin.devices.rotatedOk',
    'admin.secret.modalTitleUser',
    'admin.secret.modalTitleDevice',
    'admin.secret.warningOnce',
    'admin.secret.copySecret',
    'admin.secret.magicLinkLabel',
    'admin.secret.openNewTab',
    'admin.secret.customNotice',
    'admin.validation.username',
    'admin.validation.role',
    'admin.validation.passwordLen',
    'admin.validation.floorRequired',
    'admin.validation.deviceCode',
    'admin.validation.secretLen',
    'common.cancel',
    'common.close',
  ];
  const placeholders = (str) => [...str.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();
  for (const key of requiredKeys) {
    assert.ok(Object.hasOwn(DICT.vi, key), `missing DICT.vi.${key}`);
    assert.ok(Object.hasOwn(DICT.en, key), `missing DICT.en.${key}`);
    assert.deepEqual(placeholders(DICT.vi[key]), placeholders(DICT.en[key]), `placeholder mismatch for ${key}`);
    assert.equal(viDiacritic.test(DICT.en[key]), false, `DICT.en.${key} leaked Vietnamese diacritics: ${DICT.en[key]}`);
  }
});

test('Phase 2 VI/EN parity: DB Reset & Board Hardware Self-Test modal keys match placeholders with zero diacritics in EN', () => {
  const viDiacritic = /[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]/i;
  const phase2Keys = [
    'admin.dbReset.openBtn',
    'admin.dbReset.title',
    'admin.dbReset.warning',
    'admin.dbReset.modeFactory',
    'admin.dbReset.modeFactoryDesc',
    'admin.dbReset.modeHistory',
    'admin.dbReset.modeHistoryDesc',
    'admin.dbReset.confirmLabel',
    'admin.dbReset.confirmPlaceholder',
    'admin.dbReset.submit',
    'admin.dbReset.success',
    'admin.dbReset.errMode',
    'admin.dbReset.errConfirm',
    'admin.hwtest.rowBtn',
    'admin.hwtest.offlineTitle',
    'admin.hwtest.title',
    'admin.hwtest.desc',
    'admin.hwtest.runAll',
    'admin.hwtest.running',
    'admin.hwtest.idleHint',
    'admin.hwtest.badge.pass',
    'admin.hwtest.badge.fail',
    'admin.hwtest.badge.offline',
    'admin.hwtest.badge.timeout',
    'admin.hwtest.comp.LED_RED',
    'admin.hwtest.comp.LED_YELLOW',
    'admin.hwtest.comp.LED_GREEN',
    'admin.hwtest.comp.LED_ALL',
    'admin.hwtest.comp.RGB',
    'admin.hwtest.comp.BUZZER',
    'admin.hwtest.comp.TFT',
    'admin.hwtest.comp.TOUCH',
    'admin.hwtest.comp.BUTTONS',
    'admin.hwtest.comp.SENSORS',
    'admin.hwtest.comp.FLASH',
    'admin.hwtest.comp.EXIT',
    'admin.hwtest.errComponent',
    'admin.hwtest.telemetryTitle',
    'admin.hwtest.checklistTitle',
  ];
  const placeholders = (str) => [...str.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();
  for (const key of phase2Keys) {
    assert.ok(Object.hasOwn(DICT.vi, key), `missing DICT.vi.${key}`);
    assert.ok(Object.hasOwn(DICT.en, key), `missing DICT.en.${key}`);
    assert.deepEqual(placeholders(DICT.vi[key]), placeholders(DICT.en[key]), `placeholder mismatch for ${key}`);
    assert.equal(viDiacritic.test(DICT.en[key]), false, `DICT.en.${key} leaked Vietnamese diacritics: ${DICT.en[key]}`);
  }
});

test('Audit Filter & Off-LAN Notification VI/EN parity with matching placeholders and zero diacritics in EN', () => {
  const viDiacritic = /[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]/i;
  const requiredKeys = [
    'admin.audit.searchPlaceholder',
    'admin.audit.searchAria',
    'admin.audit.preset.all',
    'admin.audit.preset.today',
    'admin.audit.preset.this_week',
    'admin.audit.preset.this_month',
    'admin.audit.preset.last_7d',
    'admin.audit.preset.last_30d',
    'admin.audit.preset.custom',
    'admin.audit.fromDate',
    'admin.audit.toDate',
    'admin.audit.incidentType',
    'admin.audit.incident.ALL',
    'admin.audit.incident.FIRE',
    'admin.audit.incident.GAS_LEAK',
    'admin.audit.incident.EVAC_SOS',
    'admin.audit.incident.SECURITY',
    'admin.audit.incident.INFRASTRUCTURE',
    'admin.audit.incident.ALL_CLEAR',
    'admin.audit.incident.OFFSITE',
    'admin.audit.incident.ADMIN_SECURITY',
    'admin.audit.severity',
    'admin.audit.sev.ALL',
    'admin.audit.sev.CRITICAL',
    'admin.audit.sev.EMERGENCY',
    'admin.audit.sev.WARNING',
    'admin.audit.sev.INFO',
    'admin.audit.floor',
    'admin.audit.excludeDuplicates',
    'admin.audit.reset',
    'admin.audit.exportCsv',
    'admin.audit.exportCsvReady',
    'admin.audit.countOfTotal',
    'admin.audit.col.severity',
    'admin.audit.col.incidentType',
    'admin.audit.col.detail',
    'admin.offsite.title',
    'admin.offsite.note',
    'admin.offsite.statusOn',
    'admin.offsite.statusOff',
    'admin.offsite.enableMaster',
    'admin.offsite.minPriority',
    'admin.offsite.wanUrl',
    'admin.offsite.includeSos',
    'admin.offsite.includeFacility',
    'admin.offsite.includeCancel',
    'admin.offsite.allowDrill',
    'admin.offsite.ch.relay',
    'admin.offsite.ch.telegram',
    'admin.offsite.ch.smtp',
    'admin.offsite.ch.webhook',
    'admin.offsite.relay.audience',
    'admin.offsite.relay.audienceAll',
    'admin.offsite.relay.audienceAdminOp',
    'admin.offsite.relay.keyConfigured',
    'admin.offsite.relay.keyNotConfigured',
    'admin.offsite.secretSet',
    'admin.offsite.secretUnset',
    'admin.offsite.clearSecret',
    'admin.offsite.save',
    'admin.offsite.rotateKey',
    'admin.offsite.testBtn',
    'admin.offsite.savedOk',
    'admin.offsite.rotatedOk',
    'admin.offsite.testOverall',
    'admin.offsite.recentTitle',
    'admin.offsite.recentEmpty',
  ];
  const placeholders = (str) => [...str.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();
  for (const key of requiredKeys) {
    assert.ok(Object.hasOwn(DICT.vi, key), `missing DICT.vi.${key}`);
    assert.ok(Object.hasOwn(DICT.en, key), `missing DICT.en.${key}`);
    assert.deepEqual(placeholders(DICT.vi[key]), placeholders(DICT.en[key]), `placeholder mismatch for ${key}`);
    assert.equal(viDiacritic.test(DICT.en[key]), false, `DICT.en.${key} leaked Vietnamese diacritics: ${DICT.en[key]}`);
  }
});
