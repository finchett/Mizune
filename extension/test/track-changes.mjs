// Exercise the session's real track loader without opening a player or streaming a video.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { runInNewContext } from 'node:vm';
import { build } from 'esbuild';

const entry = new URL('../src/content/main.ts', import.meta.url);
const { outputFiles } = await build({
  stdin: {
    contents: readFileSync(entry, 'utf8') + `
      export { Session, Episodes };
      export { Transcript } from './transcript';
      export { useLanguage } from '../language';
    `,
    loader: 'ts',
    resolveDir: fileURLToPath(new URL('.', entry)),
  },
  bundle: true,
  write: false,
  format: 'iife',
  globalName: 'player',
  define: { DEV_BUILD: "''" },
});

function player(parseFile = name => ({ type: 'subtitles', cues: [name] })) {
  const tracks = ['demo', 'next'].flatMap(videoId =>
    ['ja', 'es', 'pt', 'fr'].map(language => ({ language, name: language, videoId, captions: false })));
  const sendMessage = async request => {
    if (request.type === 'tracks') return tracks;
    assert.equal(request.message.type, 'subtitles');
    return parseFile(request.message.name, request.message.data);
  };
  const context = {
    chrome: { runtime: { sendMessage }, i18n: { getUILanguage: () => 'en' } },
    window: { __mizuneContent: true },
    document: { removeEventListener() {}, createElement: () => ({
      children: [], append(...nodes) { this.children.push(...nodes); }, addEventListener() {},
    }) },
    cancelAnimationFrame() {}, removeEventListener() {},
    FileReader: class {
      readAsDataURL(file) {
        this.result = 'data:text/plain;base64,';
        this.onload();
      }
    },
    navigator: { languages: ['en'], userAgent: '' },
    matchMedia: () => ({}),
    setTimeout, TextEncoder, btoa,
  };
  runInNewContext(outputFiles[0].text, context);
  const session = Object.assign(Object.create(context.player.Session.prototype), {
    site: { kind: 'youtube', videoId: () => 'demo', hideOwnSubtitles() {}, fill() {} },
    hello: { peekLanguage: 'es', keys: {} }, choice: {}, foundTracks: [], trackRequest: 0, lookupSerial: 0,
    fetching: new Set(), parsed: new Map(), unfolded: new Set(),
    loadShow() {}, closeLookup() {}, saveView() {}, needsDictionary() {},
    menu: { element: {}, refresh() {}, close() {} },
    overlay: { localise() {}, closeFileQuestion() {}, notice() {}, detach() {} },
    warning: { stop() {} }, tutorial: { localise() {}, close() {} }, systemDark: { removeEventListener() {} },
    maybeShowTutorial() {}, parse: async track => [track.language],
  });
  return { session, tracks, ...context.player };
}

test('a different translation arriving during study-track parsing keeps the new study track', async () => {
  const { session } = player();
  await session.loadTracks();
  assert.equal(session.primary.cues[0], 'ja');
  assert.equal(session.secondary.cues[0], 'es');
  const old = Promise.withResolvers();
  const translation = Promise.withResolvers();
  session.choice = { study: 'fr' };
  session.parse = () => old.promise;
  const first = session.loadTracks();
  await new Promise(resolve => setImmediate(resolve));
  session.hello.peekLanguage = 'pt';
  session.parse = async track => track.language === 'pt' ? translation.promise : [track.language];
  const second = session.loadTracks();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(session.primary.cues[0], 'fr');
  assert.equal(session.secondary, null);
  translation.resolve(['pt']);
  await second;
  old.resolve(['stale']);
  await first;
  assert.equal(session.primary.cues[0], 'fr');
  assert.equal(session.secondary.cues[0], 'pt');
  session.hello.peekLanguage = null;
  await session.loadTracks();
  assert.equal(session.secondary, null);
});

test('a translation and automatic captions have separate choices, cues and cache entries', async () => {
  const parsed = [];
  const { session, tracks } = player((name, data) => {
    const text = atob(data);
    parsed.push(text);
    return { type: 'subtitles', cues: [text] };
  });
  delete session.parse;
  const ja = tracks.find(t => t.language === 'ja');
  Object.assign(ja, { text: 'study', label: 'Japanese' });
  const captions = tracks.find(t => t.language === 'es');
  Object.assign(captions, { name: 'youtube.es.vtt', text: 'captions', label: 'Spanish', captions: true, machine: true });
  const translated = { ...captions, translated: true, text: 'translation' };
  const requested = [];
  session.site.requestSubtitles = codes => requested.push(...codes);
  await session.loadTracks();
  assert.equal(session.secondary.cues[0], 'captions');
  assert(requested.includes('es'));
  // A background restart can leave just the second file in the background's cache.
  tracks.splice(tracks.indexOf(captions), 1, translated);
  await session.loadTracks();
  assert.equal(session.secondary.cues[0], 'translation');
  session.siteTracks = { subtitles: [ja, captions, translated], audio: [] };
  const menu = session.trackItems();
  const options = menu.slice(menu.findIndex(item => item.label === 'Translation')).filter(item => item.kind === 'choice');
  const asr = options.find(item => item.title === 'Spanish');
  const automatic = options.find(item => item.title === 'Spanish (auto-translated)');
  assert.equal(asr.selected, false);
  assert.equal(automatic.selected, true);
  await asr.run();
  assert.equal(session.choice.translation, 'es+cc');
  assert.equal(session.secondary.cues[0], 'captions');
  await automatic.run();
  assert.equal(session.choice.translation, 'es+translated');
  assert.equal(session.secondary.cues[0], 'translation');
  assert.deepEqual(parsed, ['study', 'captions', 'translation']);
  tracks.push({ ...captions, captions: false, machine: false, text: 'plain' });
  session.choice = {};
  await session.loadTracks();
  assert.equal(session.secondary.cues[0], 'plain');
});

for (const [key, hasCaptions, expected] of [
  ['es+cc', false, 'translation'],
  ['es+cc', true, 'captions'],
  ['es+translated', true, 'translation'],
]) {
  test(`a saved ${key} fetches ${expected} when captions are ${hasCaptions ? 'available' : 'absent'}`, async () => {
    const { session, tracks } = player();
    session.hello.peekLanguage = 'fr';
    const base = tracks.splice(tracks.findIndex(t => t.language === 'es'), 1)[0];
    const subtitles = [{ ...base, id: 'translation', translated: true, machine: true, captions: true }];
    if (hasCaptions) subtitles.push({ ...base, id: 'captions', machine: true, captions: true });
    const fetched = [];
    session.site.trackList = async languages => {
      assert(languages.includes('es'));
      return { subtitles };
    };
    session.site.fetchTrack = async id => {
      fetched.push(id);
      tracks.push(subtitles.find(t => t.id === id));
      return true;
    };
    session.parse = async track => [track.id ?? track.language];
    await session.chooseTracks({ translation: key });
    await new Promise(resolve => setImmediate(resolve));
    assert.deepEqual(fetched, [expected]);
    await session.loadTracks();
    assert.equal(session.secondary.cues[0], expected);
    assert.equal(session.choice.translation, key);
    assert.deepEqual(fetched, [expected]);
  });
}

for (const translation of [undefined, 'pt', 'pt+cc']) {
  test(`a preloaded variant is replaced for ${translation ?? 'automatic peeking'} without changing the menu choice`, async () => {
    const { session, tracks } = player();
    const track = tracks.find(t => t.language === 'pt');
    Object.assign(track, { captions: translation === 'pt+cc', name: 'youtube.pt-PT.vtt', fallbackVariant: true });
    session.parse = async track => [track.name];
    session.hello.peekLanguage = 'pt';
    session.choice = { translation };
    const requested = [];
    session.site.requestSubtitles = codes => requested.push(...codes);
    session.fetchChosen = key => requested.push(key);
    await session.loadTracks();
    assert(requested.includes(translation ?? 'pt'));
    assert.equal(session.secondary.cues[0], 'youtube.pt-PT.vtt');
    Object.assign(track, { name: 'youtube.pt-BR.vtt', fallbackVariant: false });
    await session.loadTracks();
    assert.equal(session.secondary.cues[0], 'youtube.pt-BR.vtt');
    assert.equal(session.choice.translation, translation);
  });
}

test('switching and disabling translations preserve the study file, its title and its timing', async () => {
  const { session } = player();
  await session.loadTracks();
  await session.useFile({ name: 'example.ja.srt' });
  const file = session.primary;
  assert.equal(file.cues[0], 'example.ja.srt');
  assert.equal(session.secondary.cues[0], 'es');
  session.offset = 1.5;
  session.hello.peekLanguage = 'pt';
  await session.loadTracks();
  assert.equal(session.secondary.cues[0], 'pt');
  await session.chooseTracks({ translation: 'fr' });
  assert.equal(session.secondary.cues[0], 'fr');
  await session.chooseTracks({ translation: 'none' });
  assert.equal(session.secondary, null);
  assert.equal(session.primary, file);
  assert.equal(session.title, 'example');
  assert.equal(session.offset, 1.5);
  session.site.videoId = () => 'next';
  await session.loadTracks();
  assert.equal(session.primary.cues[0], 'ja');
  assert.equal(session.title, null);
  assert.equal(session.offset, 0);
});

test('a file still being read survives an automatic refresh and a new translation choice', async () => {
  const parsed = Promise.withResolvers();
  const { session } = player(() => parsed.promise);
  const file = session.useFile({ name: 'example.srt' });
  await session.loadTracks();
  await session.chooseTracks({ translation: 'pt' });
  parsed.resolve({ type: 'subtitles', cues: ['file'] });
  await file;
  assert.equal(session.primary.cues[0], 'file');
  assert.equal(session.secondary.cues[0], 'pt');
});

test('an episode change keeps a drop already made for the new video', async () => {
  const parsed = Promise.withResolvers();
  const { session } = player(() => parsed.promise);
  await session.loadTracks();
  session.site.videoId = () => 'next';
  const file = session.useFile({ name: 'next.srt' });
  session.discardOtherFiles('next');
  await session.loadTracks();
  parsed.resolve({ type: 'subtitles', cues: ['new'] });
  await file;
  assert.equal(session.primary.cues[0], 'new');
});

for (const action of ['another file', 'study choice', 'video change', 'leaving and returning', 'stop']) {
  test(`a delayed file cannot replace a newer track after ${action}`, async () => {
    const old = Promise.withResolvers();
    const { session } = player(name => name === 'old.srt' ? old.promise : { type: 'subtitles', cues: ['new'] });
    await session.loadTracks();
    const pending = session.useFile({ name: 'old.srt' });
    await new Promise(resolve => setImmediate(resolve));
    if (action === 'another file') await session.useFile({ name: 'new.srt' });
    if (action === 'study choice') await session.chooseTracks({ study: 'fr' });
    if (action === 'video change') session.site.videoId = () => 'next';
    if (action === 'leaving and returning') {
      session.site.videoId = () => 'next';
      await session.loadTracks();
      session.site.videoId = () => 'demo';
      await session.loadTracks();
    }
    if (action === 'stop') {
      const hello = session.hello;
      session.stop();
      session.hello = hello;
    }
    old.resolve({ type: 'subtitles', cues: ['stale'] });
    await pending;
    const expected = action === 'another file' ? 'new' : action === 'study choice' ? 'fr' : 'ja';
    assert.equal(session.primary.cues[0], expected);
  });
}

test('switching interface language invalidates the held card and refreshes the open episode list', () => {
  const { session, useLanguage, Transcript, Episodes } = player();
  const transcript = Object.assign(Object.create(Transcript.prototype), {
    seen: ['previous'], status: {}, back: { replaceChildren(_, label) { this.label = label; } },
  });
  let pills = 0, lists = 0;
  session.episodes = Object.assign(Object.create(Episodes.prototype), {
    list: { querySelector: () => null }, anchor: {}, pills: [{}],
    drawPill() { pills++; }, drawList() { lists++; },
  });
  session.panel = { transcript };
  session.hello.dictionaries = 0;
  const previous = session.cardLookupFor(0);
  useLanguage('ar', { 'Current line': 'السطر الحالي' });
  session.localise();
  assert.notEqual(session.cardLookupFor(0), previous);
  assert.equal(transcript.seen.length, 0);
  assert.equal(transcript.back.label, 'السطر الحالي');
  assert.equal(transcript.back.dir, 'rtl');
  assert.equal(session.episodes.list.dir, 'rtl');
  assert.equal(pills, 1);
  assert.equal(lists, 1);
});

test('numbered seasons follow the interface language while site titles stay intact', () => {
  const { useLanguage, Episodes } = player();
  let chips;
  const episodes = Object.assign(Object.create(Episodes.prototype), {
    list: { replaceChildren(head) { chips = head.children[0].children; } },
    rows: () => null,
    show: { seasons: [
      { id: 'a', title: '', number: '3', episodes: [] },
      { id: 'b', title: 'Specials', episodes: [] },
    ] },
  });
  episodes.drawList();
  assert.equal(chips[0].textContent, 'Season 3');
  useLanguage('pt', { 'Season {0}': 'Temporada {0}' });
  episodes.drawList();
  assert.equal(chips[0].textContent, 'Temporada 3');
  assert.equal(chips[0].title, 'Temporada 3');
  assert.equal(chips[1].textContent, 'Specials');
});
