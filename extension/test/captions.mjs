// Run the bundled page script in isolation. The fake players deliver each track through the
// site's usual request hook after a short delay, so a second language can arrive mid-request.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { Script } from 'node:vm';

async function check(page, site, steps, expected, { auto = false, noJapanese = false } = {}) {
  const netflix = site === 'netflix';
  const id = '482';
  const location = new URL(netflix ? `https://www.netflix.com/watch/${id}` : `https://www.youtube.com/watch?v=${id}`);
  const languages = ['ja', 'es', 'en'].filter(lang => !(auto && lang === 'es') && !(noJapanese && lang === 'ja'));
  const pending = [];
  let now = 0;
  const defer = (fn, ms = 0) => pending.push({ at: now + ms, fn });
  async function advance(limit = Infinity) {
    for (let i = 0; i < 300; i++) {
      await new Promise(resolve => setImmediate(resolve));
      pending.sort((a, b) => a.at - b.at);
      if (!pending.length || pending[0].at > limit) return;
      const task = pending.shift();
      now = task.at;
      task.fn();
    }
    assert.fail('The player did not finish requesting captions');
  }
  class XHR {
    callbacks = [];
    addEventListener(type, fn) { if (type === 'load') this.callbacks.push(fn); }
    open() {}
    emit(text) {
      this.responseType = 'text';
      this.responseText = text;
      for (const callback of this.callbacks) callback();
    }
  }
  const listeners = [], requested = [], delivered = [];
  const window = {
    addEventListener(type, fn) { if (type === 'message') listeners.push(fn); },
    postMessage(data) { if (data.kind === 'track') delivered.push(data.track); },
    fetch() { assert.fail('Unexpected fetch'); },
  };
  let current = netflix ? { trackId: 'off', isNoneTrack: true } : {};
  let active = 0, peak = 0;
  function change(track) {
    current = track;
    const from = netflix ? track.bcp47 : track.languageCode;
    if (!from) return;
    const to = track.translationLanguage?.languageCode;
    const lang = to || from;
    requested.push(lang);
    peak = Math.max(peak, ++active);
    const xhr = new XHR();
    xhr.open('GET', netflix ? '/offline.vtt' : `/api/timedtext?v=${id}&lang=${from}${to ? '&tlang=' + to : ''}`);
    defer(() => {
      active--;
      xhr.emit(netflix ? `WEBVTT\n\n00:00:00.000 --> 00:00:01.000\n${lang}\n`
        : JSON.stringify({ events: [{ tStartMs: 0, dDurationMs: 1000, segs: [{ utf8: lang }] }] }));
    }, 25);
  }
  const player = netflix ? {
    getTimedTextTrackList: () => languages.map(l => ({ trackId: 'track-' + l, bcp47: l, displayName: l })),
    getTimedTextTrack: () => current,
    setTimedTextTrack: change,
  } : {
    getPlayerResponse: () => ({
      videoDetails: { videoId: id },
      captions: { playerCaptionsTracklistRenderer: {
        captionTracks: languages.map(l => ({ vssId: '.' + l, languageCode: l, baseUrl: '/offline/' + l })),
        translationLanguages: auto ? [{ languageCode: 'es', languageName: { simpleText: 'Español' } }] : [],
      } },
    }),
    getOption: (_, key) => key === 'track' ? current : [],
    setOption: (_, key, track) => change(track),
    getPlayerState: () => 1,
  };
  if (netflix) {
    const videoPlayer = { getAllPlayerSessionIds: () => ['watch-test'], getVideoPlayerBySessionId: () => player };
    window.netflix = { appContext: { state: { playerApp: { getAPI: () => ({ videoPlayer }) } } } };
  }
  const document = {
    getElementById: id => id === 'movie_player' ? player : null,
    createElement: () => ({ remove() {} }), documentElement: { append() {} },
  };
  page.runInNewContext({
    window, document, location, URL, URLSearchParams, TextDecoder, Element: class {}, XMLHttpRequest: XHR,
    navigator: { languages: ['es-ES', 'en'], language: 'es-ES', userAgent: 'Offline test' }, setTimeout: defer,
  });
  for (const [i, step] of steps.entries()) {
    if (step === 'finish') await advance();
    else if (step === 'start') await advance(now);
    else for (const fn of listeners) {
      fn({ source: window, data: { source: 'mizune-content', kind: 'subtitles', id: String(i), languages: step } });
    }
  }
  await advance();
  assert.deepEqual(requested.sort(), [...expected].sort());
  assert.deepEqual(delivered.map(t => t.language).sort(), [...expected].sort());
  assert(delivered.every(t => t.text.includes(t.language)));
  if (auto) assert.equal(delivered.find(t => t.language === 'es').machine, true);
  assert(peak <= 1, 'Caption requests overlapped');
  assert(!current.languageCode && !current.bcp47, 'The player left captions on');
}

const ja = ['ja'], es = ['ja', 'es'], en = ['ja', 'en'];
for (const browser of ['chrome', 'firefox']) {
  const page = new Script(readFileSync(new URL(`../dist/${browser}/page.js`, import.meta.url), 'utf8'));
  for (const site of ['netflix', 'youtube']) {
    const run = (name, ...args) => test(`${browser} ${site} ${name}`, () => check(page, site, ...args));
    run('repeated requests', [es, es, 'finish', es], es);
    run('Spanish after Japanese', [ja, 'finish', ja, es, es, 'finish', es], es);
    run('Spanish while Japanese is loading', [ja, 'start', es, es, 'finish', ja, es], es);
    run('English followed by Spanish', [en, 'finish', es, es], ['ja', 'en', 'es']);
    run('no Japanese subtitles', [ja, 'finish', es], [], { noJapanese: true });
    if (site === 'youtube') run('automatic translation', [ja, 'start', es, 'finish', es], es, { auto: true });
  }
}
