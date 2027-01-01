// Beside each settings pane, what its settings look like: the toolbar's button and peeking, a
// lookup through the dictionaries in their order, the player stopping (or not) at each line, the
// player in its theme, an Anki card as it'll be made, and the keyboard with the player's keys.
// Drawn from the settings as they are, so a change shows here as it's made.
import { tr } from './language';
import { bandFor, bandColour } from './word-colours';
import { capLabel } from './content/keys';
import { h } from './dom';
import { PlayerSettings } from './player-settings';
import { canRunScripts, CardLook, PLAIN_LOOK, sideFrame, sides } from './anki-card';
import { sceneElement } from './scene';
import { AnkiState, Dictionary, LANGUAGES } from './setup';
import { Entry, Settings } from './shared';
import { glossaryText } from './content/glossary';
import { luminance } from './themes';

export interface PreviewState {
  pane: string;
  settings: Settings;
  player: PlayerSettings;
  /** The app's version while it answers lookups. */
  app: string | undefined;
  dictionaries: Dictionary[] | null;
  example: Entry | null;
  anki: AnkiState | null;
  /** With the app in use: how it makes a card, as it says; 'unknown' from an app too old to say; null till it has. */
  appCard: AppCard | 'unknown' | null;
  /** With the app in use: its cards' pictures move. */
  appAnimated: boolean;
  ankiEnabled: boolean;
  fill: boolean;
  rounded: boolean;
  /** The player's actions and what they're called, for the keyboard. */
  actions: { name: string; label: string }[];
  fixed: { caps: string[]; action: string }[];
}

/** How the app makes a card (ExtensionEngine.kt's "cardLook"). */
export interface AppCard {
  enabled: boolean;
  deck?: string;
  noteType?: string;
  tags?: string;
  /** The note type's own look; none where Anki couldn't say. */
  look?: CardLook | null;
  /** What still has to be set up in the app, where something does. */
  message?: string;
}

export interface Preview {
  element: HTMLElement;
  /** Stops what it's playing, before the next one's drawn. */
  stop?: () => void;
  /** The row pointed at in the pane (its title), or null, for the preview to pick out. */
  point?: (title: string | null) => void;
}

/** A part kept from one drawing to the next (see the options' carryOver), so a change moves. */
function keyed<T extends HTMLElement>(el: T, key: string): T {
  el.dataset.k = `pv:${key}`;
  return el;
}

function frame(label: string, caption: string | null, ...stage: HTMLElement[]): HTMLElement {
  const box = h('div', 'pv-block');
  const top = h('div', 'pv-label', label);
  // what's shown, on a panel of its own, in the middle of it
  const panel = h('div', 'pv-stage');
  panel.append(...stage);
  box.append(top, panel);
  if (caption) box.append(h('div', 'pv-caption', caption));
  return box;
}

const LINE = '今日はいい天気ですね';

/** The line in each language there is to peek in. */
export const PEEKS: Record<string, string> = {
  ar: 'الطقس جميل اليوم، أليس كذلك؟', zh: '今天天气真好啊。', nl: 'Mooi weer vandaag, hè?', en: 'Nice weather today, isn’t it?',
  fr: 'Il fait beau aujourd’hui, n’est-ce pas ?', de: 'Schönes Wetter heute, nicht wahr?', hi: 'आज मौसम अच्छा है, है ना?',
  id: 'Cuacanya bagus hari ini, ya?', it: 'Che bella giornata oggi, vero?', ja: LINE, ko: '오늘 날씨 좋네요.',
  pl: 'Ładna dziś pogoda, prawda?', pt: 'Que tempo bom hoje, não é?', ru: 'Сегодня хорошая погода, правда?',
  es: 'Hace buen tiempo hoy, ¿verdad?', th: 'วันนี้อากาศดีนะ', tr: 'Bugün hava çok güzel, değil mi?',
  uk: 'Сьогодні гарна погода, правда?', vi: 'Hôm nay trời đẹp nhỉ.',
};

/** A line with one of its words looked up. */
function lookedUp(): HTMLElement {
  const line = h('div', 'pv-line');
  line.lang = 'ja';
  line.append('今日はいい', h('span', 'pv-word', '天気'), 'ですね');
  return line;
}

// ---- General: the toolbar's button, and peeking -------------------------------------------------

function general(state: PreviewState): Preview {
  // the button as it shows in the toolbar: off, off on a video Mizune could start on, and on
  const states = h('div', 'pv-button-states');
  for (const [file, text] of [
    ['off-32', tr('Off in the tab')],
    ['can-32', tr('Off, on a video with Japanese subtitles')],
    ['32', tr('On in the tab')],
  ]) {
    const icon = h('img');
    icon.src = `icons/${file}.png`;
    icon.alt = '';
    states.append(append(h('div', 'pv-button-state'), append(h('span', 'pv-button'), icon), h('span', undefined, text)));
  }

  const peek = state.player.peekLanguage;
  const chosen = LANGUAGES.find(([code]) => code === peek)?.[1];
  const name = chosen && tr(chosen);
  const video = h('div', 'pv-video pv-scene');
  video.append(sceneElement());
  const lines = h('div', 'pv-peek');
  const ja = h('div', 'pv-sub', LINE);
  ja.lang = 'ja';
  lines.append(ja);
  if (peek) {
    const other = h('div', 'pv-sub pv-other', PEEKS[peek] ?? '');
    other.lang = peek;
    lines.append(other);
    lines.classList.add('peeking');
  }
  video.append(lines);
  const key = state.player.keys.Peek?.[0];
  return {
    element: append(h('div', 'pv-stack'),
      frame(tr('The toolbar’s button'), tr('Click it to turn Mizune on or off in a tab.'), states),
      frame(tr('Peeking'), peek
        ? tr("Hold {0} and the line shows in {1}.", key ? capLabel(key) : tr('the line'), name)
        : tr('Peeking’s off: the line stays in Japanese.'), video)),
  };
}

// ---- Dictionaries: a lookup through them, in their order ----------------------------------------

function meaningsOf(example: Entry | null) {
  const result = new Map<string, string[]>();
  for (const d of example?.definitions ?? []) {
    if (d.definitionTags.split(' ').includes('forms')) continue;
    const glosses = glossaryText(d.glossary).split('\n').map((line) => line.replace(/^\d+\.\s*/, '').trim()).filter(Boolean);
    if (glosses.length) result.set(d.dictionary, [...(result.get(d.dictionary) ?? []), ...glosses]);
  }
  return result;
}

function dictionaries(state: PreviewState): Preview {
  const panel = h('div', 'pv-panel');
  panel.append(lookedUp(), h('div', 'pv-rule'));
  const head = h('div', 'pv-head');
  head.lang = 'ja';
  head.append(h('b', undefined, '天気'), h('span', undefined, 'てんき'));
  panel.append(head);
  const entry = (title: string, glosses: string[], i: number) => {
    const block = keyed(h('div', 'pv-entry'), `dict:${title}`);
    block.append(h('span', 'pv-chip', title));
    const list = h('ol');
    for (const gloss of glosses) list.append(h('li', undefined, gloss));
    block.append(list);
    block.style.setProperty('--i', String(i));
    return block;
  };
  let caption = state.app !== undefined
    ? tr('Words are looked up in the app’s dictionaries, in the order set there.')
    : tr('A word’s meanings come from each dictionary in turn, top first. Ones turned off are left out.');
  const meanings = meaningsOf(state.example);
  if (state.app === undefined && !state.dictionaries?.some((d) => d.enabled && d.terms)) {
    head.replaceWith(h('div', 'pv-empty', tr('No dictionaries yet. Add one in the extension’s options.')));
    caption = state.dictionaries?.some((d) => d.terms > 0)
      ? tr('With every dictionary turned off, words aren’t looked up. Turn one on to have them back.')
      : tr('Words are looked up once there’s a dictionary: download one, or import a Yomitan dictionary.');
  } else if (meanings.size) {
    const tags = h('div', 'pv-tags');
    for (const f of state.example?.frequencies ?? []) {
      tags.append(keyed(h('span', 'pv-chip pv-freq', f.dictionary), `freq:${f.dictionary}`));
    }
    if (tags.childElementCount) head.append(tags);
    [...meanings].forEach(([title, lines], i) => panel.append(entry(title, lines.slice(0, 3), i)));
  } else {
    panel.append(h('div', 'pv-empty', tr('No definition for 天気.')));
  }
  return { element: frame(tr('A lookup'), caption, panel) };
}

// ---- Playback: the player beside its study panel, going from line to line ------------------------

const LINES = ['駅まで歩いて行こう', '今日はいい天気ですね', 'また明日'];
/** The study panel's transcript: a line either side of [LINES]. */
const TRANSCRIPT = ['今日も一日疲れたね', '明日は早く起きなきゃ', ...LINES, 'うん、行こう', 'バスはもう来ないよ'];
const LINE_MS = 1600;
const PAUSE_MS = 1100;

/**
 * Where the preview's loop is, kept from one drawing to the next, so a setting changed goes on
 * from there: the line, how far into it, a pause or a lookup under way, and how far the card's
 * open and the full lookup's grown.
 */
const loop = { line: 0, at: 0, paused: 0, nextAfter: false, looking: 0, looked: false, card: 0, full: -1, scroll: 0, scrollFrom: 0, scrollStart: 0 };

/** FastOutSlowInEasing, as the app's tweens. */
function eased(t: number): number {
  if (t <= 0) return 0;
  if (t >= 1) return 1;
  let lo = 0, hi = 1, s = t;
  const at = (a: number, b: number, u: number) => 3 * a * u * (1 - u) ** 2 + 3 * b * u * u * (1 - u) + u ** 3;
  for (let i = 0; i < 20; i++) {
    s = (lo + hi) / 2;
    if (at(0.4, 0.2, s) < t) lo = s;
    else hi = s;
  }
  return at(0, 1, s);
}

/**
 * The player beside its study panel, going from line to line. Halfway through the second, 天気 is
 * looked up: with simple lookup, a card opens in the transcript where its line is; without, the
 * panel has the line and the word's entry in full. The player stops at each line's end or not,
 * pauses for the lookup or not, and copies each line or not. Switching lookups, the full one grows
 * out of the card, or shrinks back into it, as in the player.
 */
function playback(state: PreviewState): Preview {
  const { autoPause, pauseOnLookup, copyLines, simpleLookup } = state.player;
  const stage = h('div', 'pv-pb');
  const video = h('div', 'pv-pb-video pv-scene');
  const scene = sceneElement();
  const sub = h('div', 'pv-sub');
  sub.lang = 'ja';
  const badge = h('div', 'pv-badge');
  const copied = h('div', 'pv-toast', tr('Copied'));
  video.append(scene, sub, badge, copied);
  const panel = h('div', 'pv-pb-panel');
  // the card a step off the panel: the more for a panel at or near black
  const background = getComputedStyle(document.documentElement).getPropertyValue('--background').trim();
  panel.style.setProperty('--shade', luminance(background) < 0.01 ? '9%' : '5%');
  const rows = TRANSCRIPT.map((text) => {
    const row = h('div', 'pv-pb-row', text);
    row.lang = 'ja';
    panel.append(row);
    return row;
  });
  const card = h('div', 'pv-pb-card');
  const cardIn = h('div', 'pv-pb-card-in');
  const cardLine = h('div', 'pv-pb-line');
  cardLine.lang = 'ja';
  cardLine.append('今日はいい', h('span', 'pv-word', '天気'), 'ですね');
  const reading = h('div', 'pv-pb-reading', 'てんき');
  const word = h('div', 'pv-pb-word', '天気');
  reading.lang = word.lang = 'ja';
  const meanings = [...meaningsOf(state.example).values()].flat().slice(0, 3);
  if (!meanings.length) meanings.push(tr('weather'));
  cardIn.append(cardLine, h('div', 'pv-pb-rule'), reading, word, h('div', 'pv-pb-meaning', meanings[0]), h('div', 'pv-pb-gap'), h('div', 'pv-pb-save', tr('+  Save word')));
  card.append(cardIn);
  const full = h('div', 'pv-pb-full');
  const fullIn = h('div', 'pv-pb-full-in');
  const fullLine = h('div', 'pv-pb-full-line');
  fullLine.lang = 'ja';
  const fullEntry = h('div', 'pv-pb-entry');
  const head = h('div', 'pv-pb-head');
  head.lang = 'ja';
  head.append(h('b', undefined, '天気'), h('span', undefined, 'てんき'));
  fullEntry.append(head);
  meanings.forEach((meaning, k) => {
    const sense = h('div', 'pv-pb-sense');
    sense.append(h('span', undefined, String(k + 1)), meaning);
    fullEntry.append(sense);
  });
  fullIn.append(fullLine, h('div', 'pv-pb-full-rule'), fullEntry);
  full.append(fullIn);
  panel.append(card, full);
  stage.append(video, panel);
  const track = h('div', 'pv-track');
  const dot = h('i', 'pv-head-dot');
  LINES.forEach((_, i) => {
    const seg = h('span', 'pv-seg');
    seg.style.left = `${6 + i * 32}%`;
    track.append(seg);
  });
  track.append(dot);
  const box = h('div', 'pv-player-mini');
  box.append(stage, track);
  const v = state.player.vocabulary;
  if (v && (v.frequency || v.highlight)) {
    // The same sample as desktop. Preview changes without reading the user's collection.
    const sample = h('div', 'pv-word-preview');
    sample.lang = 'ja';
    const dim = v.highlight && state.ankiEnabled && v.decks?.length !== 0;
    function word(text: string, rank: number, known = false) {
      const span = h('span', '', text);
      const band = bandFor(v, rank);
      if (dim && known) span.style.opacity = '0.6';
      else if (band != null) span.style.color = bandColour(v, band, document.documentElement.classList.contains('light'));
      return span;
    }
    sample.append(word('霧', 32000), 'の', word('向こう', 8500, !v.matureOnly), 'に',
      word('小さな', 1700), word('島', 13000), 'が', word('見える', 500, true), '。');
    box.append(sample);
  }

  // the first drawing has the lookup as set; a switch after it grows or shrinks
  if (loop.full < 0) loop.full = simpleLookup ? 0 : 1;
  const next = () => {
    loop.scrollFrom = loop.line + (loop.scroll - loop.line);
    loop.line = (loop.line + 1) % LINES.length;
    loop.scrollStart = performance.now();
    loop.looked = false;
    if (copyLines) {
      copied.classList.remove('on');
      void copied.offsetWidth;
      copied.classList.add('on');
    }
  };
  let frameId = 0;
  let last = performance.now();
  const tick = (now: number) => {
    const dt = Math.min(100, now - last);
    last = now;
    if (loop.looking > 0) loop.looking -= dt;
    if (loop.paused > 0) {
      loop.paused -= dt;
      if (loop.paused <= 0 && loop.nextAfter) {
        loop.nextAfter = false;
        loop.at = 0;
        next();
      }
    } else {
      const before = loop.at;
      loop.at += dt;
      // halfway through the second line, a word's looked up
      if (loop.line === 1 && before < LINE_MS / 2 && loop.at >= LINE_MS / 2) {
        loop.looked = true;
        if (pauseOnLookup) loop.paused = PAUSE_MS;
        else loop.looking = PAUSE_MS;
      }
      if (loop.at >= LINE_MS) {
        if (autoPause) {
          loop.at = LINE_MS;
          loop.paused = PAUSE_MS;
          loop.nextAfter = true;
        } else {
          loop.at = 0;
          next();
        }
      }
    }
    // the card opening over 320, the full lookup growing over 420, the transcript moving a line over 380
    loop.card = Math.min(1, Math.max(0, loop.card + (loop.looked ? 1 : -1) * dt / 320));
    loop.full = Math.min(1, Math.max(0, loop.full + (simpleLookup ? -1 : 1) * dt / 420));
    const s = eased(Math.min(1, (now - loop.scrollStart) / 380));
    loop.scroll = loop.scrollFrom + (loop.line - loop.scrollFrom) * s;
    draw();
    frameId = requestAnimationFrame(tick);
  };

  const draw = () => {
    const lookedUp = loop.line === 1 && (loop.looking > 0 || (loop.paused > 0 && !loop.nextAfter));
    sub.replaceChildren();
    if (lookedUp) sub.append('今日はいい', h('span', 'pv-word', '天気'), 'ですね');
    else sub.textContent = LINES[loop.line];
    badge.classList.toggle('on', loop.paused > 0);
    // a paused player's picture stands still
    scene.classList.toggle('ks-paused', loop.paused > 0);
    dot.style.left = `${6 + loop.line * 32 + (Math.min(loop.at, LINE_MS) / LINE_MS) * 26}%`;

    const w = panel.clientWidth, ht = panel.clientHeight;
    if (!w || !ht) return;
    const cardOpen = eased(loop.card), grown = eased(loop.full);
    const side = 5, rowHeight = 19, cardHeight = ht * 0.42, middle = ht * 0.5;
    const current = 2 + loop.line;
    // the card's height now, from its line's to its whole
    const open = rowHeight + (cardHeight - rowHeight) * cardOpen;
    const cardTop = middle - open / 2;
    rows.forEach((row, k) => {
      const part = k < current ? -(open - rowHeight) / 2 : k > current ? (open - rowHeight) / 2 : 0;
      const y = middle - rowHeight / 2 + rowHeight * (k - 2 - loop.scroll) + part;
      row.style.transform = `translateY(${y.toFixed(2)}px)`;
      row.style.opacity = String((1 - grown) * (k === current ? 1 - cardOpen : 0.5));
      row.classList.toggle('now', k === current);
    });
    card.style.transform = `translate(${side}px, ${cardTop.toFixed(2)}px)`;
    card.style.width = `${w - side * 2}px`;
    card.style.height = `${open.toFixed(2)}px`;
    card.style.opacity = String((1 - grown) * cardOpen);
    cardIn.style.height = `${cardHeight.toFixed(1)}px`;
    // the full lookup, in a frame growing out of the card (or the line) to the whole panel
    full.hidden = grown <= 0;
    const left = side * (1 - grown), top = cardTop * (1 - grown);
    full.style.transform = `translate(${left.toFixed(2)}px, ${top.toFixed(2)}px)`;
    full.style.width = `${(w - left * 2).toFixed(2)}px`;
    full.style.height = `${(open + (ht - open) * grown).toFixed(2)}px`;
    full.style.borderRadius = `${(7 * (1 - grown)).toFixed(2)}px`;
    full.style.setProperty('--grown', `${(grown * 100).toFixed(1)}%`);
    full.style.setProperty('--covered', `${(Math.min(1, grown / 0.2) * 100).toFixed(1)}%`);
    fullIn.style.width = `${w}px`;
    fullIn.style.height = `${ht}px`;
    fullIn.style.transform = `translateX(${(-left).toFixed(2)}px)`;
    fullIn.style.opacity = String(Math.min(1, Math.max(0, (grown - 0.2) / 0.6)));
    fullLine.replaceChildren();
    if (loop.looked && current === 3) fullLine.append('今日はいい', h('span', 'pv-word', '天気'), 'ですね');
    else fullLine.textContent = TRANSCRIPT[current];
    fullEntry.style.opacity = String(cardOpen);
  };
  frameId = requestAnimationFrame(tick);

  const said = [
    autoPause ? tr('It stops at the end of each line') : tr('It plays straight on from line to line'),
    pauseOnLookup ? tr('pauses while a word’s looked up') : tr('keeps playing while a word’s looked up'),
    copyLines ? tr('and copies each line as it comes.') : tr('and leaves the clipboard alone.'),
  ];
  const lookup = simpleLookup ? tr('A word opens on a card among the lines around it.') : tr('A word opens in full, from every dictionary.');
  return {
    element: frame(tr('Playing'), `${said[0]}, ${said[1]}, ${said[2]} ${lookup}`, box),
    stop: () => cancelAnimationFrame(frameId),
  };
}

// ---- Appearance: the player, in its theme ------------------------------------------------------

function appearance(state: PreviewState): Preview {
  const player = keyed(h('div', state.rounded ? 'pv-player framed' : 'pv-player'), 'player');
  const area = h('div', 'pv-area');
  const picture = keyed(h('div', state.fill ? 'pv-picture pv-scene filled' : 'pv-picture pv-scene'), 'picture');
  picture.append(sceneElement());
  area.append(picture);
  const side = h('div', 'pv-side');
  const top = h('div', 'pv-side-top');
  const line = h('div', 'pv-side-line', LINE);
  line.lang = 'ja';
  // the panel's line, at the size set, drawn at the scale the rest of the picture is
  line.style.fontSize = `${Math.round(state.player.lineSize * 0.34 * 10) / 10}px`;
  top.append(line);
  const body = h('div', 'pv-side-body');
  const head = h('div', 'pv-head small');
  head.lang = 'ja';
  head.append(h('b', undefined, '天気'), h('span', undefined, 'てんき'));
  body.append(head, h('i', 'pv-bone'), h('i', 'pv-bone short'), h('i', 'pv-bone'));
  side.append(top, body);
  const bar = h('div', 'pv-controls');
  bar.append(h('i', 'pv-play'), h('i', 'pv-progress'));
  player.append(area, side, bar);
  return {
    element: frame(tr('The player'), [
      state.fill ? tr('The picture fills its area, its edges cropped') : tr('The whole picture shows, with bars where it’s wider'),
      state.rounded ? tr('framed with rounded corners.') : tr('edge to edge.'),
    ].join(', '), player),
  };
}

// ---- Anki: a card, as it'll be made ------------------------------------------------------------

function ankiCard(state: PreviewState): Preview {
  const { settings, anki } = state;
  const own = state.app === undefined;
  // with the app in use, the card's the app's: where it goes and how it looks are as it says
  const theirs = !own && state.appCard && state.appCard !== 'unknown' ? state.appCard : null;
  const deck = own ? settings.deck : theirs?.deck ?? '';
  const noteType = own ? settings.noteType : theirs?.noteType ?? '';
  const tagged = own ? settings.tags : theirs?.tags ?? '';
  const on = own ? settings.anki && !!anki?.connected : !!theirs?.enabled && !theirs.message;
  const card = h('div', on ? 'pv-anki' : 'pv-anki off');
  const where = h('div', 'pv-where');
  where.append(
    h('span', undefined, deck || tr('No deck yet')), h('span', 'pv-sep', '›'),
    h('span', undefined, noteType || tr('No note type yet')),
  );
  // the note type's own look once AnkiConnect's said what it is (Mizune's own without it), else Anki's plain one
  const said = own ? anki?.look : theirs?.look;
  const real = said?.templates.length ? said : null;
  const look = real ?? { ...PLAIN_LOOK, fields: { ...PLAIN_LOOK.fields, Meaning: tr(PLAIN_LOOK.fields.Meaning) } };
  const faces = h('div', 'pv-card-sides');
  for (const side of sides(look, { Tags: tagged, Deck: deck, Type: noteType }, { dark: isDark(), animated: own ? settings.imageAnimated : state.appAnimated })) {
    const face = h('div', 'pv-card-face');
    face.append(h('div', 'pv-card-label', side.name), sideFrame(side));
    faces.append(face);
  }
  const tags = h('div', 'pv-tags');
  for (const tag of tagged.split(/\s+/).filter(Boolean)) tags.append(h('span', 'pv-chip', tag));
  // (an app that hasn't said where its cards go has no deck to name)
  if (own || (theirs?.enabled && theirs.noteType)) card.append(where);
  card.append(faces);
  if (tags.childElementCount) card.append(tags);
  const drawn = () => {
    const more = real!.templates.length > 1 ? tr(" The first of its {0} cards.", real!.templates.length) : '';
    const scripted = real!.templates[0] && /<script/i.test(real!.templates[0].front + real!.templates[0].back);
    const scripts = scripted && !canRunScripts() ? tr(' Its scripts don’t run in this browser’s preview.') : '';
    return tr("As Anki shows it, with {0}’s own look.{1}{2}", noteType, more, scripts);
  };
  let caption: string;
  if (!own) {
    if (state.appCard === null) caption = tr('Cards are made by the app, as its own Anki settings say.');
    else if (!theirs) caption = tr('Cards are made by the app, as its own Anki settings say. This Mizune is too old to say how its card looks, so this is Anki’s plain look.');
    else if (!theirs.enabled) caption = tr('Anki cards are off in the app.');
    else if (theirs.message) caption = tr("{0}, in the app.", theirs.message);
    else if (!real) caption = tr("Made by the app, in {0}. Anki has to be open for its own look to show here, so this is Anki’s plain one.", noteType);
    else caption = tr("{0} Made by the app, as its own Anki settings say.", drawn());
  } else if (!settings.anki) caption = tr('Anki cards are off.');
  else if (!anki?.connected) caption = real ? tr('Mizune’s own note type. It’s made in Anki, with the Mizune deck, once AnkiConnect answers.')
    : tr('Anki’s plain look, for now. Once AnkiConnect answers, the card’s drawn as the note type has it.');
  else if (!real) caption = tr('Choose a note type, and the card’s drawn as it has it.');
  else caption = `${drawn()} ` + (settings.warnDuplicates ? tr('If the deck has the word already, it asks first.') : tr('It’s made even if the deck has the word already.'));
  return { element: frame(tr('A card'), caption, card) };
}

/** Whether the page is drawn dark, for Anki's night mode. */
function isDark(): boolean {
  const [r, g, b] = (getComputedStyle(document.body).backgroundColor.match(/\d+/g) ?? ['255', '255', '255']).map(Number);
  return 0.299 * r + 0.587 * g + 0.114 * b < 128;
}

// ---- Keyboard: the player's keys ---------------------------------------------------------------

const ROWS = [
  ['Escape', 'Q', 'W', 'E', 'R', 'T', 'Y', 'U', 'I', 'O', 'P'],
  ['A', 'S', 'D', 'F', 'G', 'H', 'J', 'K', 'L', ';'],
  ['Z', 'X', 'C', 'V', 'B', 'N', 'M', ',', '.', '/'],
];

function keyboard(state: PreviewState): Preview {
  // what each key does, and the row each action's on
  const does = new Map<string, { title: string; cap: string }[]>();
  const add = (key: string, title: string, cap: string) => does.set(key, [...(does.get(key) ?? []), { title, cap }]);
  for (const { name, label } of state.actions) {
    for (const binding of state.player.keys[name] ?? []) add(binding.split('+').pop() || '+', label, capLabel(binding));
  }
  for (const { caps, action } of state.fixed) {
    for (const cap of caps) add(cap === 'Esc' ? 'Escape' : cap, action, cap);
  }

  const board = h('div', 'pv-keyboard');
  const keys = new Map<string, HTMLElement>();
  const cap = (key: string, wide = '') => {
    const el = h('div', `pv-key${wide}`, key === 'Escape' ? 'esc' : key === 'Space' ? '' : capLabel(key));
    const jobs = does.get(key);
    if (jobs) {
      el.classList.add('bound');
      if (jobs.every((j) => j.cap.length > 1 && /[⇧⌃⌥⌘]|Shift|Ctrl|Alt/.test(j.cap))) el.classList.add('with-modifier');
    }
    el.addEventListener('mouseenter', () => say(key));
    el.addEventListener('mouseleave', () => say(null));
    keys.set(key, el);
    return el;
  };
  ROWS.forEach((row, i) => {
    const line = h('div', 'pv-keys');
    line.style.paddingLeft = `${[0, 14, 28][i]}px`;
    line.append(...row.map((key) => cap(key)));
    board.append(line);
  });
  const bottom = h('div', 'pv-keys pv-bottom');
  const arrows = h('div', 'pv-arrows');
  const upRow = h('div', 'pv-keys');
  upRow.append(cap('Up'));
  const downRow = h('div', 'pv-keys');
  downRow.append(cap('Left'), cap('Down'), cap('Right'));
  arrows.append(upRow, downRow);
  bottom.append(cap('Space', ' space'), arrows);
  board.append(bottom);

  const caption = h('div', 'pv-caption pv-says');
  const idle = tr('Keys lit do something in the player. Point at one, or at a row, to see which.');
  caption.textContent = idle;
  const say = (key: string | null) => {
    for (const el of keys.values()) el.classList.remove('lit');
    document.querySelectorAll('.row.key.pv-lit').forEach((r) => r.classList.remove('pv-lit'));
    if (!key) {
      caption.textContent = idle;
      return;
    }
    keys.get(key)?.classList.add('lit');
    const jobs = does.get(key);
    caption.textContent = jobs ? jobs.map((j) => `${j.cap}: ${j.title}`).join(' · ') : tr("{0} isn’t used", capLabel(key));
    // and the rows those are, in the pane
    for (const job of jobs ?? []) {
      document.querySelector(`.row.key[data-k="r:${CSS.escape(job.title)}"]`)?.classList.add('pv-lit');
    }
  };
  const point = (title: string | null) => {
    for (const el of keys.values()) el.classList.remove('lit');
    if (!title) {
      caption.textContent = idle;
      return;
    }
    const lit: string[] = [];
    for (const [key, jobs] of does) {
      const job = jobs.find((j) => j.title === title);
      if (job) {
        keys.get(key)?.classList.add('lit');
        lit.push(job.cap);
      }
    }
    caption.textContent = lit.length ? `${lit.join(tr(' or '))}: ${title}` : tr("{0}: no key yet", title);
  };

  const block = frame(tr('The keys'), null, board);
  block.append(caption);
  return { element: block, point };
}

function append(parent: HTMLElement, ...children: HTMLElement[]): HTMLElement {
  parent.append(...children);
  return parent;
}

/** The pane's preview, if it has one. */
export function preview(state: PreviewState): Preview | null {
  switch (state.pane) {
    case 'General': return general(state);
    case 'Dictionaries': return dictionaries(state);
    case 'Playback': return playback(state);
    case 'Appearance': return appearance(state);
    case 'Anki': return ankiCard(state);
    case 'Keyboard': return keyboard(state);
    default: return null;
  }
}
