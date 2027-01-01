// Run the bundled page script in isolation. The fake players deliver each track through the
// site's usual request hook after a short delay, so a second language can arrive mid-request.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { Script } from 'node:vm';

async function check(page, site, steps, expected, {
  auto = false, noJapanese = false, tracks = null, variants = [], preloaded, asr, saved,
} = {}) {
  const netflix = site === 'netflix';
  const id = '482';
  const location = new URL(netflix ? `https://www.netflix.com/watch/${id}` : `https://www.youtube.com/watch?v=${id}`);
  const languages = (tracks ?? ['ja', 'es', 'en']).filter(lang => !(auto && lang === 'es') && !(noJapanese && lang === 'ja'));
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
  let menu;
  const window = {
    addEventListener(type, fn) { if (type === 'message') listeners.push(fn); },
    postMessage(data) {
      if (data.kind === 'track') delivered.push(data.track);
      if (data.kind === 'answer' && data.id === 'list') menu = data.data;
    },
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
    const kind = track.kind === 'asr' ? '&kind=asr' : '';
    xhr.open('GET', netflix ? '/offline.vtt' : `/api/timedtext?v=${id}&lang=${from}${kind}${to ? '&tlang=' + to : ''}`);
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
        captionTracks: [
          ...languages.map(l => ({ vssId: '.' + l, languageCode: l, baseUrl: '/offline/' + l })),
          ...(asr ? [{ vssId: 'a.' + asr, languageCode: asr, kind: 'asr', baseUrl: '/offline/asr' }] : []),
        ],
        translationLanguages: (auto ? ['es'] : variants).map(languageCode => ({
          languageCode, languageName: { simpleText: languageCode },
        })),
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
  // The site may have shown a different variant before Mizune starts, and may restore it later.
  async function siteCaptions() {
    const previous = current;
    change(netflix ? { bcp47: preloaded, trackId: 'track-' + preloaded }
      : { languageCode: preloaded, kind: asr === preloaded ? 'asr' : '' });
    await advance();
    requested.pop();
    current = previous;
  }
  if (preloaded) await siteCaptions();
  for (const [i, step] of steps.entries()) {
    if (step === 'finish') await advance();
    else if (step === 'start') await advance(now);
    else for (const fn of listeners) {
      fn({ source: window, data: { source: 'mizune-content', kind: 'subtitles', id: String(i), languages: step } });
    }
  }
  await advance();
  if (asr || saved) {
    const ask = data => listeners.forEach(fn => fn({ source: window, data: { source: 'mizune-content', ...data } }));
    ask({ kind: 'trackList', id: 'list', translations: saved ? [saved] : [] });
    const lang = saved ?? asr.split('-')[0];
    const translation = menu.subtitles.find(t => t.language === lang && t.translated);
    if (saved) {
      assert(translation);
      ask({ kind: 'fetchTrack', track: translation.id });
      await advance();
      assert(delivered.some(t => t.language === lang && t.translated));
    } else {
      const captions = menu.subtitles.find(t => t.id === 'a.' + asr);
      assert(captions);
      const chosen = delivered.filter(t => t.language === lang).at(-1);
      if (translation) {
        assert(chosen.translated);
        assert.notEqual(captions.id, translation.id);
        if (!preloaded) {
          ask({ kind: 'fetchTrack', track: captions.id });
          await advance();
        }
        assert(delivered.some(t => t.language === lang && t.machine && !t.translated));
      } else {
        assert.equal(chosen.machine, !languages.includes(lang));
      }
    }
  }
  assert.deepEqual(requested.sort(), [...expected].sort());
  if (preloaded && asr) {
    assert.equal(delivered.shift().translated, false);
  } else if (preloaded) {
    await siteCaptions();
    const initial = delivered.shift();
    assert.equal(initial.fallbackVariant, true);
    const preferred = delivered.find(track => track.language === initial.language);
    assert.equal(preferred.fallbackVariant, false);
    assert.notEqual(preferred.name, initial.name);
  }
  assert.deepEqual(delivered.map(t => t.language).sort(), expected.map(tag => tag.split('-')[0]).sort());
  assert(delivered.every(t => t.text.includes(t.language)));
  if (tracks?.includes('pt-PT') && tracks.includes('pt-BR')) {
    for (const fn of listeners) fn({ source: window, data: { source: 'mizune-content', kind: 'trackList', id: 'list' } });
    for (const variant of ['pt-BR', 'zh-Hans']) {
      const first = menu.subtitles.find(track => track.language === variant.split('-')[0]);
      assert(first.id.endsWith(variant), first.id);
    }
  }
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
    for (const code of 'en es ar de fr hi hu id it ko nl pl pt ru sl sv th tr uk vi zh'.split(' ')) {
      run(`Japanese study with ${code} peeking`, [['ja', code]], ['ja', code], { tracks: ['ja', code] });
    }
    run('regional tracks', [['ja', 'zh', 'pt']], ['ja', 'zh-Hans', 'pt-BR'], {
      tracks: ['ja', 'zh-Hant', 'zh-Hans', 'pt-PT', 'pt-BR'],
    });
    run('regional tracks without a preferred variant', [['ja', 'zh', 'pt']], ['ja', 'zh-Hant', 'pt-PT'], {
      tracks: ['ja', 'zh-Hant', 'pt-PT'],
    });
    for (const preloaded of ['zh-Hant', 'pt-PT']) {
      run(`preloaded ${preloaded} does not mask the preferred track`, [['ja', 'zh', 'pt']], ['ja', 'zh-Hans', 'pt-BR'], {
        tracks: ['ja', 'zh-Hant', 'zh-Hans', 'pt-PT', 'pt-BR'], preloaded,
      });
    }
    if (site === 'youtube') {
      run('automatic translation', [ja, 'start', es, 'finish', es], es, { auto: true });
      run('plain subtitles before translations or automatic captions', [es], es, { asr: 'es', variants: ['es'] });
      run('automatic captions as a fallback', [es], es, { tracks: ['ja'], asr: 'es' });
      run('translation after automatic captions are already showing', [es], es, {
        tracks: ['ja'], asr: 'es', preloaded: 'es', variants: ['es'],
      });
      run('manual automatic captions alongside translated captions', [es], ['ja', 'es', 'es'], {
        tracks: ['ja'], asr: 'es', variants: ['es'],
      });
      run('captions and translations retain their own regional variants', [['ja', 'pt']], ['ja', 'pt-BR', 'pt-PT'], {
        tracks: ['ja'], asr: 'pt-PT', variants: ['pt-BR'],
      });
      run('saved translation outside the current peek language', [ja], es, {
        tracks: ['ja'], variants: ['es'], saved: 'es',
      });
      run('regional automatic translations', [['ja', 'zh', 'pt']], ['ja', 'zh-Hans', 'pt-BR'], {
        tracks: ['ja'], variants: ['zh-Hant', 'zh-Hans', 'pt-PT', 'pt-BR'],
      });
    }
  }
}
