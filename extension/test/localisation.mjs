import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { build } from 'esbuild';

const replies = await build({
  stdin: {
    contents: `
      export * from './src/locales';
      export * from './src/language';
      export { DEFAULT_SETTINGS, LANGUAGES, loadSettings } from './src/shared';
      export { fromHello, readPlayer, changePlayer } from './src/player-settings';
      export { PEEKS } from './src/peek-example';
      export { displayMeaning } from './src/content/simple-view';
    `,
    resolveDir: fileURLToPath(new URL('..', import.meta.url)),
  },
  bundle: true,
  write: false,
  format: 'iife',
  globalName: 'mizune',
});
const bundle = replies.outputFiles[0].text;
const codes = 'en es ar de fr hi hu id it ko nl pl pt ru sl sv th tr uk vi zh'.split(' ');

function instance(preferred, uiLanguage, settings = {}, hostPeek = 'ja') {
  const changes = [];
  const requested = [];
  const stored = { ...settings };
  const catalogue = code => ({ Settings: `fixture:${code}`, 'Version {0}': '{0} {0}' });
  const localSet = async patch => {
    const updated = {};
    for (const [key, value] of Object.entries(patch)) {
      updated[key] = { oldValue: stored[key], newValue: value };
      stored[key] = value;
    }
    for (const fn of changes) fn(updated, 'local');
  };
  const runtime = {
    getURL: path => 'chrome-extension://offline/' + path,
    async sendMessage(message) {
      if (message.type === 'localisation') {
        requested.push(message.code);
        return catalogue(message.code);
      }
      if (message.type === 'host') {
        if (message.message.type === 'updateSettings') hostPeek = message.message.settings.peekLanguage;
        return { type: 'hello', keys: {}, peekLanguage: hostPeek };
      }
    },
  };
  const context = {
    chrome: { i18n: { getUILanguage: () => uiLanguage }, runtime, storage: {
      local: { get: async () => ({ ...stored }), set: localSet },
      onChanged: { addListener: fn => changes.push(fn) },
    } },
    navigator: { languages: preferred, language: preferred[0], userAgent: '' },
    matchMedia: () => ({}),
    async fetch(url) {
      const code = new URL(url).pathname.split('/').at(-1).split('.')[0];
      requested.push(code);
      return { ok: true, json: async () => catalogue(code) };
    },
  };
  runInNewContext(bundle, context);
  return { ui: context.mizune, localSet, stored, requested };
}

for (const code of codes) {
  test(`${code}: automatic, explicit, offline injection, app sharing and synchronous demo`, async () => {
    const tag = code === 'zh' ? 'b+zh+Hans+CN' : code === 'pt' ? 'pt-rBR' : `${code}_XX`;
    const { ui, localSet, requested, stored } = instance(['ja-JP', tag, 'en-GB'], 'fr');
    assert.equal(ui.normaliseLanguage(tag), code);
    assert.equal(ui.DEFAULT_SETTINGS.targetLanguage, 'ja');
    assert.equal(ui.DEFAULT_SETTINGS.peekLanguage, code);
    assert.equal(ui.LANGUAGES.length, 22);
    assert.equal(ui.languages.length, 22);
    assert(ui.LANGUAGES.some(([id]) => id === code));
    assert(ui.PEEKS[code]);
    await ui.loadLanguage(true);
    assert.deepEqual(requested, code === 'en' ? [] : [code]);
    assert.equal(ui.language(), code);
    assert.equal(ui.website(), code === 'en' ? 'https://mizune.app/?lang=en' : 'https://mizune.app/' + code + '/');
    assert.equal(ui.tr('Settings'), code === 'en' ? 'Settings' : `fixture:${code}`);
    const el = {};
    ui.localise(el);
    assert.equal(el.dir, code === 'ar' ? 'rtl' : 'ltr');
    const keys = ui.stepKeys(el.dir);
    assert.equal(keys.next, code === 'ar' ? 'ArrowLeft' : 'ArrowRight');
    assert.equal(keys.back, code === 'ar' ? 'ArrowRight' : 'ArrowLeft');
    assert.equal(el.lang, ({ zh: 'zh-Hans', pt: 'pt-BR' })[code] ?? code);
    await localSet({ interfaceLanguage: 'es-MX' });
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(ui.tr('Settings'), 'fixture:es');
    assert.equal((await ui.loadSettings()).peekLanguage, 'es');
    await ui.saveLanguage(code, 'sv');
    assert.equal(stored.settings.peekLanguage, 'sv');
    const local = await ui.loadSettings();
    assert.equal(local.peekLanguage, 'sv');
    const connected = await ui.readPlayer(local, 'test');
    assert.equal(connected.player.peekLanguage, 'ja');
    const changed = await ui.changePlayer(local, 'test', connected, { peekLanguage: code });
    assert.equal(changed.read.player.peekLanguage, code);
    assert.equal(changed.settings.peekLanguage, 'sv');
    ui.useLanguage(code, { 'Version {0}': 'Version {0} ({0})' });
    assert.equal(ui.tr('Version {0}', '{1}'), 'Version {1} ({1})');
    assert.equal(ui.tr('toString'), 'toString');
  });
}

test('an interface change preserves settings saved while the catalogue loads', async () => {
  const { ui, localSet, stored } = instance(['en'], 'en');
  const saving = ui.saveLanguage('pt', 'en');
  await localSet({ settings: { peekLanguage: 'de', engine: 'browser' } });
  await saving;
  assert.equal(stored.interfaceLanguage, 'pt');
  assert.deepEqual(stored.settings, { peekLanguage: 'de', engine: 'browser' });
});

test('unsupported tags fall through to browser UI, then English', async () => {
  assert.equal(instance(['ja', 'fa-IR'], 'id-ID').ui.language(), 'id');
  assert.equal(instance(['ja', 'fa-IR'], 'ja').ui.language(), 'en');
  const { ui } = instance([], 'en', { settings: { peekLanguage: '' } });
  await ui.saveLanguage('de', 'en');
  assert.equal((await ui.loadSettings()).peekLanguage, '');
  assert.equal(ui.normaliseLanguage('../es'), undefined);
  assert.equal(ui.normaliseLanguage('in-ID'), 'id');
});

const source = code => new URL(`../src/${code}.json`, import.meta.url);
const readCatalogue = code => JSON.parse(readFileSync(source(code), 'utf8'));
const reference = readCatalogue('es');
test('name categories use the interface language, glosses stay as written', () => {
  const { ui } = instance(['es'], 'es');
  ui.useLanguage('es', reference);
  const meaning = 'Surname or place name: Example or Example';
  assert.equal(ui.displayMeaning({ meaning }), meaning);
  assert.equal(ui.displayMeaning({ meaning, reading: '' }), 'Apellido o topónimo: Example or Example');
});
const placeholders = text => [...text.matchAll(/\{\d+\}/g)].map(match => match[0]).sort();
for (const code of codes.filter(code => code !== 'en')) {
  test(`${code}: catalogue keys and placeholders`, () => {
    const catalogue = readCatalogue(code);
    assert.deepEqual(Object.keys(catalogue).sort(), Object.keys(reference).sort());
    for (const [key, value] of Object.entries(catalogue)) {
      assert.equal(typeof value, 'string', key);
      assert(value.trim(), key);
      assert.deepEqual(placeholders(value), placeholders(key), key);
    }
  });
}

for (const code of codes) {
  test(`${code}: browser messages and packaged locale`, () => {
    const locale = ({ zh: 'zh_CN', pt: 'pt_BR' })[code] ?? code;
    for (const browser of ['chrome', 'firefox']) {
      const folder = new URL(`../dist/${browser}/`, import.meta.url);
      const messages = JSON.parse(readFileSync(new URL(`_locales/${locale}/messages.json`, folder)));
      assert.deepEqual(Object.keys(messages).sort(), ['description', 'title', 'toggle']);
      assert(messages.description.message.length <= 132);
      for (const { message } of Object.values(messages)) assert(message.trim());
      if (code !== 'en') {
        const bundled = JSON.parse(readFileSync(new URL(`localisation/${code}.json`, folder)));
        assert.deepEqual(bundled, readCatalogue(code));
      }
    }
  });
}
