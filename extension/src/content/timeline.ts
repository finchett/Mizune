// When the video played what: runs of (wall clock, video time) while it plays at its own speed,
// broken where it pauses, seeks or plays faster or slower. A line heard in one run is in the
// tab's buffer (offscreen.ts) at that run's wall-clock times, to be cut from it. A run that picks
// up where the last left off (a pause, then play) carries it on, so a line paused part way
// through is still heard whole, in pieces.

/** Milliseconds since 1970, to a fraction: the clock the offscreen page keeps the tab's sound by. */
export const wall = () => performance.timeOrigin + performance.now();

interface Sample {
  wall: number;
  media: number;
}

interface Run {
  samples: Sample[];
  /** The run this one carries on from, after a pause. */
  after?: Run;
}

/** Wall-clock stretches of the buffer that together are the line. */
export type Pieces = { from: number; to: number }[];

/** How long runs are kept: as long as the buffer keeps sound, and a little more. */
const KEEP_MS = 60_000;

export class Timeline {
  private runs: Run[] = [];
  private current: Run | null = null;
  private last = 0;

  /** Called often (each frame): notes where [video] is, a tenth of a second apart. */
  sample(video: HTMLVideoElement | null, force = false) {
    const now = wall();
    if (!video || video.paused || video.seeking || video.playbackRate !== 1 || video.readyState < 3) {
      this.current = null;
      return;
    }
    if (!force && now - this.last < 100) return;
    this.last = now;
    const s = { wall: now, media: video.currentTime };
    const prev = this.current?.samples[this.current.samples.length - 1];
    // a jump the events didn't say: a new run
    if (!prev || Math.abs(s.media - prev.media - (s.wall - prev.wall) / 1000) > 0.25) {
      const before = this.runs[this.runs.length - 1];
      const end = before?.samples[before.samples.length - 1];
      this.current = { samples: [], after: !prev && end && Math.abs(s.media - end.media) < 0.15 ? before : undefined };
      this.runs.push(this.current);
    }
    this.current!.samples.push(s);
    while (this.runs.length && last(this.runs[0]).wall < now - KEEP_MS) this.runs.shift();
  }

  /** The video paused or seeks: the run so far ends where it is now. */
  end(video: HTMLVideoElement | null) {
    if (this.current && video) {
      const now = wall();
      const prev = last(this.current);
      const media = video.currentTime;
      // only if it's where playing on would have put it (a seek's moved it already)
      if (Math.abs(media - prev.media - (now - prev.wall) / 1000) < 0.25) this.current.samples.push({ wall: now, media });
    }
    this.current = null;
  }

  /**
   * When [line] (its start and end, video time) and as much of [padding] around it as there is
   * were heard, by the wall clock, in pieces if it was paused part way. 'playing' if it's playing
   * now and hasn't got to the end yet; 'paused' if it's paused part way through, to go on later;
   * null if it wasn't heard (the video jumped into it, or it's older than what's kept).
   */
  heard(line: { start: number; end: number }, padding: number): Pieces | 'playing' | 'paused' | null {
    for (let i = this.runs.length - 1; i >= 0; i--) {
      const run = this.runs[i];
      if (line.start < run.samples[0].media || line.start > last(run).media) continue;
      const pieces: Pieces = [];
      let from = Math.max(run.samples[0].media, line.start - padding);
      for (let cur: Run | undefined = run; cur; ) {
        const end = last(cur);
        if (line.end + padding <= end.media) {
          pieces.push({ from: wallAt(cur, from), to: wallAt(cur, line.end + padding) });
          return pieces;
        }
        pieces.push({ from: wallAt(cur, from), to: end.wall });
        const next = this.runs.find((r) => r.after === cur);
        if (!next) {
          // only the padding after it missing: as much as there is
          if (line.end <= end.media && cur !== this.current) return pieces;
          if (cur === this.current) return 'playing';
          return cur === this.runs[this.runs.length - 1] ? 'paused' : null;
        }
        from = next.samples[0].media;
        cur = next;
      }
    }
    return null;
  }
}

const last = (run: Run) => run.samples[run.samples.length - 1];

/** The wall-clock time [run] was at video time [media]: from the sample before it, playing on at its own speed. */
function wallAt(run: Run, media: number): number {
  let s = run.samples[0];
  for (const sample of run.samples) {
    if (sample.media > media) break;
    s = sample;
  }
  return s.wall + (media - s.media) * 1000;
}
