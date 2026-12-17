import { h } from './dom';
import type { Vocabulary } from './shared';

// The same four bands, swatches and star geometry as WordIcons.kt.
export function presets(light: boolean) {
  return light ? ['#793BA0', '#126696', '#18664E', '#8C5008', '#AA3157', '#161616']
    : ['#DEB9F8', '#A0D7F6', '#91D8BC', '#FFD49A', '#FFADBF', '#FFFFFF'];
}

export function bandFor(v: Vocabulary | undefined, rank: number | null | undefined) {
  return v?.frequency && rank != null ? v.thresholds.filter((limit) => rank > limit).length : null;
}

export function bandColour(v: Vocabulary | undefined, band: number, light: boolean) {
  const rgb = v?.colours[band];
  if (rgb != null) return '#' + rgb.toString(16).padStart(6, '0').toUpperCase();
  return band < 2 ? '' : presets(light)[3 - band];
}

export function starPath(): string {
  const outer = 8 * 0.81, inner = outer * 0.57;
  let d = '';
  for (let k = 0; k < 10; k++) {
    const r = k % 2 === 0 ? outer : inner;
    const angle = -Math.PI / 2 + (k * Math.PI) / 5;
    d += `${k ? 'L' : 'M'}${(8 + r * Math.cos(angle)).toFixed(2)} ${(8 + r * Math.sin(angle) + outer * 0.1).toFixed(2)}`;
  }
  return d + 'Z';
}

export function frequencyIcon(band: number, colour: string) {
  const star = starPath();
  const rays = Array.from({ length: 5 }, (_, i) =>
    `<path transform="rotate(${72 * i} 8 8)" d="M8 14.2V15.45" stroke="currentColor" stroke-linecap="round"/>`).join('');
  const icon = h('span', 'mark');
  icon.style.color = colour || 'var(--onSurface)';
  icon.innerHTML = `<svg viewBox="0 0 16 16" width="16" height="16" stroke-width="1.1" aria-hidden="true">
    ${band === 0 ? rays : ''}
    <path d="${star}" fill="${band < 2 ? 'currentColor' : 'none'}" stroke="currentColor" stroke-linejoin="round"/>
    ${band === 2 ? `<path d="${star}" fill="currentColor" style="clip-path:inset(0 50% 0 0)"/>` : ''}</svg>`;
  return icon;
}
