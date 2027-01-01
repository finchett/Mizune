// The player's settings as the options page shows and changes them: the
// app's while they're shared with it, else the extension's own; and the theme those pages are in.
import { tr } from './language';
import { api, Colors, Hello, saveSettings, Settings, withDefaultKeys } from './shared';
import { family, FAMILIES, luminance, resolve, ThemeMode } from './themes';

export interface PlayerSettings {
  vocabulary?: Settings['vocabulary'];
  themeFamily: string;
  themeMode: ThemeMode;
  lineSize: number;
  peekLanguage: string;
  pauseOnLookup: boolean;
  simpleLookup: boolean;
  autoPause: boolean;
  copyLines: boolean;
  scrollbars: boolean;
  keys: Record<string, string[]>;
}

/** The app's colours for its theme, as it tunes them; none for the extension's own. */
export interface AppColors {
  light?: Colors;
  dark?: Colors;
}

export interface Read {
  ankiEnabled: boolean;
  cardDeck?: string;
  player: PlayerSettings;
  colors: AppColors;
  /** Why the app's couldn't be read or changed, while they're shared. */
  error: string | null;
  /** A card's picture moves, the whole line long, as whoever makes the cards has it set. */
  animated: boolean;
}

/** The app's version while it answers lookups; undefined while the extension's own engine does. */
export async function appVersion(): Promise<string | undefined> {
  const which = await api.runtime.sendMessage({ type: 'engine' });
  return which?.engine === 'browser' ? undefined : which?.version ?? '';
}

/** The app's version if it's on this computer, even while the extension's own engine answers; undefined if it isn't. */
export async function appInstalled(): Promise<string | undefined> {
  const reply = await api.runtime.sendMessage({ type: 'appInstalled' }).catch(() => null);
  return typeof reply?.version === 'string' ? reply.version : undefined;
}

/** A look, to tell one from another. */
export const lookOf = (read: Read | undefined) => read && JSON.stringify([read.player.themeFamily, read.player.themeMode, read.colors]);

let easing: ReturnType<typeof setTimeout> | undefined;

/**
 * [change] made to the page, the old look's colours easing into the new where [fade]: design.css
 * eases them while the page is marked. The page is never held still for it, as it would be by a
 * view transition, which takes no clicks till it's done.
 */
export function crossFade(fade: boolean, change: () => void) {
  if (fade) {
    document.documentElement.classList.add('easing');
    clearTimeout(easing);
    easing = setTimeout(() => document.documentElement.classList.remove('easing'), 400);
  }
  change();
}

/** With the app in use, the player's settings and keys are the app's. */
export const isShared = (app: string | undefined) => app !== undefined;

export function fromHello(hello: Hello): Read {
  return {
    ankiEnabled: hello.anki,
    cardDeck: hello.cardDeck,
    player: {
      themeFamily: hello.theme?.family ?? FAMILIES[0].name,
      themeMode: hello.theme?.mode ?? 'auto',
      vocabulary: hello.vocabulary,
      lineSize: hello.lineSize,
      peekLanguage: hello.peekLanguage === undefined ? 'en' : hello.peekLanguage ?? '',
      pauseOnLookup: hello.pauseOnLookup,
      simpleLookup: !!hello.simpleLookup,
      autoPause: hello.autoPause,
      copyLines: !!hello.copyLines,
      scrollbars: !!hello.scrollbars,
      keys: withDefaultKeys(hello.keys),
    },
    colors: { light: hello.theme?.light, dark: hello.theme?.dark },
    error: null,
    animated: !!hello.imageAnimated,
  };
}

export function ownPlayer(settings: Settings): Read {
  const { themeFamily, themeMode, lineSize, peekLanguage, pauseOnLookup, simpleLookup, autoPause, copyLines, scrollbars, keys } = settings;
  return { ankiEnabled: settings.anki, player: { vocabulary: settings.vocabulary, themeFamily, themeMode, lineSize, peekLanguage, pauseOnLookup, simpleLookup: !!simpleLookup, autoPause, copyLines, scrollbars: !!scrollbars, keys }, colors: {}, error: null, animated: settings.imageAnimated };
}

/** The settings as the player has them. */
export async function readPlayer(settings: Settings, app: string | undefined): Promise<Read> {
  if (!isShared(app)) return ownPlayer(settings);
  const hello = await api.runtime.sendMessage({ type: 'host', message: { type: 'hello' } });
  if (hello?.type === 'hello') return fromHello(hello);
  return { ...ownPlayer(settings), error: tr('Couldn’t read the app’s settings, so these are the extension’s own.') };
}

/**
 * [change] into the app's settings while they're shared, else the extension's own, and to the
 * tabs playing. Answers what they are now, and the extension's own settings after it.
 */
export async function changePlayer(settings: Settings, app: string | undefined, current: Read, change: Partial<PlayerSettings>): Promise<{ read: Read; settings: Settings }> {
  let read: Read;
  if (isShared(app)) {
    const hello = await api.runtime.sendMessage({ type: 'host', message: { type: 'updateSettings', settings: change } });
    if (hello?.type === 'hello') {
      read = fromHello(hello);
    } else {
      read = {
        ...current,
        player: { ...current.player, ...change },
        error: /unknown|updateSettings/i.test(hello?.message ?? '')
          ? tr('This Mizune is too old to take settings from here. Update it, or turn off Use the Mizune app.')
          : tr("Couldn’t change the app’s settings: {0}", hello?.message ?? 'no answer'),
      };
    }
  } else {
    settings = await saveSettings(change);
    read = ownPlayer(settings);
  }
  api.runtime.sendMessage({ type: 'settingsChanged' }).catch(() => {});
  return { read, settings };
}

export const systemDark = matchMedia('(prefers-color-scheme: dark)');

/** Draws the page in the player's theme: its colours as CSS variables, and whether it's light. */
export function drawTheme({ player, colors }: Read) {
  const f = family(player.themeFamily);
  const tuned = colors.light && colors.dark ? { ...f, light: colors.light, dark: colors.dark } : f;
  const scheme = resolve(tuned, player.themeMode, systemDark.matches);
  const root = document.documentElement;
  for (const [name, value] of Object.entries(scheme)) root.style.setProperty(`--${name}`, value);
  root.classList.toggle('light', luminance(scheme.background) > 0.5);
  root.classList.toggle('light-primary', luminance(scheme.primary) > 0.5);
}
