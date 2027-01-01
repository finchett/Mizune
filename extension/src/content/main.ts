// Mizune on a page with a video: finds the Japanese line for the moment, shows it over the
// video, looks words up in Mizune, and makes Anki cards with the line's audio and a picture.
// Lines move as in the app (PlayerSession.kt): previous, next, replay, and stopping at a line's end.
import { loadLanguage, localise, tr, website } from '../language';
import { FrameCollector } from '../animated-webp';
import { ANIMATION, api, blobBase64, Colors, Cue, DEFAULT_THEME, encodeStill, Entry, FoundShow, FoundTrack, Hello, isGecko, listen, LookupResult, meanLuma, mergeShow, PAGE, quietHelp, sameTrack, saveSettings, setQuietHelp, StillFormat, TabStatus, TabVideo, siteOf, showHas, toBase64, ToBackground, ToContent, trackKey } from '../shared';
import { Controls, ICONS, LineStop } from './controls';
import { Episodes } from './episodes';
import { Menu, MenuItem } from './menu';
import { actionFor, isTyping } from './keys';
import * as help from './card-help';
import { Overlay } from './overlay';
import { Making, MAKING_IN, MAKING_OPEN, MAKING_OUT, PICTURE_INSET } from './making';
import { KeptVideo } from './keep-video';
import { Pieces, Timeline } from './timeline';
import { ease } from './motion';
import { glossaryText } from './glossary';
import { Previews } from './previews';
import { CARD_GAP, clampFraction, DEFAULT_FRACTION, Panel } from './panel';
import { displayMeaning, plainOf, SaveWordState } from './simple-view';
import { CardLookup } from './transcript';
import { NoAudio, Recorder, startRecording } from './recorder';
import { largestVideo, Playback, Site, siteFor, SiteSetting, SiteTracks } from './site';
import { configureWords, host, split } from './vocabulary';
import { AnkiWarning } from './anki-warning';
import { Tutorial } from './tutorial';

declare global {
  interface Window {
    __mizuneContent?: boolean;
  }
}

/** Mizune's own messages need at least this; older apps are asked to update. */
const PROTOCOL = 1;
/** Pause slightly early so the next line's first syllable isn't heard. */
const END_MARGIN = 0.05;
/** Paused less than this into a line counts as at its start, where "previous" goes further back. */
const REPLAY_MARGIN = 0.5;
/** How far into a line a paused jump lands (s). */
const LAND_MARGIN = 0.05;
/** The keys that move to a line. */
const LINE_ACTIONS = new Set(['PreviousLineAsSet', 'NextLineAsSet', 'PreviousLine', 'NextLine', 'PreviousLineStop', 'NextLineStop', 'ReplayLine']);
const SUBTITLE_FILE = /\.(srt|ass|ssa|vtt|ttml|dfxp|xml)$/i;

const background = (message: ToBackground): Promise<any> => api.runtime.sendMessage(message);

interface Track {
  cues: Cue[];
  label: string;
  fromFile: boolean;
  /** A dropped file belongs to the video that was playing when it was chosen. */
  fileVideoId?: string | null;
  /** Its menu choice (see [trackKey]); none for a file of the user's. */
  key?: string;
}

/**
 * The site's pictures of each video it's played, for over the seek bar, by its ID: they come as the
 * site's player starts, which can be before Mizune does. The latest few are kept.
 */
const previews = new Map<string, Previews>();

function addPreviews(videoId: string, bif: ArrayBuffer) {
  const found = Previews.from(bif);
  if (!found) return;
  previews.get(videoId)?.dispose();
  previews.delete(videoId);
  previews.set(videoId, found);
  for (const [id, old] of previews) {
    if (previews.size <= 3) break;
    old.dispose();
    previews.delete(id);
  }
}

const fileKey = (track: FoundTrack) => `${track.videoId}/${trackKey(track)}/${track.name}`;
const trackLanguage = (key: string) => key.split('+')[0];

/** Older choices used +cc for both captions and translations. Prefer a match, then the
 * translation if this video has no captions in that language. */
function chosenTrack<T extends Pick<FoundTrack, 'language' | 'captions' | 'translated'>>(tracks: T[], key?: string) {
  if (!key) return undefined;
  return tracks.find(t => trackKey(t) === key)
    ?? (key.endsWith('+cc') ? tracks.find(t => t.translated && t.language === trackLanguage(key)) : undefined);
}

/** The app's words for peeking with nothing to show (PlayerScreen.kt). */
/** While the extension's own engine is busy with a dictionary, and the player waits for it. */
const SETTING_UP = 'Mizune’s dictionaries are still going in. The player starts once they’re in.';
const PEEK_OFF = 'Peeking is off. Choose a peek language in Mizune’s settings, or a translation track under ⚙.';

interface Lookup {
  lineIndex: number;
  text: string;
  start: number;
  length?: number;
  result: LookupResult | null;
  /** Looked up by a click, rather than picked for the line. */
  clicked?: boolean;
  automatic?: boolean;
}

/** How many lines' words looked up ahead are kept. */
const AHEAD_KEPT = 40;

class Session {
  private site: Site = siteFor(location.hostname);
  private overlay: Overlay;
  private on = false;
  private hello: Hello | null = null;
  private helloRequest = 0;
  private primary: Track | null = null;
  private secondary: Track | null = null;
  private title: string | null = null;
  private offset = 0;
  private lineIndex = -1;
  private lineActive = false;
  private stopAfterLine = -1;
  private keepPlaying = false;
  private autoPausedLine = -1;
  private autoPause = false;
  private lineHidden = false;
  private peeking = false;
  private lookup: Lookup | null = null;
  private lastLookup: Lookup | null = null;
  private lookupSerial = 0;
  private pausedForLookup = false;
  private busy = false;
  /** The card being made, while it's up. */
  private shownCard: Making | null = null;
  private notes = new Map<string, number>();
  private frame = 0;
  private trackKey = '';
  private appliedStudy = '';
  private trackRequest = 0;
  /** Only another study choice, leaving the video or stopping cancels a file read. */
  private fileRequest: { videoId: string | null } | null = null;
  private parsed = new Map<string, Cue[]>();
  private dismissedPrompt = false;
  private shownVideoId: string | null = null;
  /** Mizune's controls, on a site whose own it replaces (Netflix). */
  private controls: Controls | null = null;
  /** The way back and the episode list, over the video and at the head of the panel. */
  private episodes: Episodes | null = null;
  /** The video the page was last asked about its show for. */
  private askedShow: string | null = null;
  /**
   * The shows found here, kept as well as the background keeps them: it keeps only the last few,
   * and Firefox and Chrome stop it when it's idle, which forgets them.
   */
  private knownShows = new Map<string, FoundShow>();
  /** The app's study panel, beside a site's player that makes room for it (Netflix). */
  private panel: Panel | null = null;
  /** Put away with S, as the app's full view, which has the line over the video again. */
  private panelHidden = false;
  /** The line the panel last looked a word up in by itself. */
  private autoLookedUp = -1;
  /** Simple lookup: lines' words looked up ahead, so the card has the next one's as it gets there, by text and translation. */
  private ahead = new Map<string, LookupResult>();
  /** A line clicked in the transcript, and the word clicked in it: looked up once it's playing. */
  private pendingWord: { line: number; index: number } | null = null;
  /** The key holding the peek, so letting it go ends the peek whatever was held with it. */
  private peekCode = '';
  /** The card's lookup, kept as one, so the transcript sees when it changes. */
  private cardLookup: { from: Lookup | 'none'; card: CardLookup } | null = null;
  /** The panel's line is held down, to peek. */
  private holding = false;
  /** Paused by a stop at a line's end, rather than by the user. */
  private stoppedAtLine = false;
  /** The panel's been out since Mizune started here, so it slides from now on. */
  private panelPlaced = false;
  private copiedLine = -1;
  /** The picture fills the area, as the app's Z. */
  private fill = false;
  /** As the app's Rounded corners setting: the video and panel as cards with a gap; off by default here. */
  private rounded = false;
  /** The track menu (⚙), from the panel's bottom row or the bar. */
  private menu: Menu;
  /** What the track menu chose, kept for the videos after: the subtitles to study, and the translation. */
  private choice: { study?: string; translation?: string } = {};
  /** The tracks the site's player has, as it last said. */
  private siteTracks: SiteTracks | null = null;
  /** Tracks the site's being asked for, by their key. */
  private fetching = new Set<string>();
  /** The first-play tutorial, the first time there are lines to study. */
  private tutorial = new Tutorial(() => {
    api.storage.local.set({ tutorialSeen: true }).catch(() => {});
    this.site.play();
    this.needsDictionary();
  });
  private tutorialAsked = false;

  constructor() {
    this.overlay = new Overlay({
      point: (index) => {
        this.pinned = true;
        void this.lookUp(index);
      },
      hover: (index) => this.hoverWord(index),
      select: (start, end) => {
        this.pinned = true;
        void this.lookUp(start, end - start);
      },
      leave: () => {
        this.pinned = false;
        void this.hoverWord(-1);
        this.closeLookup();
      },
      add: (entry) => this.addCard(entry),
      remove: (entry) => this.removeCard(entry),
      file: (file) => this.useFile(file),
      toggleSimple: () => this.toggleSimple(),
    });
    if (this.site.ownControls) {
      this.episodes = new Episodes({
        back: this.site.ownControls.back ? () => this.site.ownControls?.back?.() : undefined,
        open: (url) => background({ type: 'openPage', url }).catch(() => {}),
        listOpen: (open) => {
          if (open) this.menu.close();
          if (this.controls) this.controls.menuOpen = open || this.menu.isOpen;
        },
      });
      this.controls = new Controls({
        togglePlay: () => (this.site.video()?.paused ? this.site.play() : this.site.pause()),
        seek: (seconds) => this.site.seek(seconds),
        previousLine: () => this.previousLine(this.lineStop === 'every'),
        replayLine: () => this.replayLine(true),
        nextLine: () => this.nextLine(this.lineStop === 'every'),
        toggleStop: () => this.setAutoPause(this.lineStop !== 'every'),
        setVolume: (level) => this.site.setVolume(level, false),
        toggleMute: () => {
          const video = this.site.video();
          if (video) this.site.setVolume(video.volume, !video.muted);
        },
        fullscreen: () => this.toggleFullscreen(),
        togglePanel: () => this.togglePanel(),
        trackMenu: (anchor) => {
          this.episodes?.close();
          this.openTrackMenu(anchor);
        },
      });
      this.controls.backCorner.append(this.episodes.pill());
      this.overlay.mount(this.controls.element);
      this.overlay.mount(this.controls.backCorner);
    }
    // where Mizune's player is a box in the site's page (YouTube's), it all scrolls with the page
    this.overlay.inPage(!!this.site.stage);
    if (this.site.makeRoom || this.site.stage) {
      this.panel = new Panel({
        point: (index) => this.lookUp(index),
        select: (start, end) => this.lookUp(start, end - start),
        hold: (on) => (this.holding = on),
        previousLine: () => this.previousLine(this.lineStop === 'every'),
        replayLine: () => this.replayLine(true),
        nextLine: () => this.nextLine(this.lineStop === 'every'),
        toggleStop: () => this.setAutoPause(this.lineStop !== 'every'),
        add: (entry) => this.addCard(entry),
        remove: (entry) => this.removeCard(entry),
        toggleSimple: () => this.toggleSimple(),
        cardPoint: (line, index) => line === this.lineIndex && this.lookUp(index),
        cardSelect: (line, start, end) => line === this.lineIndex && this.lookUp(start, end - start),
        play: (line, index) => this.playFrom(line, index),
        wordAt: async (line, index) => {
          const text = this.primary?.cues[line]?.text;
          if (!text || !this.hello?.dictionaries) return null;
          return this.wordAround(text, index);
        },
        resized: (fraction) => this.saveView({ panelFraction: fraction }),
      });
      this.panel.setFraction(DEFAULT_FRACTION);
      this.panel.setRounded(false);
      this.overlay.mountBeside(this.panel.element);
    }
    api.storage.local.get('view').then(({ view }: any) => {
      if (!view) return;
      this.panelHidden = !!view.panelHidden;
      this.fill = !!view.fill;
      this.setRounded(!!view.rounded);
      this.choice = view.tracks ?? {};
      this.panel?.setFraction(clampFraction(view.panelFraction ?? DEFAULT_FRACTION));
    }).catch(() => {});
    this.menu = new Menu((open) => {
      if (this.controls) this.controls.menuOpen = open || !!this.episodes?.isOpen;
    }, () => this.site.stage?.() ?? null);
    this.overlay.mountBeside(this.menu.element);
    if (this.episodes) this.overlay.mountBeside(this.episodes.list);
    this.overlay.mountBeside(this.tutorial.element);
    this.localise();
    this.onPointerMove = this.onPointerMove.bind(this);
    this.onWheel = this.onWheel.bind(this);
    this.onPointerOut = this.onPointerOut.bind(this);
    this.onKeyDown = this.onKeyDown.bind(this);
    this.onKeyUp = this.onKeyUp.bind(this);
    this.onDrag = this.onDrag.bind(this);
    this.onDrop = this.onDrop.bind(this);
  }

  /** On Netflix and YouTube, with Mizune on in the tab, it starts once a Japanese file turns up; anywhere else it asks for one. */
  get automatic() {
    return this.site.kind !== 'other';
  }

  /** Mizune can't start here, and its message has been closed: it's off in the tab, as its button then shows. */
  private turnOff() {
    this.stop();
    background({ type: 'tabOff' }).catch(() => {});
  }

  /**
   * Whether the site has Japanese subtitles for what's playing, as its player lists them; null
   * while it can't say (its player isn't up yet, or it's showing an advert).
   */
  async japanese(): Promise<boolean | null> {
    if (this.primary?.cues.length && !this.primary.fromFile) return true;
    if (this.site.japanese) return this.site.japanese();
    const list = await this.site.trackList?.();
    return list?.subtitles.length ? list.subtitles.some((t) => t.language === 'ja') : null;
  }

  get running() {
    return this.on;
  }

  get videoId() {
    return this.site.videoId();
  }

  get watching() {
    return this.site.watching();
  }

  /** Gets the site to download its Japanese subtitles and the peek language's, where it only downloads what it shows. */
  requestSubtitles() {
    const peek = this.hello && this.peekLanguage;
    this.site.requestSubtitles?.(peek && peek !== 'ja' ? ['ja', peek] : ['ja']);
  }

  /** The app's peek language (null while peeking's off), or English without the app's say. */
  private get peekLanguage(): string | null {
    return this.hello?.peekLanguage === undefined ? 'en' : this.hello.peekLanguage;
  }

  async start(asked: boolean) {
    if (this.on) return;
    this.on = true;
    const request = ++this.helloRequest;
    this.dictionaryAsked = false;
    this.dismissedPrompt = false;
    this.overlay.attach();
    addEventListener('keydown', this.onKeyDown, true);
    addEventListener('keyup', this.onKeyUp, true);
    addEventListener('dragover', this.onDrag, true);
    addEventListener('drop', this.onDrop, true);
    addEventListener('dragleave', this.onDrag, true);
    addEventListener('pointermove', this.onPointerMove, true);
    addEventListener('wheel', this.onWheel, { capture: true, passive: false });
    document.addEventListener('pointerout', this.onPointerOut, true);
    document.addEventListener('fullscreenchange', () => this.overlay.attach());
    this.systemDark.addEventListener('change', this.onSystemTheme);
    this.tick();

    // the extension's own engine answers nothing while a dictionary goes in, which can take minutes
    let setupNotice: string | undefined;
    const waiting = setTimeout(async () => {
      const busy = await background({ type: 'engineBusy' }).catch(() => null);
      if (busy?.importing && request === this.helloRequest && !this.hello) {
        setupNotice = tr(SETTING_UP);
        this.overlay.notice(setupNotice, { stay: true, spinner: true });
      }
    }, 1500);
    const hello = await host({ type: 'hello' });
    clearTimeout(waiting);
    if (request !== this.helloRequest) return;
    if (setupNotice) this.overlay.closeNotice(setupNotice);
    if (hello?.type !== 'hello') return this.notSetUp(hello?.message);
    if (hello.protocol < PROTOCOL) {
      return this.overlay.prompt(tr('Mizune needs updating'), tr("This extension needs a newer Mizune than {0}. Update it from its settings, or from mizune.app.", hello.version), [
        { label: tr('Close'), run: () => this.turnOff() },
      ]);
    }
    // the site's own controls go only once Mizune's are coming in their place
    this.site.ownControls?.hide(true);
    this.useHello(hello);
    await this.loadTracks(asked);
  }

  private useHello(hello: Hello) {
    // an app from before Z worked in the browser
    hello.keys = { FillFit: ['Z'], SeekBack: ['Y', 'Shift+Left'], SeekForward: ['O', 'Shift+Right'], ...hello.keys };
    // and one from before the word keys, which keeps any of them it gives to something else
    const taken = new Set(Object.values(hello.keys).flat());
    hello.keys = { PreviousWord: [','].filter((k) => !taken.has(k)), NextWord: ['.'].filter((k) => !taken.has(k)), ...hello.keys };
    // and one from before ↑ and ↓ moved between lines
    const given = new Set(Object.values(hello.keys).flat());
    hello.keys = { PreviousLineAsSet: ['Up'].filter((k) => !given.has(k)), NextLineAsSet: ['Down'].filter((k) => !given.has(k)), ...hello.keys };
    // stopping at each line starts as the setting has it, and follows the setting when that's
    // changed; other settings read again leave it as it was last turned on or off here
    if (!this.hello || hello.autoPause !== this.hello.autoPause) this.autoPause = hello.autoPause;
    this.hello = hello;
    this.overlay.scrollbars(!!hello.scrollbars);
    this.applyTheme();
    this.deckRevision++;
    this.ahead.clear();
    if (hello.anki && hello.vocabulary) this.warning.start();
    else this.warning.stop();
    void this.refreshLookup(true);
    void this.refreshDeck(true);
  }

  private readonly reloadDeck = () => void this.refreshDeck(true);
  private readonly warning = new AnkiWarning(() => {
    if (this.controls) this.controls.ankiWarning = this.warning.items.length > 0;
    this.menu.refresh();
  }, this.reloadDeck, this.reloadDeck);

  private deckRevision = 0;
  private manualRequest = -1;

  private async refreshDeck(reconsider = false) {
    const hello = this.hello;
    if (!hello?.vocabulary || !hello.anki || (!hello.vocabulary.highlight && !hello.simpleLookup)) return;
    const revision = ++this.deckRevision;
    const reply = await host({ type: 'refreshDeck' }).catch(() => null);
    if (!this.on || hello !== this.hello || revision !== this.deckRevision || reply?.type !== 'refreshDeck') return;
    this.deckRevision++;
    configureWords(hello.vocabulary, this.overlay.light);
    this.ahead.clear();
    await this.refreshLookup(reconsider);
  }

  private async refreshLookup(reconsider: boolean) {
    const shown = this.lookup;
    if (!shown?.result || this.lineIndex !== shown.lineIndex || this.manualRequest === this.lookupSerial) return;
    if (reconsider && shown.automatic && !this.busy) return this.lookUpLine(shown.lineIndex, shown.text);
    // A manual selection or a card just saved stays put while its membership icon changes.
    const serial = this.lookupSerial;
    const updated = await host({ type: 'lookup', text: shown.text, start: shown.start,
      length: shown.length ?? shown.result.matchLength, ...this.simpleAsk(shown.lineIndex) });
    if (serial === this.lookupSerial && this.lookup === shown && updated?.type === 'lookup') {
      this.lookup = { ...shown, result: updated };
      this.lastLookup = this.lookup;
      this.renderLookup();
    }
  }

  localise() {
    this.overlay.localise();
    localise(this.menu.element);
    this.episodes?.localise();
    this.menu.refresh();
    this.tutorial.localise();
    this.cardLookup = null;
    this.panel?.transcript.localise();
    if (this.panelOut && this.hello?.dictionaries === 0) {
      this.panel!.showLookup(this.hello.local ? 'noLocalDictionaries' : 'noDictionaries', () => false, false, false);
    } else if (this.on) this.renderLookup();
  }

  /** The settings changed (in the options or the app): takes them up as they are now. */
  async settingsChanged() {
    // the options' own, for how the video looks
    const { view } = (await api.storage.local.get('view').catch(() => ({}))) as { view?: { fill?: boolean; rounded?: boolean } };
    this.fill = !!view?.fill;
    this.setRounded(!!view?.rounded);
    if (!this.on || !this.hello) return;
    const request = ++this.helloRequest;
    const hello = await host({ type: 'hello' });
    if (request !== this.helloRequest || hello?.type !== 'hello') return;
    const peek = this.peekLanguage;
    this.useHello(hello);
    // A translation chosen in the player (including None) takes precedence over the default.
    if (peek !== this.peekLanguage && this.automatic) await this.loadTracks();
  }

  /** What it's doing, for the toolbar's button, in a tab Mizune's [on] in or not. */
  status(on: boolean, japanese: boolean | null): TabStatus {
    const cues = this.primary?.cues;
    return {
      type: 'status',
      site: this.site.kind,
      watching: this.site.watching(),
      on,
      japanese,
      title: this.title ?? this.site.title(),
      lines: cues?.length || null,
      at: Math.max(0, this.lineIndex),
    };
  }

  stop() {
    this.on = false;
    this.helloRequest++;
    this.hello = null;
    ++this.trackRequest;
    this.fileRequest = null;
    this.warning.stop();
    this.ankiWait?.stop();
    cancelAnimationFrame(this.frame);
    removeEventListener('keydown', this.onKeyDown, true);
    removeEventListener('keyup', this.onKeyUp, true);
    removeEventListener('dragover', this.onDrag, true);
    removeEventListener('drop', this.onDrop, true);
    removeEventListener('dragleave', this.onDrag, true);
    removeEventListener('pointermove', this.onPointerMove, true);
    removeEventListener('wheel', this.onWheel, true);
    document.removeEventListener('pointerout', this.onPointerOut, true);
    this.closeLookup();
    // a card being made goes with it, and the video in its picture is let go of at once: left
    // held, it would still be there, without its card, when Mizune's next started
    this.hold = null;
    const card = this.shownCard;
    this.shownCard = null;
    void card?.close();
    this.overlay.detach();
    this.site.hideOwnSubtitles(false);
    this.site.settle?.(false);
    this.site.ownControls?.hide(false);
    this.site.ownControls?.hideCursor(false);
    this.menu.close();
    this.tutorial.close();
    this.tutorialAsked = false;
    this.panel?.show(false, false);
    this.panelPlaced = false;
    this.interlude = false;
    this.shownVideoId = null;
    this.site.makeRoom?.(0);
    this.site.placeVideo?.(null);
    this.site.fill(false);
    this.systemDark.removeEventListener('change', this.onSystemTheme);
    this.forgetKept();
  }

  /** Stops, and forgets the video it was on: its lines, and the words looked up in them. */
  private leave() {
    this.stop();
    this.primary = null;
    this.secondary = null;
    this.trackKey = '';
    this.appliedStudy = '';
    ++this.trackRequest;
    this.lastLookup = null;
    this.panel?.clearLookup();
    this.shownVideoId = null;
    this.title = null;
    this.offset = 0;
    this.lineIndex = -1;
    this.autoLookedUp = -1;
  }

  private notSetUp(message?: string) {
    if (message === 'notInstalled') {
      this.overlay.prompt(
        tr('Mizune isn’t set up for this browser'),
        tr('The extension looks words up and adds cards with the Mizune app. Install Mizune, open it once, and turn on Settings › General › Browser extension. Then reload this page.'),
        [{ label: tr('Close'), run: () => this.turnOff() }, { label: tr('Get Mizune'), main: true, href: website() }],
      );
    } else {
      this.overlay.prompt(tr('Mizune didn’t answer'), message ?? tr('Something went wrong talking to Mizune.'), [{ label: tr('Close'), run: () => this.turnOff() }]);
    }
  }

  /** The extension's own engine, with nothing to look words up in yet. */
  private dictionaryAsked = false;
  private needsDictionary() {
    if (!this.on || !this.hello?.local || this.hello.dictionaries || this.dictionaryAsked) return;
    this.dictionaryAsked = true;
    this.overlay.prompt(
      tr('Mizune needs a dictionary'),
      tr('Download a dictionary in the extension’s settings, import a Yomitan dictionary or use the Mizune app’s dictionaries.'),
      [
        { label: tr('Not now'), run: () => this.overlay.closePrompt() },
        { label: tr('Get Mizune'), href: website() },
        { label: tr('Open options'), main: true, run: () => { this.overlay.closePrompt(); background({ type: 'openOptions', pane: 'Dictionaries' }); } },
      ],
    );
  }

  private readonly systemDark = matchMedia('(prefers-color-scheme: dark)');
  private readonly onSystemTheme = () => {
    this.applyTheme();
    if (this.on) this.renderLookup();
  };

  private applyTheme() {
    if (!this.hello) return;
    const theme = this.hello.theme ?? DEFAULT_THEME;
    const dark = theme.mode === 'dark' || (theme.mode === 'auto' && this.systemDark.matches);
    const colors: Colors | undefined = dark ? theme.dark ?? theme.light : theme.light ?? theme.dark;
    if (colors) this.overlay.theme(colors);
    configureWords(this.hello.vocabulary, this.overlay.light);
  }

  // ---- subtitles ----------------------------------------------------------------------------

  /**
   * What show this is, with its seasons and episodes, as the page found it, for the episode list;
   * the page's asked once a video if it hasn't said.
   */
  /** The show what's playing is in, as loadShow last found it. */
  private show: FoundShow | null = null;

  async loadShow() {
    if (!this.episodes) return;
    const shows: FoundShow[] = await background({ type: 'shows' }).catch(() => []);
    for (const found of shows) {
      const key = `${found.site}/${found.id}`;
      const known = this.knownShows.get(key);
      this.knownShows.delete(key);
      this.knownShows.set(key, known ? mergeShow(known, found) : found);
    }
    const id = this.site.videoId();
    const show = (id && [...this.knownShows.values()].reverse().find((s) => showHas(s, id))) || null;
    this.show = show;
    this.episodes.set(this.site.ownControls?.name ?? '', show, id, this.site.title());
    if (!show && id && this.askedShow !== id) {
      this.askedShow = id;
      this.site.requestShow?.();
    }
  }

  private applyStudy(primary: Track | null, key: string, title: string | null = null) {
    this.primary = primary;
    this.appliedStudy = key;
    this.trackKey = '';
    this.secondary = null;
    this.title = title;
    this.offset = 0;
    this.lineIndex = -1;
    this.autoLookedUp = -1;
    this.pendingWord = null;
    // A pending lookup and any card on screen belong to the previous subtitles.
    ++this.lookupSerial;
    this.closeLookup();
    this.lastLookup = null;
    this.panel?.clearLookup();
  }

  private discardOtherFiles(videoId: string | null) {
    // A drop can already be for the next episode before the next frame notices the change.
    if (this.fileRequest && this.fileRequest.videoId !== videoId) this.fileRequest = null;
    if (this.primary?.fromFile && this.primary.fileVideoId !== videoId) this.applyStudy(null, '');
  }

  /**
   * Picks the subtitles to study and the translation from the files the page found for this
   * video: what the track menu chose, if the site has it, else Japanese, and the peek language.
   */
  async loadTracks(asked = false) {
    this.loadShow();
    if (!this.hello) return;
    const request = ++this.trackRequest;
    const id = this.site.videoId();
    this.discardOtherFiles(id);
    const file = this.primary?.fromFile;
    // the background forgets them when the browser puts it to sleep (after half a minute idle), and
    // the site won't download a file it has again: so what this page heard of stays here too
    const fromBackground: FoundTrack[] = await background({ type: 'tracks' }).catch(() => []);
    if (request !== this.trackRequest || id !== this.site.videoId() || !this.hello) return;
    const found = [...this.foundTracks.filter((t) => !fromBackground.some((b) => sameTrack(t, b))), ...fromBackground].slice(-40);
    this.foundTracks = found;
    const mine = found.filter((t) => !id || t.videoId === id);
    // A person's subtitles first, then a translation of the Japanese before automatic captions.
    const pick = (language: string | null) =>
      mine.filter((t) => t.language === language).sort((a, b) =>
        Number(a.captions) - Number(b.captions) || Number(!!b.translated) - Number(!!a.translated))[0];
    const peek = this.peekLanguage;
    // what's missing comes in as tracksChanged, if the site can get it
    const preferred = peek ? pick(peek) : undefined;
    // A machine track loaded by the site may have arrived before the preferred one.
    const needsTranslation = peek && this.choice.translation !== 'none'
      && (!preferred || preferred.fallbackVariant || (!this.choice.translation && preferred.machine));
    if ((!file && !pick('ja')) || needsTranslation) this.requestSubtitles();
    for (const key of [file ? undefined : this.choice.study, this.choice.translation]) {
      if (!key || key === 'none') continue;
      const loaded = mine.find(t => trackKey(t) === key);
      if (!loaded || loaded.fallbackVariant) this.fetchChosen(key);
    }

    const study = file ? undefined : chosenTrack(mine, this.choice.study) ?? pick('ja');
    const translation = this.choice.translation === 'none' ? undefined : chosenTrack(mine, this.choice.translation) ?? preferred;
    const studyKey = file ? 'file' : study ? fileKey(study) : '';
    const key = `${studyKey}|${translation ? fileKey(translation) : ''}`;
    if (key === this.trackKey && this.primary) return;
    // A new translation can arrive while the study track is still being parsed.
    // Only the cues already on screen can be reused.
    const sameStudy = this.appliedStudy === studyKey && !!this.primary;
    this.trackKey = '';

    if (!sameStudy) {
      const primary = study ? { cues: await this.parse(study), label: study.label, fromFile: false, key: trackKey(study) } : null;
      if (request !== this.trackRequest || id !== this.site.videoId()) return;
      this.applyStudy(primary, studyKey);
      // with Japanese to study, it's heard in Japanese, not a machine's dub (YouTube's)
      if (this.primary) this.site.preferOriginalAudio?.();
    }
    const secondary = translation && translation !== study
      ? { cues: await this.parse(translation), label: translation.label, fromFile: false, key: trackKey(translation) }
      : null;
    if (request !== this.trackRequest || id !== this.site.videoId()) return;
    this.trackKey = key;
    this.secondary = secondary;
    if (!this.hello) return;
    if (sameStudy && this.simple) void this.refreshLookup(true);
    this.menu.refresh();
    if (this.primary?.cues.length) {
      // the question for a subtitle file's answered (a dialog, asking for the toolbar button, say, stays)
      this.overlay.closeFileQuestion();
      this.site.hideOwnSubtitles(true);
      if (!file) this.maybeShowTutorial();
    } else if (asked || !this.automatic) {
      this.askForFile();
    }
  }

  /** The first time there are lines: how to work the player, over it, paused until it's done. */
  private async maybeShowTutorial() {
    // (not over an advert: it waits for the video, see stepAside)
    if (this.tutorialAsked || !this.hello || this.interlude) return;
    this.tutorialAsked = true;
    const { tutorialSeen } = await api.storage.local.get('tutorialSeen').catch(() => ({ tutorialSeen: true }));
    if (!this.on || !this.hello) return;
    if (tutorialSeen) return this.needsDictionary();
    this.menu.close();
    this.closeLookup();
    this.site.pause();
    this.tutorial.show({
      keys: this.hello.keys,
      anki: this.hello.anki,
      panel: !!this.panel,
      light: this.overlay.light,
      site: this.site.ownControls?.name ?? null,
      peekLanguage: this.peekLanguage,
    });
  }

  /** The menu can have chosen a translation in a language other than the current peek default. */
  private savedTranslations() {
    return [this.choice.study, this.choice.translation].flatMap(key => key?.includes('+') ? [trackLanguage(key)] : []);
  }

  /** Asks the site for the track the menu chose, which it hasn't downloaded yet. */
  private async fetchChosen(key: string) {
    if (this.fetching.has(key) || !this.site.fetchTrack) return;
    const id = this.site.videoId();
    const list = await this.site.trackList?.(this.savedTranslations());
    if (id !== this.site.videoId() || !this.hello) return;
    this.siteTracks = list ?? this.siteTracks;
    const track = chosenTrack(this.siteTracks?.subtitles ?? [], key);
    if (!track || this.fetching.has(key)) return;
    // A saved +cc choice may already be satisfied by the only translation available.
    if (this.foundTracks.some(t => t.videoId === id && trackKey(t) === trackKey(track) && !t.fallbackVariant)) return;
    this.fetching.add(key);
    this.menu.refresh();
    const ok = await this.site.fetchTrack(track.id);
    this.fetching.delete(key);
    this.menu.refresh();
    if (!ok) this.overlay.notice(tr("{0} didn’t send {1}", this.site.ownControls?.name ?? tr('The site'), track.label), { error: true });
  }

  // ---- the track menu -----------------------------------------------------------------------

  private openTrackMenu(anchor: HTMLElement) {
    this.menu.toggle(anchor, () => this.trackMenuItems());
    if (!this.menu.isOpen) return;
    this.site.trackList?.(this.savedTranslations()).then((list) => {
      if (list) this.siteTracks = list;
      this.menu.refresh();
    });
    this.site.playback?.().then((playback) => {
      this.playback = playback;
      this.menu.refresh();
    });
    this.site.moreSettings?.().then((settings) => {
      this.moreSettings = settings;
      this.menu.refresh();
    });
  }

  /** The rest of the site player's own menu, as it last said. */
  private moreSettings: SiteSetting[] | null = null;

  /** Changes one of those, shown at once, then as the player has it. */
  private chooseSetting(setting: SiteSetting, choice?: string) {
    if (setting.kind === 'switch') setting.on = !setting.on;
    else setting.choices.forEach((c) => (c.selected = c.label === choice));
    this.menu.refresh();
    this.site.chooseSetting?.(setting.label, choice).then(() => {
      if (!this.menu.isOpen) return;
      this.site.moreSettings?.().then((settings) => {
        if (settings && this.menu.isOpen) {
          this.moreSettings = settings;
          this.menu.refresh();
        }
      });
    });
  }

  /** Those, in the site's own words, one fold in: its switches, then its lists, folded in turn. */
  private moreSettingsItems(): MenuItem[] {
    const settings = this.moreSettings ?? [];
    const items: MenuItem[] = [];
    for (const s of settings) if (s.kind === 'switch') items.push({ kind: 'switch', title: s.label, on: s.on, depth: 1, run: () => this.chooseSetting(s) });
    for (const s of settings) {
      if (s.kind !== 'choices') continue;
      const id = `site:${s.label}`;
      const open = this.unfolded.has(id);
      items.push({ kind: 'fold', id, title: s.label, count: s.choices.length, detail: s.choices.find((c) => c.selected)?.label ?? s.value, open, depth: 1, run: () => this.flipFold(id) });
      items.push(...s.choices.map((c): MenuItem => ({ kind: 'choice', title: c.label, selected: c.selected, depth: 2, run: () => this.chooseSetting(s, c.label) })));
    }
    return items;
  }

  /** The site player's own settings, as it last said, where Mizune's menu takes the place of its. */
  private playback: Playback | null = null;

  /** Changes one of the site player's settings, shown at once, then as the player has it. */
  private changePlayback(change: Partial<Pick<Playback, 'rate' | 'quality' | 'autoplay' | 'loop'>>) {
    if (this.playback) this.playback = { ...this.playback, ...change };
    this.site.setPlayback?.(change).then((playback) => {
      if (playback) this.playback = playback;
      this.menu.refresh();
    });
  }

  /**
   * The site player's settings, as its own menu has them (YouTube's): its quality, with the
   * picture; then its speed, playing the next video by itself, and playing this one again.
   */
  private playbackItems(): { picture: MenuItem[]; playback: MenuItem[] } {
    const p = this.playback;
    if (!p) return { picture: [], playback: [] };
    const picture: MenuItem[] = [];
    if (p.qualities.length) {
      const auto = p.quality === 'auto';
      const chosen = p.qualities.find((q) => q.id === p.quality)?.label;
      const open = this.unfolded.has('quality');
      picture.push(
        { kind: 'fold', id: 'quality', title: tr('Quality'), count: p.qualities.length, detail: auto ? (p.playing ? tr("Auto ({0})", p.playing) : tr('Auto')) : chosen, open, run: () => this.flipFold('quality') },
        { kind: 'choice', title: tr('Auto'), selected: auto, folded: true, run: () => this.changePlayback({ quality: 'auto' }) },
        ...p.qualities.map((q): MenuItem => ({ kind: 'choice', title: q.label, selected: q.id === p.quality, folded: true, run: () => this.changePlayback({ quality: q.id }) })),
      );
    }
    const playback: MenuItem[] = [{ kind: 'group', label: tr('Playback') }];
    if (p.rates.length > 1) {
      const rate = (r: number) => (r === 1 ? tr('Normal') : `${r}×`);
      playback.push(
        { kind: 'fold', id: 'speed', title: tr('Speed'), count: p.rates.length, detail: rate(p.rate), open: this.unfolded.has('speed'), run: () => this.flipFold('speed') },
        ...p.rates.map((r): MenuItem => ({ kind: 'choice', title: rate(r), selected: r === p.rate, folded: true, run: () => this.changePlayback({ rate: r }) })),
      );
    }
    // the rest of the player's settings, folded away, there being so many
    const more: MenuItem[] = [
      { kind: 'switch', title: tr('Autoplay'), on: p.autoplay, depth: 1, run: (on) => this.changePlayback({ autoplay: on }) },
      { kind: 'switch', title: tr('Loop'), on: p.loop, depth: 1, run: (on) => this.changePlayback({ loop: on }) },
      ...this.moreSettingsItems(),
    ];
    const id = 'site';
    const count = more.filter((item) => 'depth' in item && item.depth === 1).length;
    playback.push({ kind: 'fold', id, title: tr("More from {0}", this.site.ownControls?.name ?? tr('the player')), count, open: this.unfolded.has(id), run: () => this.flipFold(id) }, ...more);
    return { picture, playback };
  }

  private flipFold(group: string) {
    if (this.unfolded.has(group)) this.unfolded.delete(group);
    else this.unfolded.add(group);
  }

  /**
   * As the app's TrackMenu: the picture, the audio, the subtitles to study and the translation.
   * Choosing keeps it up, so the change shows behind it and another can follow.
   */
  private trackMenuItems(): MenuItem[] {
    // and the way to the rest of Mizune's settings, which the toolbar's button no longer has
    return [
      ...this.warning.items,
      ...this.trackItems(),
      { kind: 'group', label: 'Mizune' },
      { kind: 'action', title: tr('Settings'), run: () => void background({ type: 'openOptions' }).catch(() => {}) },
    ];
  }

  private trackItems(): MenuItem[] {
    const items: MenuItem[] = [
      { kind: 'group', label: tr('Picture'), note: this.hello?.keys.FillFit?.[0] ?? 'Z' },
      {
        kind: 'toggles',
        toggles: [
          { title: tr('Fill'), icon: ICONS.fill(), tip: tr('Fill the area, cropping the edges, or show the whole picture'), on: this.fill, run: (on) => this.setFill(on, true) },
          // only where the video's beside the panel
          ...(this.panel ? [{ title: tr('Frame'), icon: ICONS.frame(), tip: tr('The video and panel as cards, with rounded corners and a gap'), on: this.rounded, run: (on: boolean) => this.setRounded(on, true) }] : []),
        ],
      },
    ];
    const playback = this.playbackItems();
    items.push(...playback.picture, ...playback.playback);
    const audio = this.siteTracks?.audio ?? [];
    if (audio.length) {
      items.push({ kind: 'group', label: tr('Audio') });
      const choices = audio.map((track) => ({
        key: track.language ?? '',
        choice: {
          kind: 'choice', title: track.dubbed ? `${track.label} (${tr('auto-dubbed')})` : track.label, selected: track.selected,
          run: () => {
            audio.forEach((t) => (t.selected = t === track));
            this.site.setAudio?.(track.id);
          },
        } as MenuItem,
      }));
      // Japanese first; the dubs folded away
      this.foldedList(items, 'audio', choices, (language) => language === 'ja');
    }
    // the site's own list where it gives one, else the files found so far
    const id = this.site.videoId();
    const tracks = new Map<string, string>();
    // (made by machine: YouTube's automatic captions, and its translations)
    const machine = new Set<string>();
    for (const t of this.siteTracks?.subtitles ?? []) {
      if (!tracks.has(trackKey(t))) tracks.set(trackKey(t), t.translated ? `${t.label} (${tr('auto-translated')})` : t.label);
      if (t.machine) machine.add(trackKey(t));
    }
    if (!tracks.size) {
      this.foundTracks.filter((t) => !id || t.videoId === id).forEach((t) => {
        tracks.set(trackKey(t), t.translated ? `${t.label} (${tr('auto-translated')})` : t.label);
        if (t.machine) machine.add(trackKey(t));
      });
    }
    if (this.primary?.fromFile) tracks.set('file', this.primary.label);
    if (!tracks.size) return items;
    const detail = (key: string) => (this.fetching.has(key) ? tr('Getting it…') : undefined);
    const peek = this.peekLanguage;

    items.push({ kind: 'group', label: tr('Subtitles to study') });
    const study = [...tracks].map(([key, label]) => {
      const selected = key === 'file' ? !!this.primary?.fromFile : !this.primary?.fromFile && this.primary?.key === key;
      return { key, choice: { kind: 'choice', title: label, detail: detail(key), selected, run: () => key !== 'file' && this.chooseTracks({ study: key }) } as MenuItem };
    });
    // Japanese (and a file of its own) first, a person's; the rest folded away, the machine's with them
    this.foldedList(items, 'study', study, (key) => key === 'file' || (trackLanguage(key) === 'ja' && !machine.has(key)), machine);

    items.push({ kind: 'group', label: tr('Translation'), note: tr('Hold to peek') });
    items.push({ kind: 'choice', title: tr('None'), selected: !this.secondary, run: () => this.chooseTracks({ translation: 'none' }) });
    const translations = [...tracks].filter(([key]) => key !== 'file' && key !== this.primary?.key).map(([key, label]) => ({
      key, choice: { kind: 'choice', title: label, detail: detail(key), selected: this.secondary?.key === key, run: () => this.chooseTracks({ translation: key }) } as MenuItem,
    }));
    // the peek language first, then Japanese (its captions, say); the rest folded away
    const first = (key: string) => (peek != null && trackLanguage(key) === peek ? 0 : trackLanguage(key) === 'ja' ? 1 : 2);
    translations.sort((a, b) => first(a.key) - first(b.key));
    this.foldedList(items, 'translation', translations, (key) => first(key) < 2 && !machine.has(key), machine);
    return items;
  }

  /** Which of the track menu's folds are open, by the group they're in. */
  private unfolded = new Set<string>();

  /**
   * [list]'s choices into [items]: those [shown] says, then the rest under Other languages, folded
   * away unless it's been opened or one of them is chosen. With only a few others, they're all shown,
   * unless they're [machine] made, which are always folded away (as Other subtitles, then).
   */
  private foldedList(items: MenuItem[], group: string, list: { key: string; choice: MenuItem }[], shown: (key: string) => boolean, machine = new Set<string>()) {
    const main = list.filter((t) => shown(t.key));
    const rest = list.filter((t) => !shown(t.key));
    const made = rest.some((t) => machine.has(t.key));
    if ((rest.length <= 2 && !made) || !main.length) {
      items.push(...list.map((t) => t.choice));
      return;
    }
    items.push(...main.map((t) => t.choice));
    const chosen = rest.some((t) => t.choice.kind === 'choice' && t.choice.selected);
    const open = chosen || this.unfolded.has(group);
    items.push({
      kind: 'fold', id: group, title: made ? tr('Other subtitles') : tr('Other languages'), count: rest.length, open,
      run: () => this.flipFold(group),
    });
    // there while it's folded too, so it can slide open
    items.push(...rest.map((t) => ({ ...t.choice, folded: true }) as MenuItem));
  }

  /** The files found for this tab, as the track menu lists them where the site gives no list. */
  private foundTracks: FoundTrack[] = [];

  private chooseTracks(change: { study?: string; translation?: string }) {
    this.choice = { ...this.choice, ...change };
    this.saveView({ tracks: this.choice });
    if (change.study) {
      this.fileRequest = null;
      if (this.primary?.fromFile) this.applyStudy(null, '');
    }
    this.trackKey = '';
    return this.loadTracks();
  }

  private async parse(track: FoundTrack): Promise<Cue[]> {
    const key = fileKey(track);
    const known = this.parsed.get(key);
    if (known) return known;
    let text = track.text;
    if (!text && track.urls?.length) {
      for (const url of track.urls) {
        text = await background({ type: 'fetchText', url }).catch(() => '');
        if (typeof text === 'string' && text) break;
      }
    }
    if (!text) return [];
    const data = toBase64(new TextEncoder().encode(text));
    const reply = await host({ type: 'subtitles', name: track.name, data });
    const cues: Cue[] = reply?.type === 'subtitles' ? reply.cues : [];
    this.parsed.set(key, cues);
    return cues;
  }

  private askForFile() {
    if (this.dismissedPrompt) return;
    const where = tr(this.site.kind === 'other' ? 'this page' : 'this video');
    this.overlay.prompt(
      tr('Choose the Japanese subtitles'),
      tr("Mizune didn’t find Japanese subtitles for {0}. Drop a subtitle file on the page (SRT, ASS, WebVTT or TTML), or choose one. N and M shift it earlier or later.", where),
      [{ label: tr('Not now'), run: () => { this.dismissedPrompt = true; this.overlay.closePrompt(); } }],
      true,
    );
  }

  private async useFile(file: File) {
    if (!this.hello) return;
    const fileVideoId = this.site.videoId();
    const request = this.fileRequest = { videoId: fileVideoId };
    const stale = () => request !== this.fileRequest || !this.hello || fileVideoId !== this.site.videoId();
    const data = await blobBase64(file);
    if (stale()) return;
    const reply = await host({ type: 'subtitles', name: file.name, data });
    if (stale()) return;
    this.fileRequest = null;
    if (reply?.type !== 'subtitles') {
      const empty = reply?.problem === 'noSubtitleLines' || reply?.message === `There are no lines in ${file.name} that Mizune can read`;
      return this.overlay.notice(empty ? tr('There are no lines in {0} that Mizune can read', file.name)
        : reply?.message ?? tr("Mizune couldn’t read {0}", file.name), { error: true });
    }
    ++this.trackRequest;
    const title = file.name.replace(/\.[^.]+$/, '').replace(/\.(ja|jp|jpn)$/i, '');
    this.applyStudy({ cues: reply.cues, label: file.name, fromFile: true, fileVideoId }, 'file', title);
    this.overlay.closeFileQuestion();
    this.site.hideOwnSubtitles(true);
    this.needsDictionary();
    this.overlay.notice(tr("{0} lines from {1}", reply.cues.length, file.name));
    if (this.automatic) await this.loadTracks();
  }

  private onDrag(event: DragEvent) {
    const files = [...(event.dataTransfer?.items ?? [])].some((i) => i.kind === 'file');
    if (!files) return;
    event.preventDefault();
    this.overlay.showDrop(event.type === 'dragover');
  }

  private onDrop(event: DragEvent) {
    const file = [...(event.dataTransfer?.files ?? [])].find((f) => SUBTITLE_FILE.test(f.name));
    this.overlay.showDrop(false);
    if (!file) return;
    event.preventDefault();
    event.stopPropagation();
    this.useFile(file);
  }

  // ---- the line, every frame ----------------------------------------------------------------

  private tick() {
    // off the video's page (Netflix's own back, say): off until the next one
    if (!this.site.watching()) return this.leave();
    this.frame = requestAnimationFrame(() => this.tick());
    if (this.stepAside()) return;
    this.site.settle?.(true);
    const video = this.site.video();
    // the site's player, where Mizune's takes its box in the page rather than the window
    const stage = this.site.stage?.() ?? null;
    this.panel?.setStage(stage);
    if (this.tutorial.isOpen) this.tutorial.place();
    this.placePanel(!!video?.isConnected);
    if (!video || !video.isConnected) {
      this.updateControls(null);
      this.overlay.card(null);
      return this.overlay.hideLine();
    }
    // what it plays kept as it plays, where the page lets it be read, for cards' lines
    this.keepVideo(video);
    if (this.keptVideo) this.timeline.sample(video);
    // the tutorial's paused until it's done, even if the site starts playing by itself
    if (this.tutorial.isOpen && !video.paused) this.site.pause();
    if (!video.paused) this.stoppedAtLine = false;
    // the site's own controls have the picture as the site has it
    this.site.fill(this.fill);
    // and its own subtitles are hidden while Mizune has lines to show (turned off and on again too)
    this.site.hideOwnSubtitles(!!this.primary?.cues.length);
    this.overlay.attach();
    // with the panel beside it, the video has the window less the panel, which follows the panel as
    // it slides, where the site only catches up with its video after; with rounded corners, as in
    // the app, it's a card in that, stood in from the edges
    const gap = this.rounded ? CARD_GAP : 0;
    // (on whole pixels, as the site holds the picture: see placeVideo)
    const box = stage ?? new DOMRect(0, 0, innerWidth, innerHeight);
    const area = this.panel ? new DOMRect(box.left + gap, box.top + gap, Math.round(box.width - this.panel.width - 2 * gap), box.height - 2 * gap) : null;
    // in the card being made, while its line's taken
    const held = this.heldPlace();
    if (held) {
      this.site.placeVideo?.(held, this.panelOut, true);
      this.hold?.making.follow(held);
    } else {
      this.site.placeVideo?.(area, this.panelOut);
      this.videoBox = area ?? video.getBoundingClientRect();
    }
    this.overlay.place(this.videoBox ?? area ?? video.getBoundingClientRect());
    this.overlay.card(this.rounded ? area : null, stage);
    this.updateControls(video);
    // the next episode plays in the same page
    const videoId = this.site.videoId();
    // (the site can name the next video a moment after it's on)
    this.episodes?.set(this.site.ownControls?.name ?? '', this.show, videoId, this.site.title());
    if (videoId !== this.shownVideoId) {
      const was = this.shownVideoId;
      this.shownVideoId = videoId;
      this.discardOtherFiles(videoId);
      if (was && videoId) {
        this.checkJapanese(videoId);
        void this.refreshDeck(true);
      }
      if (this.primary || (was && videoId)) this.loadTracks();
    }
    const cues = this.primary?.cues;
    if (!cues?.length || !this.hello) {
      if (this.panelOut) this.drawPanel();
      return this.overlay.hideLine();
    }

    const time = video.currentTime - this.offset;
    const index = indexAt(cues, time);
    const active = index >= 0 && time < cues[index].end;
    if (index !== this.lineIndex) this.pinned = false;
    this.lineIndex = index;
    this.lineActive = active;
    // on from a line's last word, over the video: the next line's first word, once it's there
    const carried = this.pendingWord;
    if (carried && !this.panelOut && carried.line === index) {
      this.pendingWord = null;
      this.pinned = true;
      void this.lookUp(carried.index, undefined, false);
    }
    // as the app: each line to the clipboard as it starts, for other tools
    if (active && index !== this.copiedLine && this.hello.copyLines) {
      this.copiedLine = index;
      copyText(cues[index].text);
    }

    const stopHere = (this.autoPause && !this.keepPlaying) || index === this.stopAfterLine;
    // (not while a card has the video, taking or playing its line: that's not watching, and a
    // stop then would pause the card's line and count as the stop of a line that's still to come)
    if (stopHere && index >= 0 && index !== this.autoPausedLine && !video.paused && !this.busy && !this.shownCard && !this.hold) {
      const cue = cues[index];
      if (time >= cue.end - END_MARGIN && time < cue.end + 1.0) {
        this.autoPausedLine = index;
        this.stopAfterLine = -1;
        this.stoppedAtLine = true;
        this.site.pause();
      }
    }

    const cue = cues[index];
    // with the panel out, the line is in it rather than over the video
    if (this.panelOut) {
      this.drawPanel();
      return this.overlay.hideLine();
    }
    const shown = cue && !this.lineHidden && (active || video.paused || this.lookup);
    if (!shown) return this.overlay.hideLine();
    const highlight = this.lookup?.lineIndex === index && this.lookup.result && this.lookup.result.matchLength > 0
      ? [this.lookup.start, this.lookup.start + (this.lookup.length ?? this.lookup.result.matchLength)] as [number, number]
      : null;
    const peek = this.peeking ? this.translationFor(cue) ?? { none: this.noTranslation } : undefined;
    this.overlay.showLine(cue.text, this.lineSize(video), highlight, peek);
  }

  /** The site's playing something else in its player (an advert): its own controls are for that. */
  private interlude = false;

  /**
   * While the site's player plays something else (an advert), Mizune steps aside, the site's
   * controls back for it, and comes back after. Whether it's aside now.
   */
  private stepAside(): boolean {
    const aside = !!this.site.interlude?.();
    if (aside === this.interlude) return aside;
    this.interlude = aside;
    this.site.ownControls?.hide(!aside);
    if (aside) {
      this.menu.close();
      this.episodes?.close();
      this.closeLookup();
      this.overlay.detach();
      this.site.ownControls?.hideCursor(false);
      this.site.placeVideo?.(null);
      this.panel?.show(false, false);
    }
    // back from it, the next frame puts it all back
    else if (this.primary?.cues.length) this.maybeShowTutorial();
    return aside;
  }

  /**
   * On to another video in the same page (YouTube's autoplay, say) without Japanese captions,
   * Mizune goes, as it would never have come up there; and comes back by itself where there's Japanese.
   */
  private async checkJapanese(videoId: string) {
    if (!this.site.japanese || this.primary?.fromFile) return;
    for (let tries = 0; tries < 120 && this.on && this.site.videoId() === videoId; tries++) {
      const japanese = await this.site.japanese();
      if (!this.on || this.site.videoId() !== videoId) return;
      if (japanese === true) return;
      if (japanese === false) return this.leave();
      await new Promise((r) => setTimeout(r, 1000));
    }
  }

  /** The app's size, a little bigger in full screen and smaller in a small player. */
  private lineSize(video: HTMLVideoElement) {
    const base = this.hello?.lineSize ?? 30;
    return Math.round(base * Math.max(0.7, Math.min(1.6, video.getBoundingClientRect().height / 720)));
  }

  // ---- the study panel ----------------------------------------------------------------------

  /**
   * Whether the study panel is out: on a site with room for it, unless it's been put away.
   */
  private get panelOut() {
    return !!this.panel && this.on && !!this.hello && !this.panelHidden && !this.interlude;
  }

  /** Shows the panel or puts it away, and has the site's player make room for it. */
  private placePanel(video: boolean) {
    if (!this.panel) return;
    const out = this.panelOut && video;
    // it's there from the start, if it's out then; after (put away to start with, too), it slides
    if (out !== this.panel.shown) this.panel.show(out, this.panelPlaced);
    if (video && this.on && this.hello) this.panelPlaced = true;
    this.panel.step();
    this.site.makeRoom?.(this.panel.width);
  }

  private drawPanel() {
    const panel = this.panel!;
    panel.setOffset(this.offset);
    panel.setFooter(this.lineStop, this.hello?.keys ?? {});
    const cue = this.primary?.cues[this.lineIndex];
    const highlight = cue && this.lookup?.lineIndex === this.lineIndex && this.lookup.result && this.lookup.result.matchLength > 0
      ? [this.lookup.start, this.lookup.start + (this.lookup.length ?? this.lookup.result.matchLength)] as [number, number]
      : null;
    const status = this.primary?.cues.length ? null : this.primary ? tr('No lines in these subtitles.') : tr('Looking for Japanese subtitles…');
    panel.setLine({
      text: cue?.text ?? null,
      status,
      active: this.lineActive,
      highlight,
      peeking: this.peeking || this.holding,
      translation: cue ? this.translationFor(cue) : null,
      noTranslation: this.noTranslation,
      size: this.hello?.lineSize ?? 30,
    });
    // simple lookup: the lines around the one playing, its word on a card among them
    panel.setSimple(this.simple, this.panelPlaced);
    if (this.simple) this.drawTranscript(status);
    // a line clicked in the transcript: the word clicked in it, once it's playing
    const pending = this.pendingWord;
    if (pending) {
      if (pending.line !== this.lineIndex) return;
      this.pendingWord = null;
      this.autoLookedUp = this.lineIndex;
      void this.lookUp(pending.index, undefined, false);
      return;
    }
    // Every line comes with a word looked up unless the user already picked one.
    if (cue && this.lineIndex !== this.autoLookedUp && !this.busy) {
      this.autoLookedUp = this.lineIndex;
      if (this.lookup?.lineIndex !== this.lineIndex || this.lookup.text !== cue.text) this.lookUpLine(this.lineIndex, cue.text);
    }
  }

  private async lookUpLine(lineIndex: number, text: string) {
    if (!this.hello) return;
    if (this.hello.dictionaries === 0) return this.panel?.showLookup(this.hello.local ? 'noLocalDictionaries' : 'noDictionaries', () => false, false, false);
    const serial = ++this.lookupSerial;
    const revision = this.deckRevision;
    const reply = await this.lineWord(lineIndex, text);
    if (serial === this.lookupSerial && this.on && revision !== this.deckRevision) {
      await this.lookUpLine(lineIndex, text);
      return;
    }
    if (serial !== this.lookupSerial || !this.on || reply?.type !== 'lookup') return;
    this.lookup = { lineIndex, text, start: reply.start, result: reply, automatic: true };
    this.lastLookup = this.lookup;
    this.renderLookup();
    // simple lookup: the next line's word, ahead, so the card has it as the video gets there
    const next = this.primary?.cues[lineIndex + 1];
    if (this.simple && next?.text) void this.lineWord(lineIndex + 1, next.text);
  }

  /** Line [lineIndex]'s word, as the panel looks one up for each line; with simple lookup, kept for when it's wanted again. */
  private async lineWord(lineIndex: number, text: string): Promise<LookupResult | null> {
    const simple = this.simpleAsk(lineIndex);
    const key = simple ? `${text}\u0000${simple.translation}` : null;
    const kept = key ? this.ahead.get(key) : undefined;
    if (kept) return kept;
    const revision = this.deckRevision;
    let reply = await host({ type: 'lookupLine', text, frequency: this.hello?.vocabulary?.frequency, ...simple });
    // an app from before lookupLine: its first character
    if (reply?.type !== 'lookup') reply = await host({ type: 'lookup', text, start: 0, ...simple });
    if (reply?.type !== 'lookup') return null;
    if (key && revision === this.deckRevision) {
      this.ahead.set(key, reply);
      if (this.ahead.size > AHEAD_KEPT) this.ahead.delete(this.ahead.keys().next().value!);
    }
    return reply;
  }

  /** With simple lookup on, what a lookup in line [lineIndex] asks for: its word's meaning in the line's translation. */
  private simpleAsk(lineIndex: number): { simple: true; translation: string } | Record<string, never> {
    const cue = this.primary?.cues[lineIndex];
    const en = this.secondary?.key?.split('+')[0] === 'en';
    return this.simple && cue ? { simple: true, translation: en ? this.translationFor(cue) ?? '' : '' } : {};
  }

  /** Simple lookup: shorter entries, and the panel shows the lines around the one playing. */
  private get simple() {
    return !!this.hello?.simpleLookup;
  }

  /** The transcript, around the line playing. */
  private drawTranscript(status: string | null) {
    const cues = this.primary?.cues;
    this.panel!.transcript.update({
      lines: cues ? this.cueTexts(cues) : null,
      status,
      wanted: Math.max(0, this.lineIndex),
      active: this.lineActive,
      peeking: this.peeking || this.holding,
      translation: (line) => {
        const cue = cues?.[line];
        return cue ? this.translationFor(cue) : null;
      },
      noTranslation: this.noTranslation,
      size: this.hello?.lineSize ?? 30,
      lookup: (line) => this.cardLookupFor(line),
      save: (entry) => this.saveState(entry, this.lookup?.text ?? ''),
    });
  }

  private cueTextsOf: { cues: Cue[]; texts: string[] } | null = null;

  private cueTexts(cues: Cue[]): string[] {
    if (this.cueTextsOf?.cues !== cues) this.cueTextsOf = { cues, texts: cues.map((c) => c.text) };
    return this.cueTextsOf.texts;
  }

  /** Line [line]'s word for the transcript's card, once it's been looked up; the same object while it's the same. */
  private cardLookupFor(line: number): CardLookup | null {
    if (this.hello?.dictionaries === 0) {
      if (this.cardLookup?.from !== 'none') {
        this.cardLookup = { from: 'none', card: { start: 0, length: 0, result: this.hello.local ? 'noLocalDictionaries' : 'noDictionaries', open: false } };
      }
      return this.cardLookup.card;
    }
    const lookup = this.lookup;
    if (!lookup?.result || lookup.lineIndex !== line || this.primary?.cues[line]?.text !== lookup.text) return null;
    if (this.cardLookup?.from !== lookup) {
      this.cardLookup = { from: lookup, card: { start: lookup.start, length: lookup.length ?? 0, result: lookup.result, open: !!lookup.clicked } };
    }
    return this.cardLookup.card;
  }

  /** Save word for [entry], in [sentence], with cards on. */
  private saveState(entry: Entry, sentence: string): SaveWordState | null {
    if (!this.hello?.anki) return null;
    return {
      added: this.notes.has(noteKey(entry, sentence)),
      enabled: !this.busy,
      key: this.hello.keys.AddCard?.[0] ?? null,
      add: () => this.addCard(entry),
      remove: () => this.removeCard(entry),
    };
  }

  /** A line clicked in the transcript plays from it, with the word clicked looked up there, or else its own. */
  private playFrom(line: number, index: number | null) {
    if (!this.primary?.cues[line]) return;
    this.pendingWord = index == null ? null : { line, index };
    void this.playLine(line, this.lineStop === 'every');
  }

  /** Simple lookup's switch: the full lookup, or back, here and wherever the setting's kept. */
  private async toggleSimple() {
    if (!this.hello) return;
    const on = !this.simple;
    this.hello.simpleLookup = on;
    // what's up is looked up again, for the other's way of showing it
    this.ahead.clear();
    const shown = this.lookup;
    if (shown?.result && on) {
      const reply = await host({ type: 'lookup', text: shown.text, start: shown.start, ...(shown.length ? { length: shown.length } : {}), ...this.simpleAsk(shown.lineIndex) });
      if (reply?.type === 'lookup' && this.lookup === shown) this.lookup = { ...shown, result: reply };
    }
    this.renderLookup();
    if (this.panelOut) this.drawPanel();
    if (this.hello.local) await saveSettings({ simpleLookup: on });
    else await host({ type: 'updateSettings', settings: { simpleLookup: on } }).catch(() => null);
    background({ type: 'settingsChanged' }).catch(() => {});
  }

  private togglePanel() {
    if (!this.panel) return;
    this.panelHidden = !this.panelHidden;
    this.menu.close();
    this.saveView({ panelHidden: this.panelHidden });
    // what was looked up stays where it was looked up
    this.closeLookup();
    this.panel.clearLookup();
    this.autoLookedUp = -1;
  }

  /** How the player's laid out, kept for every video: the panel, its width, and the picture filling the area. */
  private saveView(change: { panelHidden?: boolean; panelFraction?: number; fill?: boolean; rounded?: boolean; tracks?: { study?: string; translation?: string } }) {
    api.storage.local.get('view').then(({ view }: any) =>
      api.storage.local.set({ view: { ...view, ...change } }),
    ).catch(() => {});
  }

  /** As the app's Rounded corners: the video and panel as cards with a gap, or flat beside each other. */
  private setRounded(on: boolean, save = false) {
    this.rounded = on;
    this.panel?.setRounded(on);
    if (save) this.saveView({ rounded: on });
  }

  /** As the app's Z: the picture fills the area, cropped (pan and scan), or fits whole in it. */
  private setFill(on: boolean, quietly = false) {
    if (on === this.fill) return;
    this.fill = on;
    this.saveView({ fill: on });
    if (!quietly) this.overlay.notice(on ? tr('Filling the area') : tr('The whole picture'));
  }

  /** What peeking says with no translation to show, as the app's line does. */
  private get noTranslation() {
    if (this.secondary) return tr('Nothing here in your peek language.');
    return this.peekLanguage ? tr('No subtitles in your peek language. Pick a translation track under ⚙.') : tr(PEEK_OFF);
  }

  private translationFor(cue: Cue): string | null {
    const lines = this.secondary?.cues.filter((c) => c.start < cue.end - 0.1 && c.end > cue.start + 0.1) ?? [];
    return lines.map((c) => c.text).join('\n') || null;
  }

  // ---- Mizune's controls ----------------------------------------------------------------------

  private updateControls(video: HTMLVideoElement | null) {
    if (!this.controls) return;
    const allowed = !!video && !!this.hello;
    this.controls.update({
      paused: video?.paused ?? true,
      position: video?.currentTime ?? 0,
      // HAVE_FUTURE_DATA: enough to go on with
      loading: !!video && (video.seeking || (!video.paused && video.readyState < 3)),
      duration: this.site.duration(),
      volume: video?.volume ?? 1,
      muted: video?.muted ?? false,
      lines: !!this.primary?.cues.length,
      stop: this.lineStop,
      fullscreen: !!document.fullscreenElement,
      panel: this.panelOut,
      stoppedAtLine: this.stoppedAtLine,
      keys: this.hello?.keys ?? {},
      previews: previews.get(this.site.videoId() ?? '') ?? null,
    }, allowed);
    this.overlay.raiseLine(this.controls.visible);
    // the site shows the pointer whenever its player is busy (a seek, say); the app hides it (but
    // not while a card's up, to be read and closed)
    const hideCursor = allowed && this.controls.cursorHidden && !this.shownCard;
    this.site.ownControls?.hideCursor(hideCursor);
    this.overlay.hideCursor(hideCursor);
  }

  /** Whether playback will stop at a line's end, as the app's stop button shows it. */
  private get lineStop(): LineStop {
    if (this.autoPause) return this.keepPlaying ? 'held' : 'every';
    return this.stopAfterLine >= 0 ? 'this' : 'none';
  }

  private setAutoPause(on: boolean) {
    this.autoPause = on;
    this.keepPlaying = false;
    // turned off, it doesn't stop even once
    if (!on) this.stopAfterLine = -1;
    this.autoPausedLine = on && !this.lineActive ? this.lineIndex : -1;
    this.overlay.notice(on ? tr('Stopping at the end of every line') : tr('Playing on through the lines'));
  }

  private toggleFullscreen() {
    if (this.site.toggleFullscreen) return this.site.toggleFullscreen();
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
    else this.site.fullscreenTarget()?.requestFullscreen().catch(() => {});
  }

  /** Where the pointer is over the video, for when the controls come up. */
  private onPointerMove(event: PointerEvent) {
    const video = this.site.video();
    if (!this.controls || !video) return;
    const r = video.getBoundingClientRect();
    const x = (event.clientX - r.left) / r.width, y = (event.clientY - r.top) / r.height;
    if (x < 0 || x > 1 || y < 0 || y > 1) this.controls.pointerGone();
    else this.controls.pointer(x, y);
  }

  /** As the app: ⌘ or Ctrl and scroll over the video, up to fill the area and down for the whole picture. */
  private onWheel(event: WheelEvent) {
    if (!(event.metaKey || event.ctrlKey) || !event.deltaY || !this.hello) return;
    const r = this.site.video()?.getBoundingClientRect();
    if (!r || event.clientX < r.left || event.clientX > r.right || event.clientY < r.top || event.clientY > r.bottom) return;
    event.preventDefault();
    event.stopPropagation();
    this.setFill(event.deltaY < 0);
  }

  /** The pointer left the page, past an edge of the video. */
  private onPointerOut(event: PointerEvent) {
    if (!event.relatedTarget) this.controls?.pointerGone();
  }

  // ---- moving between lines (as PlayerSession.kt) -------------------------------------------

  private async playLine(index: number, stopAtEnd: boolean) {
    const cue = this.primary?.cues[index];
    if (!cue) return;
    this.autoPausedLine = -1;
    this.stopAfterLine = stopAtEnd ? index : -1;
    this.keepPlaying = !stopAtEnd;
    await this.site.seek(cue.start + this.offset);
    await this.site.play();
  }

  private replayLine(stopAtEnd: boolean) {
    this.playLine(this.lineIndex >= 0 ? this.lineIndex : 0, stopAtEnd);
  }

  private previousLine(stopAtEnd: boolean) {
    const video = this.site.video();
    const cue = this.primary?.cues[this.lineIndex];
    let target: number;
    if (video?.paused && cue && video.currentTime - this.offset > cue.start + REPLAY_MARGIN) target = this.lineIndex;
    else if (this.lineIndex >= 0 && !this.lineActive) target = this.lineIndex;
    else target = this.lineIndex - 1;
    this.playLine(Math.max(0, target), stopAtEnd);
  }

  private nextLine(stopAtEnd: boolean) {
    const cues = this.primary?.cues;
    if (!cues) return;
    if (this.site.video()?.paused) {
      // the first press only carries on, so the rest of the line isn't skipped
      const ahead = this.lineActive ? this.lineIndex : this.lineIndex + 1;
      this.stopAfterLine = stopAtEnd ? ahead : -1;
      this.keepPlaying = !stopAtEnd;
      this.site.play();
      return;
    }
    this.playLine(Math.min(this.lineIndex + 1, cues.length - 1), stopAtEnd);
  }

  private shiftOffset(delta: number) {
    this.offset = Math.round((this.offset + delta) * 10) / 10;
    const said = this.offset === 0 ? tr('Subtitles on time') : tr("Subtitles {0} s {1}", Math.abs(this.offset).toFixed(1), tr(this.offset < 0 ? 'earlier' : 'later'));
    this.overlay.notice(said);
  }

  // ---- keys ---------------------------------------------------------------------------------

  private onKeyDown(event: KeyboardEvent) {
    if (this.shownCard && this.cardKey(this.shownCard, event)) return;
    if (this.tutorial.isOpen) return this.tutorial.key(event);
    if (!this.hello || isTyping(event)) return;
    if (event.code === 'Escape' && this.menu.isOpen) {
      this.menu.close();
      return this.swallow(event);
    }
    if (event.code === 'Escape' && this.episodes?.isOpen) {
      this.episodes.close();
      return this.swallow(event);
    }
    if (event.code === 'Escape' && this.lookup && !this.panelOut) {
      this.closeLookup();
      return this.swallow(event);
    }
    const action = actionFor(event, this.hello.keys);
    if (!action) return;
    if (action === 'SeekBack' || action === 'SeekForward') {
      const video = this.site.video();
      if (video) this.site.seek(Math.max(0, video.currentTime + (action === 'SeekBack' ? -5 : 5)));
      return this.swallow(event);
    }
    if (action === 'FillFit') {
      if (!event.repeat) this.setFill(!this.fill);
      return this.swallow(event);
    }
    if (action === 'Peek') {
      if (!event.repeat) {
        this.peeking = true;
        this.peekCode = event.code;
      }
      return this.swallow(event);
    }
    // without lines, the site keeps its keys (Netflix's arrows seek)
    if (!this.primary?.cues.length) return;
    if (event.repeat && action !== 'SubtitlesEarlier' && action !== 'SubtitlesLater') return this.swallow(event);
    // a key moving to a line closes a word's lookup over the video, leaving playback to the key:
    // the line may not change at once (↓ while paused carries on first)
    if (LINE_ACTIONS.has(action) && this.overlay.lookupOpen) {
      this.pausedForLookup = false;
      this.closeLookup();
    }
    switch (action) {
      // as the panel's buttons: stopping as the stop button shows, so a hold by H or L stays
      case 'PreviousLineAsSet': this.previousLine(this.lineStop === 'every'); break;
      case 'NextLineAsSet': this.nextLine(this.lineStop === 'every'); break;
      case 'PreviousLine': this.previousLine(false); break;
      case 'NextLine': this.nextLine(false); break;
      case 'PreviousLineStop': this.previousLine(true); break;
      case 'NextLineStop': this.nextLine(true); break;
      case 'ReplayLine': this.replayLine(true); break;
      case 'PreviousWord': void this.stepWord(false); break;
      case 'NextWord': void this.stepWord(true); break;
      case 'SubtitlesEarlier': this.shiftOffset(-0.1); break;
      case 'SubtitlesLater': this.shiftOffset(0.1); break;
      case 'StopEveryLine':
        // as the button does: held off by H or L, stopping comes back on
        this.setAutoPause(this.lineStop !== 'every');
        break;
      case 'Panel':
        if (this.panel) {
          this.togglePanel();
          break;
        }
        this.lineHidden = !this.lineHidden;
        if (this.lineHidden) this.closeLookup();
        this.overlay.notice(this.lineHidden ? tr('Line hidden') : tr('Line shown'));
        break;
      case 'AddCard': {
        const shown = (this.lookup ?? this.lastLookup)?.result;
        // simple lookup's word, which may not be the first entry
        const entry = shown && this.simple ? plainOf(shown)?.entry : shown?.entries[0];
        if (entry) this.addCard(entry, this.lookup ?? this.lastLookup!);
        else this.overlay.notice(tr('Look a word up first, then add it'));
        break;
      }
      default:
        return;
    }
    this.swallow(event);
  }

  /**
   * A key while a card's being made, which the video in it doesn't get: once it's in, the play key
   * (or Return) carries on watching, Esc closes it, and Mizune's own keys close it and then do as
   * they do. Whether the key was the card's; the site's other keys aren't.
   */
  private cardKey(card: Making, event: KeyboardEvent): boolean {
    if (!this.hello || isTyping(event)) return false;
    const action = actionFor(event, this.hello.keys);
    const play = event.code === 'Space' || event.code === 'Enter' || event.code === 'NumpadEnter';
    if (!play && event.code !== 'Escape' && !action) return false;
    this.swallow(event);
    // (while its line plays, they wait; and it's in already, so adding it again does nothing)
    if (!card.waiting || event.repeat || action === 'Peek' || action === 'AddCard') return true;
    card.finish(play ? 'continue' : 'close');
    // the line, the seek or the setting asked for, once the video's back where it was
    if (action) card.whenGone(() => this.onKeyDown(event));
    return true;
  }

  private onKeyUp(event: KeyboardEvent) {
    if (this.tutorial.isOpen) return this.tutorial.key(event);
    if (!this.hello) return;
    if (actionFor(event, this.hello.keys) === 'Peek' || (this.peeking && event.code === this.peekCode)) {
      this.peeking = false;
      this.swallow(event);
    }
  }

  /**
   * No pointer where a recording of the tab would have it: over the card being made, where its
   * picture's taken; without one, over the page.
   */
  private hidePointer(hide: boolean) {
    if (this.shownCard) this.shownCard.hidePointer(hide);
    else this.overlay.hidePointer(hide);
  }

  /** Mizune's key: the site doesn't see it (Netflix would seek on the arrows too). */
  private swallow(event: KeyboardEvent) {
    event.preventDefault();
    event.stopImmediatePropagation();
  }

  // ---- lookups ------------------------------------------------------------------------------

  /**
   * The pointer on the line over the video, at [index] (-1 when it's left): as in the app, the
   * word there is looked up as the pointer comes to it. A click pins the word, so the pointer can
   * cross other words on its way up to the lookup, in a line of two rows; meanwhile a faint pill
   * behind the word under it shows what a click would pick. It's let go when the pointer leaves
   * the line and the lookup, or the line changes.
   */
  private async hoverWord(index: number) {
    const serial = ++this.hoverSerial;
    const cue = this.primary?.cues[this.lineIndex];
    // (the word that's looked up is lit already)
    const shown = this.lookup?.lineIndex === this.lineIndex ? this.lookup : null;
    const inShown = !!shown && index >= shown.start && index < shown.start + Math.max(shown.length ?? shown.result?.matchLength ?? 0, 1);
    if (index < 0 || !cue || !this.hello?.dictionaries || inShown) return this.overlay.hoverWord(null);
    if (!this.pinned) {
      this.overlay.hoverWord(null);
      return this.lookUp(index);
    }
    const range = await this.wordAround(cue.text, index);
    if (serial !== this.hoverSerial || !this.on || this.primary?.cues[this.lineIndex] !== cue) return;
    this.overlay.hoverWord(range);
  }

  private hoverSerial = 0;
  /** A word clicked over the video: it stays up while the pointer crosses other words. */
  private pinned = false;
  private async wordAround(text: string, index: number): Promise<[number, number] | null> {
    const words = (await split(text))?.words;
    if (words) return words.find(([from, to]) => index >= from && index < to) ?? null;
    const reply = await host({ type: 'lookup', text, start: index });
    const length = reply?.type === 'lookup' && reply.entries?.length ? reply.matchLength : 0;
    return length > 0 ? [index, index + length] : null;
  }

  /** The word a key press last asked for, so that presses faster than their lookups still move on. */
  private stepped: { serial: number; start: number } | null = null;

  /** Looks up the word after the one showing, or with [forward] false the one before. */
  private async stepWord(forward: boolean) {
    const cue = this.primary?.cues[this.lineIndex];
    if (!cue || !this.hello?.dictionaries || this.lineHidden) return;
    const asked = this.lookupSerial;
    const words = (await split(cue.text))?.words;
    // overtaken while the line was split: by a click, or the next line
    if (!words || asked !== this.lookupSerial || !this.on || cue !== this.primary?.cues[this.lineIndex]) return;
    // (closing a lookup moves the serial on, so a word since put away isn't stepped on from)
    const pending = this.stepped?.serial === this.lookupSerial ? this.stepped.start : null;
    const shown = this.lookup?.lineIndex === this.lineIndex && this.lookup.text === cue.text ? this.lookup : null;
    const from = pending ?? shown?.start ?? null;
    const length = pending != null ? 1 : shown?.length ?? shown?.result?.matchLength ?? 1;
    const stops = words.filter(([start, end]) => /[\p{L}\p{N}]/u.test(cue.text.slice(start, end)));
    const next = forward
      ? stops.find(([start]) => from == null || start >= from + Math.max(length, 1))
      : [...stops].reverse().find(([start]) => from == null || start < from);
    if (!next) {
      // on from the last word: the next line's first; back from the first, the last line's last
      await this.stepIntoLine(forward ? this.lineIndex + 1 : this.lineIndex - 1, forward);
      return;
    }
    this.pinned = !this.panelOut;
    const looking = this.lookUp(next[0]);
    this.stepped = { serial: this.lookupSerial, start: next[0] };
    await looking;
  }

  /**
   * On from a line's last word: to the line after, with its first word looked up as a word key
   * would; or back from its first word ([forward] false) to the line before, at its last. Going on,
   * the line plays, stopping at its end as ↓ would; going back, it waits paused at the line's
   * start, as PlayerScreen.kt's does.
   */
  private async stepIntoLine(line: number, forward: boolean) {
    const cue = this.primary?.cues[line];
    if (!cue?.text || !this.hello) return;
    const words = (await split(cue.text))?.words;
    const stops = words?.filter(([start, end]) => /[\p{L}\p{N}]/u.test(cue.text.slice(start, end)));
    const word = forward ? stops?.[0] : stops?.[stops.length - 1];
    if (cue !== this.primary?.cues[line] || !this.on) return;
    // the word's looked up without pausing, and the line plays or waits with it open, so closing
    // it doesn't play again
    this.pendingWord = word ? { line, index: word[0] } : null;
    this.pausedForLookup = false;
    if (forward) return this.playLine(line, this.lineStop === 'every');
    this.site.pause();
    // just into the line, so the frame shown is the line's own
    await this.site.seek(cue.start + this.offset + LAND_MARGIN);
  }

  private async lookUp(start: number, length?: number, pause = true) {
    const cue = this.primary?.cues[this.lineIndex];
    if (!cue || !this.hello) return;
    // (clicked: it's lit as the word looked up, from here)
    this.hoverSerial++;
    this.overlay.hoverWord(null);
    if (this.hello.dictionaries === 0) {
      if (this.panelOut) return this.panel!.showLookup(this.hello.local ? 'noLocalDictionaries' : 'noDictionaries', () => false, false, false);
      this.overlay.showLookup(this.hello.local ? 'noLocalDictionaries' : 'noDictionaries', () => false, false, false);
      return;
    }
    const serial = ++this.lookupSerial;
    this.manualRequest = serial;
    if (!length && this.hello.vocabulary && (!this.panelOut || !pause || this.hello.vocabulary.highlight)) {
      const line = await split(cue.text);
      if (serial !== this.lookupSerial || !this.on || cue !== this.primary?.cues[this.lineIndex]) return;
      const span = !this.panelOut || !pause ? line?.words : line?.styles?.filter((style) => style[3]);
      start = span?.find(([from, to]) => start >= from && start < to)?.[0] ?? start;
    }
    const reply = await host({ type: 'lookup', text: cue.text, start, ...(length ? { length } : {}), ...this.simpleAsk(this.lineIndex) });
    if (serial !== this.lookupSerial || !this.on) return;
    this.manualRequest = -1;
    if (reply?.type !== 'lookup') return this.overlay.notice(reply?.message ?? tr('Mizune couldn’t look that up'), { error: true });
    this.lookup = { lineIndex: this.lineIndex, text: cue.text, start, length, result: reply, clicked: this.pinned || this.panelOut };
    this.lastLookup = this.lookup;
    if (this.hello.pauseOnLookup && pause) {
      const video = this.site.video();
      if (video && !video.paused) {
        this.site.pause();
        // the popup plays on when it closes; the panel's lookup stays, and so does the pause
        this.pausedForLookup = !this.panelOut;
      }
    }
    this.renderLookup();
  }

  private renderLookup() {
    if (!this.lookup?.result || !this.hello) return;
    const sentence = this.lookup.text;
    const isAdded = (entry: Entry) => this.notes.has(noteKey(entry, sentence));
    if (this.panelOut) {
      this.panel!.showLookup(this.lookup.result, isAdded, this.hello.anki, this.busy);
      if (this.simple) this.drawPanel();
      return;
    }
    // a question mark or a name has no entry, and a box over the video saying so is just in the way
    if (!this.lookup.result.entries?.length) return this.overlay.closeLookup();
    this.overlay.showLookup(this.lookup.result, isAdded, this.hello.anki, this.busy,
      this.simple ? { save: (entry) => this.saveState(entry, sentence) } : null);
  }

  private closeLookup() {
    if (!this.lookup && !this.overlay.lookupOpen) return;
    this.lookupSerial++;
    this.lookup = null;
    this.overlay.closeLookup();
    if (this.pausedForLookup && !this.busy) {
      this.pausedForLookup = false;
      this.site.play();
    }
  }

  // ---- cards --------------------------------------------------------------------------------

  /** Cards waiting for Anki to open (or let this browser in), and how to stop waiting. */
  private ankiWait: { cards: (() => Promise<void>)[]; stop: () => void; more: () => void } | null = null;
  /**
   * The video's own sound and picture, kept as it plays, where the page lets it be read (YouTube;
   * Chrome only): a card's line is cut from it, rather than played again, if it was heard.
   */
  private keptVideo: KeptVideo | null = null;
  /** Videos that wouldn't be kept (DRM: Netflix), not asked again. */
  private unkept = new WeakSet<HTMLVideoElement>();
  /** When the video played what, to find a line in what was kept. */
  private timeline = new Timeline();
  private onPlayback = (e: Event) => {
    const video = this.keptVideo?.video;
    if (e.target !== video) return;
    if (e.type === 'playing') this.timeline.sample(video, true);
    else this.timeline.end(video);
  };

  /** Keeps what [video] plays from now on, if cards are on and the page lets it be read. */
  private keepVideo(video: HTMLVideoElement) {
    if (this.keptVideo?.video === video || this.unkept.has(video)) return;
    if (!this.hello?.anki || isGecko || this.site.kind === 'netflix' || this.interlude) return;
    this.forgetKept();
    this.keptVideo = KeptVideo.start(video, this.hello?.imageHeight ?? 360);
    if (!this.keptVideo) return void this.unkept.add(video);
    for (const type of ['playing', 'pause', 'seeking', 'ratechange', 'waiting']) document.addEventListener(type, this.onPlayback, true);
  }

  private forgetKept() {
    if (!this.keptVideo) return;
    this.keptVideo.stop();
    this.keptVideo = null;
    this.timeline = new Timeline();
    for (const type of ['playing', 'pause', 'seeking', 'ratechange', 'waiting']) document.removeEventListener(type, this.onPlayback, true);
  }

  /**
   * [cue]'s line from what was kept as it played, if it was heard whole: its sound, and with
   * [moving] its moving picture. Null if it wasn't (jumped into, paused part way, or before
   * Mizune was keeping it), for it to be played again.
   */
  private async cutKept(cue: Cue, video: HTMLVideoElement, moving: boolean): Promise<Media | null> {
    const kept = this.keptVideo?.video === video ? this.keptVideo.kept : null;
    if (!kept) return null;
    const padding = this.hello?.audioPadding ?? 0.3;
    const line = { start: cue.start + this.offset, end: cue.end + this.offset };
    let heard = this.timeline.heard(line, padding);
    // still playing it: the rest of it first
    if (heard === 'playing') {
      await until(() => this.timeline.heard(line, padding) !== 'playing', (line.end + padding - video.currentTime + 3) * 1000);
      heard = this.timeline.heard(line, padding);
    }
    if (!Array.isArray(heard)) return null;
    const pieces: Pieces = heard;
    let reply = await kept.cut(pieces, moving).catch(() => null);
    // its last moment can still be on its way
    for (let tries = 0; reply?.type === 'error' && reply.message === 'notYet' && tries < 5; tries++) {
      await sleep(200);
      reply = await kept.cut(pieces, moving).catch(() => null);
    }
    if (reply?.type !== 'cut' || reply.peak < 0.0005) return null;
    return {
      audio: reply.audio, audioType: reply.audioType,
      ...(reply.image ? { image: reply.image, imageType: reply.imageType, moving: true } : {}),
    };
  }

  /**
   * The video moved into the card being made, from where it was ([from]) to its picture ([to]),
   * since [at]; while it's there its line is played again, and the card's picture taken.
   */
  private hold: { from: DOMRect; to: DOMRect; at: number; back?: boolean; home: DOMRect; making: Making } | null = null;
  /** Where the video is, but for that: its area in the window. */
  private videoBox: DOMRect | null = null;

  /** Where the video is while it's held in the card being made, on its way there at first; null if it isn't. */
  private heldPlace(): DOMRect | null {
    const hold = this.hold;
    if (!hold) return null;
    const t = ease(Math.min(1, (performance.now() - hold.at) / (hold.back ? MAKING_OUT : MAKING_IN)));
    // on its way back, and back: let go of
    if (hold.back && t >= 1) {
      this.hold = null;
      return null;
    }
    const at = (a: number, b: number) => a + (b - a) * t;
    return new DOMRect(at(hold.from.left, hold.to.left), at(hold.from.top, hold.to.top), at(hold.from.width, hold.to.width), at(hold.from.height, hold.to.height));
  }

  /** The video, held in a card's picture, on its way back to where it was; whether it was held. */
  private letGo(): boolean {
    const hold = this.hold;
    if (!hold || hold.back) return false;
    // where it was, to be let go of just as it'll be placed then
    this.hold = { from: this.heldPlace() ?? hold.to, to: hold.home, at: performance.now(), back: true, home: hold.home, making: hold.making };
    return true;
  }

  /** The video on its way into a card's picture, or there: whether it got there. */
  private holds = new WeakMap<Making, Promise<boolean>>();

  /** Moves the video into [making]'s picture (once, however often it's asked); whether it's there. */
  private holdIn(making: Making): Promise<boolean> {
    let held = this.holds.get(making);
    if (!held) this.holds.set(making, (held = this.moveIn(making)));
    return held;
  }

  private async moveIn(making: Making): Promise<boolean> {
    const to = making.pictureRect, video = this.site.video();
    if (!to || !video || !this.site.placeVideo) return false;
    making.openHole();
    // from its area beside the panel, or where its picture is in the site's own player
    const home = this.panel && this.videoBox ? this.videoBox : pictureBox(video);
    this.hold = { from: home, to, at: performance.now(), home, making };
    making.follow(home);
    await sleep(MAKING_IN);
    await nextFrames(1);
    const r = video.getBoundingClientRect();
    return Math.abs(r.left - to.left) <= 2 && Math.abs(r.top - to.top) <= 2 && Math.abs(r.width - to.width) <= 2;
  }

  /**
   * The card being made, over the video, for [face]: with a place for its picture if it's to have
   * one that can be had (from the video itself, or Chrome's recording of the tab).
   */
  private async openMaking(face: CardFace, picture: boolean): Promise<Making | null> {
    const video = this.site.video();
    if (!video) return null;
    const canPicture = picture && (!video.mediaKeys
      || (!isGecko && window === window.top && !!(await background({ type: 'canRecord' }).catch(() => null))?.ok));
    const aspect = !canPicture ? 0 : video.videoWidth && video.videoHeight ? video.videoWidth / video.videoHeight : 16 / 9;
    this.overlay.closeNotice();
    const making = this.overlay.making({ ...face, aspect }, this.videoBox ?? video.getBoundingClientRect());
    // the video back where it was as the card goes, from its picture; Mizune's own things over it
    // out of the way till then
    making.onClose = () => this.letGo();
    void this.overlay.taking(true);
    this.shownCard = making;
    this.panel?.setStill(true);
    making.whenGone(() => {
      void this.overlay.taking(false);
      if (this.shownCard === making) {
        this.shownCard = null;
        this.panel?.setStill(false);
      }
    });
    // the video into its picture first (or, where it can't be moved, drawn there), and the card
    // round it; the card's taken meanwhile, not after
    void (async () => {
      // (grown once it's landed: started sooner, the card's grey would come over the video still on its way)
      if (aspect && !(await this.holdIn(making)) && !video.mediaKeys && !making.shown) making.drawFrom(video);
      await making.grow();
    })();
    return making;
  }

  /** What a card says, from what was looked up in which line. */
  private face(entry: Entry, cue: Cue, from: Lookup): CardFace {
    const length = from.length ?? from.result?.matchLength ?? entry.length;
    // with simple lookup, the meaning it showed for the word; else the dictionary's first, flattened
    const plain = this.simple && from.result ? plainOf(from.result) : null;
    const gloss = plain?.entry === entry && plain.plain.meaning ? displayMeaning(plain.plain)
      : entry.definitions[0] ? glossaryText(entry.definitions[0].glossary).replace(/\s+/g, ' ').trim() : '';
    return {
      sentence: cue.text,
      word: length > 0 ? [from.start, from.start + length] : null,
      expression: entry.expression,
      reading: entry.reading,
      definition: gloss.length > 160 ? `${gloss.slice(0, 159)}…` : gloss,
      source: this.source(cue),
    };
  }

  private source(cue: Cue): string {
    const title = this.title ?? this.site.title() ?? '';
    const time = clock(cue.start + this.offset);
    return title ? `${title} · ${time}` : time;
  }

  /** The take's done (or there was none): the card's picture in place. */
  private async settleMaking(making: Making, media: Media) {
    // (once the video's in it, if it's on its way)
    const held = await this.holdIn(making);
    if (!making.shown) {
      // (where the video's in its place, it's the picture till the card goes: no other over it)
      if (media.image && !held) making.picture(`data:${media.imageType};base64,${media.image}`);
      else if (!media.image) making.empty();
    }
  }

  /**
   * The card's line, once it's taken, and then its back opens. One that was heard already, and so
   * wasn't played for its take, isn't played now just to be shown: it lights up by itself, and
   * the card's play button plays it for whoever wants it.
   */
  private async playCardLine(making: Making, cue: Cue): Promise<void> {
    if (!making.played) await making.heard();
    // its play button plays it again, as Anki's does (where the video's in it to play it with)
    if (making.pictureRect && !making.isClosed) {
      // (one at a time: a second click before the first has started playing isn't another)
      let playing = false;
      making.onPlay = () => {
        if (playing) return;
        playing = true;
        void this.playInCard(making, cue, true).finally(() => (playing = false));
      };
    }
    making.turn();
  }

  /** [cue] played in [making]'s picture, the video in it ([again], from its play button): whether it could be. */
  private async playInCard(making: Making, cue: Cue, again = false): Promise<boolean> {
    const video = this.site.video();
    if (!video || making.isClosed || !(await this.holdIn(making))) return false;
    // (just round the line: the padding a recording keeps is only quiet to wait through here)
    const padding = Math.min(this.hello?.audioPadding ?? 0.3, 0.12);
    const from = Math.max(0, cue.start + this.offset - padding);
    const to = cue.end + this.offset + padding;
    const was = { time: video.currentTime, paused: video.paused };
    this.site.pause();
    await this.site.seek(from);
    await making.ready;
    let ticking = 0;
    try {
      if (making.isClosed) return true;
      if (again) making.again(true);
      else making.setState('recording');
      ticking = window.setInterval(() => making.progress(this.said(cue, video)), 50);
      await this.site.play();
      await until(() => video.currentTime >= to || video.ended || making.isClosed, (to - from) * 1000 * 3 + 5000);
    } finally {
      clearInterval(ticking);
      this.site.pause();
      if (again) making.again(false);
      else if (!making.isClosed) making.setState('adding');
      // back to where it was, playing on once the card's gone
      void (async () => {
        await this.site.seek(was.time);
        if (was.paused) return;
        await new Promise<void>((gone) => making.whenGone(gone));
        await this.site.play();
      })();
    }
    return true;
  }

  /** How far through [cue] [video] is, as it's said (without the padding round it). */
  private said(cue: Cue, video: HTMLVideoElement): number {
    return (video.currentTime - (cue.start + this.offset)) / Math.max(0.1, cue.end - cue.start);
  }

  /** It's in: once its line's played, it says so, and stays till it's closed. */
  private async madeIt(making: Making, opened: number, played: Promise<void>) {
    await played;
    // (not before it's all come in)
    const shown = performance.now() - opened;
    if (shown < MAKING_OPEN) await sleep(MAKING_OPEN - shown);
    making.setState('added');
    const how = await making.untilDone();
    await making.close();
    // carrying on watching: playing, whether it was or not
    if (how === 'continue') await this.site.play();
  }

  private async addCard(entry: Entry, from: Lookup | null = this.lookup, anyway = false): Promise<void> {
    if (!this.hello || !from) return;
    const retry = () => this.addCard(entry, from, anyway);
    // Anki's being waited for: this one goes in with the others once it's up
    if (this.ankiWait) {
      this.ankiWait.cards.push(retry);
      this.ankiWait.more();
      return;
    }
    if (this.busy) return;
    if (!this.hello.anki) return this.cardProblem({ problem: 'cardsOff', message: '' }, entry.expression, {}, retry);
    const cue = this.primary?.cues[from.lineIndex];
    if (!cue) return;
    const card = {
      line: { text: cue.text, start: cue.start + this.offset, end: cue.end + this.offset },
      start: from.start,
      ...(from.length ? { length: from.length } : {}),
      expression: entry.expression,
      reading: entry.reading,
      title: this.title ?? this.site.title() ?? document.title,
      translation: this.translationFor(cue) ?? '',
      anyway,
    };
    this.busy = true;
    this.renderLookup();
    let making: Making | null = null;
    try {
      this.cardStatus(tr("Adding {0} to Anki…", entry.expression), 'working');
      // a duplicate or a closed Anki shows before the line is played again for its audio
      const check = await host({ type: 'checkCard', ...card });
      if (check?.type === 'duplicate') return void this.duplicate(entry, from, cue, check);
      if (check?.type === 'error' && check.problem) return this.cardProblem(check, entry.expression, card, retry);
      if (check?.type !== 'canAdd') return this.cardStatus(check?.message ?? tr('Anki refused the card'), 'failed');
      const face = { ...this.face(entry, cue, from), deck: typeof check.deck === 'string' ? check.deck : undefined };
      const opened = performance.now();
      making = await this.openMaking(face, check.image);
      const media = await this.media(cue, { audio: check.audio, image: check.image }, { word: entry.expression, next: tr("Adding {0} to Anki…", entry.expression) }, making ?? undefined);
      if (making) await this.settleMaking(making, media);
      // its line played in it, if the take didn't, while it goes into Anki
      const played = making ? this.playCardLine(making, cue) : Promise.resolve();
      const reply = await host({
        type: 'addCard', ...card,
        audio: media.audio ?? '', audioType: media.audioType ?? '', image: media.image ?? '', imageType: media.imageType ?? '',
      });
      if (reply?.type === 'added') {
        this.notes.set(noteKey(entry, cue.text), reply.noteId);
        void this.refreshDeck();
        // the app says what the card's missing; the page knows why
        const { said, whole } = help.added(entry.expression, reply, media.note);
        if (!making) return this.cardStatus(said, 'done');
        // and what it's missing, once it's gone
        void this.madeIt(making, opened, played).then(() => whole || this.cardStatus(said, 'done'));
        making = null;
      } else if (reply?.type === 'duplicate') {
        void this.duplicate(entry, from, cue, reply);
      } else if (reply?.type === 'error' && reply.problem) {
        this.cardProblem(reply, entry.expression, card, retry);
      } else {
        this.cardStatus(reply?.message ?? tr('Anki refused the card'), 'failed');
      }
    } finally {
      // not in after all: what went wrong shows in its place
      void making?.close();
      this.busy = false;
      this.renderLookup();
    }
  }

  private closeDialog = () => this.overlay.closePrompt();

  /** Something the person can put right: a dialog saying how, and the card goes in once it is ([retry]). */
  private cardProblem(reply: { problem: string; message: string }, word: string, card: Record<string, unknown>, retry: () => Promise<void>) {
    this.overlay.closeNotice();
    switch (reply.problem) {
      case 'cardsOff':
        return this.overlay.dialog(help.cardsOff(word, {
          notNow: this.closeDialog,
          turnOn: () => {
            this.closeDialog();
            void this.turnCardsOn(retry);
          },
        }));
      case 'setup':
        return this.overlay.dialog(help.setUp(word, {
          app: !this.hello?.local,
          close: this.closeDialog,
          open: () => {
            this.closeDialog();
            background({ type: 'openOptions', pane: 'Anki' });
          },
        }));
      case 'ankiNotAllowed':
        return void this.askAnki(retry);
      case 'ankiClosed':
        return void this.waitForAnki(word, card, retry);
      default:
        this.cardStatus(reply.message, 'failed');
    }
  }

  /** Cards on: the extension's own setting, or the app's, and then the card. */
  private async turnCardsOn(retry: () => Promise<void>) {
    if (this.hello?.local) {
      await saveSettings({ anki: true });
    } else {
      const reply = await host({ type: 'enableCards' }).catch(() => null);
      if (!reply?.enabled) return this.cardStatus(tr('Turn on Anki cards in Mizune’s settings'), 'failed');
    }
    await this.settingsChanged();
    background({ type: 'settingsChanged' }).catch(() => {});
    await retry();
  }

  /** AnkiConnect turned this browser away: Anki asks whether to let it in, and the card goes in if it does. */
  private async askAnki(retry: () => Promise<void>) {
    let cancelled = false;
    this.overlay.dialog(help.notAllowed({
      cancel: () => {
        cancelled = true;
        this.closeDialog();
      },
    }));
    const reply = await host({ type: 'ankiPermission' }).catch(() => null);
    if (cancelled || !this.on) return;
    this.closeDialog();
    if (reply?.granted) return retry();
    this.overlay.dialog(help.refused({ close: this.closeDialog, again: () => void this.askAnki(retry) }));
  }

  /**
   * Anki isn't answering. The app opens it; the extension on its own asks for it to be opened.
   * Either way it waits, trying the card now and then, and adds it (and any added meanwhile)
   * once Anki's up. A running Anki that still doesn't answer needs AnkiConnect.
   */
  private async waitForAnki(word: string, card: Record<string, unknown>, retry: () => Promise<void>) {
    let stopped = false;
    const cancel = () => {
      stopped = true;
      this.ankiWait = null;
      this.closeDialog();
      this.overlay.closeNotice();
    };
    const wait = { cards: [retry], stop: cancel, more: () => {} };
    this.ankiWait = wait;
    const cancelButton = { label: tr('Cancel'), main: false, run: cancel };
    const waiting = (text: string) => this.overlay.notice(text, { stay: true, spinner: true, action: cancelButton });
    const quiet = (await quietHelp()).includes('ankiClosed');
    const queued = () => (wait.cards.length > 1 ? tr("{0} cards", wait.cards.length) : word);
    const ankiConnect = () => this.overlay.dialog(help.ankiConnect(word, { cancel }));
    const askToOpen = () => (quiet
      ? waiting(tr("Adding {0} once Anki’s open", queued()))
      : this.overlay.dialog(help.ankiClosed(word, { quiet: (q) => void setQuietHelp('ankiClosed', q), cancel, setUp: ankiConnect })));
    wait.more = () => {
      if (!this.overlay.promptOpen) waiting(tr("Adding {0} once Anki’s open", queued()));
    };

    // the app starts Anki; on its own, the extension can't
    const open = async (): Promise<string> =>
      this.hello?.local ? 'unsupported' : (await host({ type: 'openAnki' }).catch(() => null))?.state ?? 'unsupported';
    const state = await open();
    if (stopped) return;
    if (state === 'notFound') {
      cancel();
      return this.overlay.dialog(help.notFound({ close: this.closeDialog }));
    }
    if (state === 'opening') waiting(tr('Opening Anki…'));
    else if (state === 'running') waiting(tr('Waiting for Anki…'));
    else askToOpen();

    const started = Date.now();
    // a moment for Anki to start (or load its profile) before saying more
    let said = state === 'unsupported';
    while (!stopped) {
      await sleep(1500);
      if (stopped) return;
      const probe = await host({ type: 'checkCard', ...card }).catch(() => null);
      if (stopped) return;
      if (probe?.problem !== 'ankiClosed') break;
      const waited = Date.now() - started;
      if (!said && waited > (state === 'opening' ? 45_000 : 10_000)) {
        said = true;
        if ((await open()) === 'running') ankiConnect();
        else askToOpen();
      }
      if (waited > 5 * 60_000) {
        cancel();
        return this.cardStatus(tr('Mizune stopped waiting for Anki'), 'failed');
      }
    }
    if (stopped) return;
    this.ankiWait = null;
    this.closeDialog();
    this.overlay.closeNotice();
    for (const next of wait.cards) await next();
  }

  private async duplicate(entry: Entry, from: Lookup, cue: Cue, reply: { noteId?: number }) {
    if (reply.noteId) this.notes.set(noteKey(entry, cue.text), reply.noteId);
    const anyway = () => void this.addCard(entry, from, true);
    if ((await quietHelp()).includes('duplicate')) {
      // asked over the video, where its button is
      this.overlay.notice(tr('{0} with this sentence is in Anki already', entry.expression), { action: { label: tr('Add anyway'), run: anyway } });
      return;
    }
    this.overlay.closeNotice();
    this.overlay.dialog(help.duplicate(entry.expression, {
      quiet: (q) => void setQuietHelp('duplicate', q),
      cancel: this.closeDialog,
      anyway: () => {
        this.closeDialog();
        anyway();
      },
    }));
  }

  /** What a card is doing, or how it went, over the video: with the panel out too, so nothing in it moves. */
  private cardStatus(text: string, state: 'working' | 'done' | 'failed') {
    this.overlay.notice(text, { error: state === 'failed', stay: state === 'working' });
  }

  private async removeCard(entry: Entry) {
    const sentence = this.lookup?.text;
    const noteId = sentence ? this.notes.get(noteKey(entry, sentence)) : undefined;
    if (!sentence || noteId == null || this.busy) return;
    const reply = await host({ type: 'removeCard', noteId });
    if (reply?.type === 'removed') {
      this.notes.delete(noteKey(entry, sentence));
      void this.refreshDeck();
      this.cardStatus(tr("Removed {0} from Anki", entry.expression), 'done');
    } else {
      this.cardStatus(reply?.message ?? tr('Anki refused'), 'failed');
    }
    this.renderLookup();
  }

  /** Whether a card's picture moves: the extension's own setting, or the app's (which older apps don't send). */
  private get animated(): boolean {
    return this.hello?.local ? this.hello.imageAnimated !== false : this.hello?.imageAnimated === true;
  }

  /**
   * The line played again from its start (with the app's padding) while it's recorded, and back
   * to where it was. Mizune's subtitles and lookup step out of the way meanwhile; the notice saying
   * it's recording stays. The picture: the frame from the video itself where the page lets it be
   * read, filmed over the take if pictures move. Where it doesn't (DRM: Netflix), a still from the
   * tab, taken part way through the take, with nothing of Mizune in it for that moment; Chrome
   * records the tab only once the toolbar button's been clicked there. With [wanted].film, the
   * picture's wanted too (the card went in without one, waiting for that click).
   */
  private async media(cue: Cue, wanted: { audio: boolean; image: boolean; film?: boolean }, say: { word: string; next: string }, making?: Making): Promise<Media> {
    const video = this.site.video();
    if (!video) return { note: tr('No video is playing') };
    const format = this.stillFormat;
    const picture = wanted.image || !!wanted.film;
    const own = picture ? await frame(video, format) : undefined;
    // the tab's picture, from the take: only the top frame knows where the video is in the tab
    const fromTab = picture && !own && !isGecko && window === window.top && !!(await background({ type: 'canRecord' }).catch(() => null))?.ok;
    let image = wanted.image ? own?.image : undefined, imageType = wanted.image ? own?.imageType : undefined;
    // nothing to take the picture from: Chrome's own picture of the tab, if it isn't black
    if (wanted.image && !own && !fromTab) {
      const still = await this.still(video, making);
      [image, imageType] = [still?.image, still?.imageType];
    }
    const film = own && this.animated ? new FrameCollector(ANIMATION.fps, this.hello?.imageHeight ?? 360, ANIMATION.quality) : null;
    if (!wanted.audio && !film && !fromTab) return { image, imageType };
    // heard already, as it was kept: cut from that, not played again
    if (wanted.audio && own) {
      const cut = await this.cutKept(cue, video, !!film);
      if (cut) return cut.image || !wanted.image ? cut : { ...cut, image, imageType };
    }
    if (isGecko && video.mediaKeys) return { image, imageType, note: tr('Firefox can’t record video with DRM') };
    // only the picture's wanted: the frame as it is, nothing played again
    if (!wanted.audio && !film) {
      // (in the card being made, which is otherwise over it)
      if (making) await this.holdIn(making);
      return { ...(await this.tabStill(video, format)), fromTake: true };
    }

    const padding = this.hello?.audioPadding ?? 0.3;
    const from = Math.max(0, cue.start + this.offset - padding);
    const to = cue.end + this.offset + padding;
    const middle = (cue.start + cue.end) / 2 + this.offset;
    const was = { time: video.currentTime, paused: video.paused, muted: video.muted, volume: video.volume };
    // Netflix's line in the card: filmed there from start to end, nothing over it the while
    const filmTab = fromTab && !!making && this.animated;
    let stopFilming = () => {};
    let moving = false, fromTake = false, ticking = 0;
    // the card being made says so itself
    if (!making) this.overlay.notice(tr("Recording {0}’s line", say.word), { recording: true, stay: true });
    try {
      this.site.pause();
      // (Mizune's subtitles fade out of the way, unless the card being made's over them already)
      const fading = this.overlay.taking(true);
      if (!making) await fading;
      await this.site.seek(from);
      // the card's picture: Netflix's own video, moved into it; one that can be read, drawn there
      if (making && !(await this.holdIn(making)) && own) making.drawFrom(video);
      if (filmTab) {
        this.hidePointer(true);
        this.site.ownControls?.bare?.(true);
        await nextFrames(2);
      }
      // (the card in whole, and a beat, before its line plays)
      if (making) await making.ready;
      // the tab's sound recorded at the video's full volume, muted or turned down; heard as it was
      if (fromTab) [video.muted, video.volume] = [false, 1];
      const listen = was.muted ? 0 : was.volume;
      // (a little inside the picture's place when filmed, past its rounded corners)
      const kept = this.keptVideo?.video === video ? this.keptVideo : null;
      const recorder = await startRecording(video, fromTab ? this.tabVideo(video, filmTab ? PICTURE_INSET : 0) : undefined, filmTab, listen, kept ? () => kept.soundCopies() : undefined);
      if (film) stopFilming = filmVideo(video, film);
      if (making) {
        making.setState('recording');
        ticking = window.setInterval(() => making.progress(this.said(cue, video)), 50);
      }
      await this.site.play();
      if (fromTab && !filmTab && recorder.grab) {
        // the pointer's recorded with the tab: away a moment before the still, so it isn't in it
        await until(() => video.currentTime >= middle - POINTER_LEAD || video.ended, (middle - from) * 1000 * 3 + 5000);
        this.hidePointer(true);
        await until(() => video.currentTime >= middle || video.ended, POINTER_LEAD * 1000 * 3 + 2000);
        await this.grabStill(recorder, format);
      }
      await until(() => video.currentTime >= to || video.ended, (to - from) * 1000 * 3 + 5000);
      this.site.pause();
      making?.setState('adding');
      making?.turn();
      stopFilming();
      const recording = await recorder.stop();
      if (recording.image) [image, imageType, fromTake, moving] = [recording.image, recording.imageType, true, filmTab];
      const filmed = film ? await film.finish(to * 1000).catch(() => null) : null;
      if (filmed) [image, imageType, moving] = [await blobBase64(filmed), filmed.type, true];
      if (!wanted.audio) return { image, imageType, moving, fromTake };
      if (recording.peak < 0.0005) return { image, imageType, moving, fromTake, note: tr('the recording was silent') };
      return { image, imageType, moving, fromTake, audio: recording.audio, audioType: recording.audioType };
    } catch (e) {
      if (!wanted.audio) return { image, imageType, moving, fromTake };
      if (e instanceof NoAudio) return { image, imageType, fromTake, note: e.message };
      return { image, imageType, fromTake, note: String((e as Error)?.message ?? e) };
    } finally {
      clearInterval(ticking);
      stopFilming();
      if (fromTab) [video.muted, video.volume] = [was.muted, was.volume];
      // the pointer back over the card as soon as the line's taken; the site's own things on the
      // video once the video's back, not in the card
      this.hidePointer(false);
      const restore = () => {
        if (filmTab) this.site.ownControls?.bare?.(false);
        void this.overlay.taking(false);
      };
      if (making) making.whenGone(restore);
      else restore();
      if (making) {
        // the picture taken: where the video's in its place, the video is that till the card goes
        if (!image) making.empty();
        else if (!(await this.holdIn(making))) making.picture(`data:${imageType};base64,${image}`);
      } else {
        this.overlay.notice(say.next, { stay: true, spinner: true });
      }
      // back to where it was, while the card goes on into Anki; playing on once the video's back
      // in its place, so nothing's missed under the card
      const back = (async () => {
        await this.site.seek(was.time);
        if (was.paused) return;
        if (making) await new Promise<void>((gone) => making.whenGone(gone));
        await this.site.play();
      })();
      if (!making) await back;
    }
  }

  /**
   * Development builds only: the line at (or before) where the video is, taken as a card would
   * take it, with no card made. What came of it is left on the page for a test to read.
   */
  async devTake(previous = false): Promise<void> {
    const video = this.site.video();
    const cues = this.primary?.cues ?? [];
    const at = (video?.currentTime ?? 0) - this.offset;
    let cue: Cue | undefined;
    // (with [previous], the last line that's ended)
    for (const c of cues) if (previous ? c.end <= at : c.start <= at) cue = c;
    const out = document.documentElement.dataset;
    if (!video || !cue || this.busy) return void (out.mizuneDevTake = JSON.stringify({ error: !video ? 'no video' : !cue ? 'no line yet' : 'busy' }));
    this.busy = true;
    try {
      const opened = performance.now();
      const face: CardFace = { sentence: cue.text, word: [0, Math.min(2, cue.text.length)], expression: cue.text.slice(0, 2), reading: '', definition: tr('A test take: no card is made.'), source: this.source(cue) };
      const making = await this.openMaking(face, true);
      const media = await this.media(cue, { audio: true, image: true }, { word: 'this line', next: tr('Test take…') }, making ?? undefined);
      if (making) {
        await this.settleMaking(making, media);
        void this.madeIt(making, opened, this.playCardLine(making, cue));
      } else this.cardStatus(tr('Test take done'), 'done');
      out.mizuneDevTake = JSON.stringify({
        line: [cue.start + this.offset, cue.end + this.offset], note: media.note, moving: !!media.moving, fromTake: !!media.fromTake,
        audio: media.audio ? `data:${media.audioType};base64,${media.audio}` : null,
        image: media.image ? `data:${media.imageType};base64,${media.image}` : null,
      });
    } finally {
      this.busy = false;
    }
  }

  /**
   * A still from the tab being recorded, with only the video in it for that moment (a frame or
   * two): Mizune, the pointer and the site's own buttons are out of it. It comes with the recording.
   */
  private async grabStill(recorder: Recorder, format: StillFormat) {
    this.hidePointer(true);
    this.overlay.setCapturing(true);
    this.site.ownControls?.bare?.(true);
    try {
      await nextFrames(2);
      await recorder.grab?.(format).catch(() => false);
    } finally {
      this.site.ownControls?.bare?.(false);
      this.overlay.setCapturing(false);
      this.hidePointer(false);
    }
  }

  /** A still of the tab as it is, from a moment's recording of it: no sound wanted, so nothing's played. */
  private async tabStill(video: HTMLVideoElement, format: StillFormat): Promise<{ image?: string; imageType?: string }> {
    try {
      const recorder = await startRecording(video, this.tabVideo(video));
      await this.grabStill(recorder, format);
      const recording = await recorder.stop().catch(() => null);
      return recording?.image ? { image: recording.image, imageType: recording.imageType } : {};
    } catch {
      return {};
    }
  }

  private get stillFormat(): StillFormat {
    return this.hello?.local ? { type: 'image/webp', height: this.hello.imageHeight ?? 360 } : { type: 'image/png' };
  }

  /** Where [video] is in the tab, for filming it from the tab's capture. */
  private tabVideo(video: HTMLVideoElement, inset = 0): TabVideo {
    const r = pictureRect(video);
    return {
      rect: { x: r.x + inset, y: r.y + inset, width: r.width - 2 * inset, height: r.height - 2 * inset },
      viewportWidth: innerWidth, viewportHeight: innerHeight, pixelRatio: devicePixelRatio,
      height: this.hello?.imageHeight ?? 360,
    };
  }

  /**
   * The frame from the video itself where the page lets it be read, which needs no permission.
   * Video with DRM draws as black, so then it's a picture of the tab instead, which Chrome only
   * allows once the toolbar button has been used there.
   */
  private async still(video: HTMLVideoElement, making?: Making): Promise<{ image: string; imageType: string; from: 'video' | 'tab' } | undefined> {
    const format = this.stillFormat;
    const own = await frame(video, format);
    if (own) return { ...own, from: 'video' };
    // only the top frame knows where it is in the tab
    if (window !== window.top) return undefined;
    this.overlay.setCapturing(true);
    making?.element.style.setProperty('visibility', 'hidden');
    await nextFrames(2);
    try {
      const reply = await background({ type: 'still', rect: pictureRect(video), viewportWidth: innerWidth, format });
      return reply?.image ? { image: reply.image, imageType: reply.imageType ?? 'image/png', from: 'tab' } : undefined;
    } catch {
      return undefined;
    } finally {
      making?.element.style.removeProperty('visibility');
      this.overlay.setCapturing(false);
    }
  }
}

/** What a card says, for the card being made. */
interface CardFace {
  sentence: string;
  word: [number, number] | null;
  expression: string;
  reading: string;
  definition: string;
  source: string;
  /** The deck it goes into, where the app says. */
  deck?: string;
}

/** [seconds] as a clock: 1:02:03, or 2:03. */
function clock(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds));
  const hours = Math.floor(s / 3600), minutes = Math.floor((s % 3600) / 60), rest = String(s % 60).padStart(2, '0');
  return hours ? `${hours}:${String(minutes).padStart(2, '0')}:${rest}` : `${minutes}:${rest}`;
}

interface Media {
  image?: string;
  imageType?: string;
  audio?: string;
  audioType?: string;
  /** Filmed over the line, not a still. */
  moving?: boolean;
  /** Taken from the tab as the line was recorded (the card had no picture till the toolbar click). */
  fromTake?: boolean;
  /** Why there's no audio. */
  note?: string;
}

/** The video's current frame as [format] asks, or nothing if the page won't give it up or it's black. */
async function frame(video: HTMLVideoElement, format: StillFormat): Promise<{ image: string; imageType: string } | undefined> {
  const { videoWidth: width, videoHeight: height } = video;
  if (!width || !height) return undefined;
  try {
    const canvas = new OffscreenCanvas(width, height);
    const context = canvas.getContext('2d', { willReadFrequently: true })!;
    context.drawImage(video, 0, 0, width, height);
    // throws for video from another site that didn't allow it
    const pixels = context.getImageData(0, 0, width, height).data;
    if (meanLuma(pixels) < 3) return undefined;
    const picture = await encodeStill(canvas, width, height, format);
    return { image: picture.image, imageType: picture.type };
  } catch {
    return undefined;
  }
}

/**
 * Films [video] into [frames] as it plays, a frame each time it shows a new one; what it answers
 * stops it.
 */
function filmVideo(video: HTMLVideoElement, frames: FrameCollector): () => void {
  let filming = true;
  const take = (at: number) => {
    if (!filming) return;
    frames.add(at, video.videoWidth, video.videoHeight, (context, w, h) => context.drawImage(video, 0, 0, w, h));
  };
  if ('requestVideoFrameCallback' in video) {
    const next = () => video.requestVideoFrameCallback((_, meta) => {
      take(meta.mediaTime * 1000);
      if (filming) next();
    });
    next();
  } else {
    const next = () => requestAnimationFrame(() => {
      take((video as HTMLVideoElement).currentTime * 1000);
      if (filming) next();
    });
    next();
  }
  return () => {
    filming = false;
  };
}

/** Puts [text] on the clipboard, without the click the page's own way would want (the extension may: clipboardWrite). */
function copyText(text: string) {
  navigator.clipboard.writeText(text).catch(() => {
    const area = document.createElement('textarea');
    area.value = text;
    area.style.cssText = 'position: fixed; left: -9999px; top: 0; opacity: 0;';
    document.documentElement.append(area);
    area.select();
    try { document.execCommand('copy'); } catch {}
    area.remove();
  });
}

function noteKey(entry: Entry, sentence: string) {
  return `${entry.expression}\u0000${sentence}`;
}

/** Index of the cue showing at [time], or else the last one that started before it; -1 before the first. */
function indexAt(cues: Cue[], time: number): number {
  let lo = 0, hi = cues.length - 1, found = -1;
  while (lo <= hi) {
    const mid = (lo + hi) >>> 1;
    if (cues[mid].start <= time) {
      found = mid;
      lo = mid + 1;
    } else hi = mid - 1;
  }
  return found;
}

const sleep = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));

/**
 * Where [video]'s picture is on the page: its box, less the bars it's letterboxed with there
 * (object-fit's contain, the default) and only as much as is in the window.
 */
function pictureRect(video: HTMLVideoElement): { x: number; y: number; width: number; height: number } {
  const box = video.getBoundingClientRect();
  let { x, y, width, height } = box;
  const fit = getComputedStyle(video).objectFit;
  if (video.videoWidth && video.videoHeight && fit !== 'cover' && fit !== 'fill') {
    const scale = Math.min(width / video.videoWidth, height / video.videoHeight);
    const w = video.videoWidth * scale;
    const h = video.videoHeight * scale;
    x += (width - w) / 2;
    y += (height - h) / 2;
    width = w;
    height = h;
  }
  const left = Math.max(x, 0);
  const top = Math.max(y, 0);
  return { x: left, y: top, width: Math.min(x + width, innerWidth) - left, height: Math.min(y + height, innerHeight) - top };
}

function until(done: () => boolean, timeoutMs: number): Promise<void> {
  const deadline = performance.now() + timeoutMs;
  return new Promise((resolve) => {
    const check = () => (done() || performance.now() > deadline ? resolve() : requestAnimationFrame(check));
    check();
  });
}

/** How long before a take's still the pointer's put away, in seconds: Chrome takes a moment to stop drawing it. */
const POINTER_LEAD = 0.2;

/** A development build's id (build.mjs --dev), empty in any other. */
declare const DEV_BUILD: string;

/** Where [video]'s picture is on screen: its box, less the bars round a picture that fits in it. */
function pictureBox(video: HTMLVideoElement): DOMRect {
  const r = video.getBoundingClientRect();
  const fit = getComputedStyle(video).objectFit;
  if (!video.videoWidth || !video.videoHeight || !r.width || !r.height || fit === 'fill' || fit === 'cover') return r;
  const scale = Math.min(r.width / video.videoWidth, r.height / video.videoHeight);
  const width = video.videoWidth * scale, height = video.videoHeight * scale;
  return new DOMRect(r.left + (r.width - width) / 2, r.top + (r.height - height) / 2, width, height);
}

function nextFrames(count: number): Promise<void> {
  return new Promise((resolve) => {
    const step = (left: number) => (left <= 0 ? resolve() : requestAnimationFrame(() => step(left - 1)));
    step(count);
  });
}

// ---- start ----------------------------------------------------------------------------------

if (!window.__mizuneContent) {
  window.__mizuneContent = true;
  // Accept tracks and the toolbar's first message straight away, even when injected into
  // an existing tab. Build the controls once the extension's language has been read.
  let session: Session;
  const ready = loadLanguage(true, () => session?.localise()).then(() => {
    session = new Session();
    (window as any).__mizuneSession = session;
    if (session.automatic) setInterval(() => void look(), 2000);
  });
  if (DEV_BUILD) document.addEventListener('mizune-dev-take', (e) => void session.devTake((e as CustomEvent).detail === 'previous'));

  // The subtitle files this page passed on. The browser stops the background whenever it's idle,
  // and it forgets them; Mizune can be started long after, and the site won't download a file
  // again, so they're kept here too and passed on again then.
  let passedOn: FoundTrack[] = [];
  async function tracks(): Promise<FoundTrack[]> {
    const found: FoundTrack[] = await background({ type: 'tracks' }).catch(() => []);
    const lost = passedOn.filter((t) => !found.some((f) => sameTrack(t, f)));
    if (!lost.length) return found;
    await Promise.all(lost.map((track) => background({ type: 'trackFound', track }).catch(() => {})));
    return background({ type: 'tracks' }).catch(() => found);
  }

  // the page's own script (page.ts) passes on the subtitle files it finds, and the seek bar's pictures
  window.addEventListener('message', (event) => {
    if (event.source !== window || event.data?.source !== PAGE) return;
    if (event.data.kind === 'track') {
      const track: FoundTrack = event.data.track;
      passedOn = [...passedOn.filter((t) => !sameTrack(t, track)), track].slice(-40);
      background({ type: 'trackFound', track }).catch(() => {});
    }
    else if (event.data.kind === 'show' && event.data.show && typeof event.data.show === 'object') background({ type: 'showFound', show: event.data.show }).catch(() => {});
    // (not instanceof: in Firefox the page's ArrayBuffer isn't this script's)
    else if (event.data.kind === 'previews' && typeof event.data.videoId === 'string' && Object.prototype.toString.call(event.data.bif) === '[object ArrayBuffer]') {
      addPreviews(event.data.videoId, event.data.bif);
    }
  });

  // Mizune's off in every tab until it's started there, with the toolbar button or its shortcut;
  // the background keeps which tabs it's on in, and says as this page starts
  let armed = false;
  /** Told on or off since this page started: that stands, whatever the answer to its first question says. */
  let told = false;
  const asked: Promise<void> = background({ type: 'tabOn' }).then((reply) => {
    if (!told) armed = !!reply?.on;
  }, () => {});
  /** Whether the site has Japanese subtitles for what's playing, as [look] last found. */
  let japanese: boolean | null = null;
  /** What the toolbar's button goes by, as the background last heard: it's drawn again when this changes. */
  let heard = '';
  /** Only the frame with the video speaks for the tab; on Netflix and YouTube, their page itself where there's none. */
  const speaks = () => !!largestVideo() || (session.automatic && window === window.top);

  listen<ToContent>((message) => {
    if (session) return receive(message);
    if (!largestVideo() && !(siteOf(location.href) && window === window.top)) return undefined;
    return ready.then(() => receive(message));
  });

  function receive(message: ToContent): Promise<unknown> | undefined {
    if (message.type === 'set') {
      told = true;
      if (!message.on) {
        const was = armed;
        armed = false;
        if (session.running) session.stop();
        return was ? Promise.resolve({ ok: true }) : undefined;
      }
      // the first answer wins
      if (!speaks()) return undefined;
      armed = true;
      // anywhere but Netflix and YouTube there's no Japanese to wait for: it asks for a subtitle file.
      // (Answered now: starting can wait on the app, or on a dictionary going in.)
      void (session.automatic ? look() : session.start(true));
      return Promise.resolve({ ok: true });
    }
    if (message.type === 'status') {
      if (!speaks()) return undefined;
      return Promise.resolve(session.status(armed, japanese));
    }
    if (message.type === 'settingsChanged') {
      if (!session.running) return undefined;
      return session.settingsChanged().then(() => ({ ok: true }));
    }
    if (message.type === 'showsChanged') {
      if (!session.running) return undefined;
      session.loadShow();
      return Promise.resolve({ ok: true });
    }
    if (message.type === 'tracksChanged') {
      if (!largestVideo()) return undefined;
      return look(true).then(() => ({ ok: true }));
    }
    return undefined;
  }

  /**
   * On Netflix and YouTube: finds whether what's playing has Japanese subtitles, which the
   * toolbar's button shows while Mizune's off; and where Mizune's on, starts it once there are.
   */
  async function look(changed = false) {
    await asked;
    if (!session.automatic) return;
    const watching = session.watching && !!largestVideo();
    japanese = watching ? await session.japanese().catch(() => null) : null;
    const now = `${watching}/${japanese}/${armed}`;
    if (now !== heard && speaks()) {
      heard = now;
      background({ type: 'tabChanged' }).catch(() => {});
    }
    // (its tracks are read again when the background says they've changed, not each time this
    // looks: a track the site won't send would be asked for over and over)
    if (session.running) return changed ? session.loadTracks() : undefined;
    if (!armed || !watching) return;
    const found = await tracks();
    const id = session.videoId;
    if (found.some((t) => t.language === 'ja' && (!id || t.videoId === id))) await session.start(false);
    // the sites download only the subtitles they show: ask for the Japanese
    else session.requestSubtitles();
  }
}
