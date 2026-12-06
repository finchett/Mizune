// What played, kept: the last KEPT_SECONDS of sound (mono, at the AudioContext's rate) and, where
// there's a picture to keep, small WebP stills of it. A card's line is cut from this, by the wall
// clock, so it's never played again to be recorded. The tab's capture fills one (offscreen.ts,
// Chrome); a video element's own stream fills one where the page lets it be read (keep-video.ts).
import { animatedWebp } from './animated-webp';
import { oggOpus } from './ogg-opus';
import { toBase64 } from './shared';

export const KEPT_SECONDS = 45;

/** This page's clock, which every page shares: milliseconds since 1970, to a fraction. */
export const wall = () => performance.timeOrigin + performance.now();

export type Pieces = { from: number; to: number }[];

export type Cut =
  | { type: 'cut'; audio: string; audioType: string; peak: number; image?: string; imageType?: string }
  | { type: 'error'; message: 'notYet' | 'gone' | 'notKept' };

interface Still {
  /** When it was on screen, by [wall]. */
  at: number;
  width: number;
  height: number;
  blob: Promise<Blob>;
}

export class Kept {
  private ring: Float32Array;
  private written = 0;
  /** When sample 0 was heard, by [wall]: the earliest any piece's arrival says, as pieces arrive a little late. */
  private origin = Infinity;
  private stills: Still[] = [];

  /** [lag]: how much later the sound comes here than the page played it, in milliseconds. */
  constructor(readonly rate: number, private readonly lag: number) {
    this.ring = new Float32Array(rate * KEPT_SECONDS);
  }

  get seconds() {
    return Math.min(this.written, this.ring.length) / this.rate;
  }

  /** A piece of sound just come, as left and right (or one channel twice). */
  hear(left: Float32Array, right: Float32Array) {
    const { ring } = this;
    // nothing came for a while (a paused video's stream can send nothing): silence for it, so
    // what's kept stays in step with the clock
    if (Number.isFinite(this.origin)) {
      const missing = Math.round(((wall() - this.origin) / 1000) * this.rate) - left.length - this.written;
      if (missing > this.rate / 10) {
        const gap = Math.min(missing, ring.length);
        for (let i = 0; i < gap; i++) ring[(this.written + i) % ring.length] = 0;
        this.written += missing;
      }
    }
    for (let i = 0; i < left.length; i++) ring[(this.written + i) % ring.length] = (left[i] + right[i]) / 2;
    this.written += left.length;
    // this piece's last sample is at most a moment old
    this.origin = Math.min(this.origin, wall() - (this.written / this.rate) * 1000);
  }

  /** A still of the picture as it is now, [canvas] drawn already. */
  see(canvas: OffscreenCanvas, quality: number) {
    const at = wall() - this.lag;
    this.stills.push({ at, width: canvas.width, height: canvas.height, blob: canvas.convertToBlob({ type: 'image/webp', quality }) });
    while (this.stills.length && this.stills[0].at < at - KEPT_SECONDS * 1000) this.stills.shift();
  }

  /**
   * What played in [pieces] (from, to: by [wall]), one after the other: its sound as Ogg Opus,
   * and with [picture] the stills over it as an animated WebP. If it's all still kept.
   */
  async cut(pieces: Pieces, picture: boolean): Promise<Cut> {
    const at = (time: number) => Math.round(((time + this.lag - this.origin) / 1000) * this.rate);
    const spans = pieces.map((p) => [at(p.from), at(p.to)] as const).filter(([start, end]) => end > start);
    if (!spans.length) return { type: 'error', message: 'gone' };
    if (spans.some(([, end]) => end > this.written)) return { type: 'error', message: 'notYet' };
    if (spans.some(([start]) => start < Math.max(0, this.written - this.ring.length))) return { type: 'error', message: 'gone' };
    const samples = new Float32Array(spans.reduce((n, [start, end]) => n + end - start, 0));
    let peak = 0, i = 0;
    for (const [start, end] of spans) {
      for (let s = start; s < end; s++, i++) {
        const v = this.ring[s % this.ring.length];
        samples[i] = v;
        peak = Math.max(peak, Math.abs(v));
      }
    }
    const ogg = await oggOpus(samples, this.rate);
    const moving = picture ? await this.film(pieces).catch(() => null) : null;
    return {
      type: 'cut', audio: toBase64(ogg), audioType: 'audio/ogg', peak,
      ...(moving ? { image: toBase64(moving), imageType: 'image/webp' } : {}),
    };
  }

  /** The stills over [pieces], one piece after the other, as an animated WebP; null with fewer than two. */
  private async film(pieces: Pieces): Promise<Uint8Array | null> {
    const chosen: { still: Still; duration: number }[] = [];
    for (const piece of pieces) {
      const inside = this.stills.filter((s) => s.at >= piece.from && s.at < piece.to);
      inside.forEach((still, i) => chosen.push({ still, duration: (i + 1 < inside.length ? inside[i + 1].at : piece.to) - still.at }));
    }
    // all one size: the one most of them are (the window can change size during a line)
    const size = (s: Still) => `${s.width}x${s.height}`;
    const counts = new Map<string, number>();
    for (const { still } of chosen) counts.set(size(still), (counts.get(size(still)) ?? 0) + 1);
    const most = [...counts].sort((a, b) => b[1] - a[1])[0]?.[0];
    const same = chosen.filter(({ still }) => size(still) === most);
    if (same.length < 2) return null;
    const blobs = await Promise.all(same.map(({ still }) => still.blob));
    if (blobs.some((blob) => blob.type !== 'image/webp')) return null;
    const frames = await Promise.all(blobs.map(async (blob, i) => ({ webp: new Uint8Array(await blob.arrayBuffer()), duration: same[i].duration })));
    return animatedWebp(frames);
  }
}
