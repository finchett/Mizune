import { api, Vocabulary } from '../shared';

type Style = [start: number, end: number, rank: number | null, known: boolean];
interface Split { words: [number, number][]; styles?: Style[] }

export const host = (message: Record<string, unknown>): Promise<any> => api.runtime.sendMessage({ type: 'host', message });

// One player per page. Replacing the cache also invalidates pending replies for old settings.
let options: Vocabulary | undefined;
let light = false;
let lines = new Map<string, Promise<Split | null>>();
let painted = new WeakSet<HTMLElement[]>();

export function configureWords(settings: Vocabulary | undefined, lightTheme: boolean) {
  options = settings;
  light = lightTheme;
  lines = new Map();
  painted = new WeakSet();
}

export function split(text: string) {
  let pending = lines.get(text);
  if (!pending) {
    pending = host({ type: 'lineWords', text }).then((r) => r?.type === 'lineWords' ? r : null).catch(() => null);
    if (lines.size >= 200) lines.delete(lines.keys().next().value!);
    lines.set(text, pending);
  }
  return pending;
}

export function frequencyBand(rank: number | null | undefined) {
  return options?.frequency && rank != null ? options.thresholds.filter((limit) => rank > limit).length : null;
}

export function colour(band: number, overVideo = false) {
  const rgb = options?.colours[band];
  if (rgb != null) return '#' + rgb.toString(16).padStart(6, '0');
  if (band < 2) return '';
  return (light && !overVideo ? ['#126696', '#793ba0'] : ['#a0d7f6', '#deb9f8'])[band - 2];
}

export function paintWords(text: string, chars: HTMLElement[], overVideo = false) {
  if (!chars.length || painted.has(chars)) return;
  painted.add(chars);
  for (const c of chars) c.style.color = c.style.opacity = '';
  if (!options?.frequency && !options?.highlight) return;
  const cache = lines;
  void split(text).then((line) => {
    if (cache !== lines || !line?.styles) return;
    let offset = 0;
    let i = 0;
    for (const c of chars) {
      while (i < line.styles.length && line.styles[i][1] <= offset) i++;
      const style = line.styles[i];
      if (style && offset >= style[0]) {
        const band = frequencyBand(style[2]);
        if (options?.highlight && style[3]) c.style.opacity = '0.6';
        else if (band != null) c.style.color = colour(band, overVideo);
      }
      offset += c.textContent?.length || 1;
    }
  });
}
