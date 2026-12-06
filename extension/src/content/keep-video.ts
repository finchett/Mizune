// A video the page lets be read (YouTube, not Netflix's DRM): its own sound and picture, kept as
// it plays (kept.ts), with nothing asked and nothing shown. Its stream is the element's, so
// Mizune's subtitles over it aren't in the picture, and the sound still plays as it did.
import { Kept } from '../kept';
import { ANIMATION } from '../shared';

/** How much later the element's sound comes here than it played it, in milliseconds. */
const STREAM_LAG = 0;

/** Chrome's reader of a track's sound as it comes, piece by piece (not in TypeScript's own types yet). */
declare const MediaStreamTrackProcessor: { new (init: { track: MediaStreamTrack }): { readable: ReadableStream<any> } } | undefined;

export class KeptVideo {
  /** What's kept, once the first sound's come (which says its rate). */
  kept: Kept | null = null;
  private stream: MediaStream;
  private readers = new Map<string, ReadableStreamDefaultReader<any>>();
  private timer: number;
  private canvas: OffscreenCanvas | null = null;
  private stopped = false;

  /** Keeps [video] from now on; null if the page won't let it be (DRM, or no stream to take). */
  static start(video: HTMLVideoElement, height: number): KeptVideo | null {
    // the standard call, which leaves the sound playing (Firefox has only its own, which doesn't)
    if (video.mediaKeys || typeof (video as any).captureStream !== 'function' || typeof MediaStreamTrackProcessor !== 'function') return null;
    try {
      return new KeptVideo(video, (video as any).captureStream(), height);
    } catch {
      return null;
    }
  }

  private constructor(readonly video: HTMLVideoElement, stream: MediaStream, private readonly height: number) {
    this.stream = stream;
    // a new source (the next video, an advert) brings new tracks
    for (const track of stream.getAudioTracks()) this.listen(track);
    stream.addEventListener('addtrack', (e) => {
      if (e.track.kind === 'audio') this.listen(e.track);
    });
    this.timer = window.setInterval(() => this.look(), 1000 / ANIMATION.fps);
  }

  /** Reads [track]'s sound as it comes, into what's kept, till it ends. */
  private listen(track: MediaStreamTrack) {
    if (this.readers.has(track.id) || !MediaStreamTrackProcessor) return;
    const reader = new MediaStreamTrackProcessor({ track }).readable.getReader();
    this.readers.set(track.id, reader);
    void (async () => {
      try {
        for (;;) {
          const { value: data, done } = await reader.read();
          if (done || this.stopped) break;
          try {
            this.hear(data);
          } finally {
            data.close();
          }
        }
      } catch {
        // the track ended, or was stopped
      } finally {
        this.readers.delete(track.id);
      }
    })();
  }

  /** One piece of sound (an AudioData): its first two channels, as floats. */
  private hear(data: any) {
    const frames: number = data.numberOfFrames, channels: number = data.numberOfChannels;
    if (!frames) return;
    this.kept ??= new Kept(data.sampleRate, STREAM_LAG);
    const channel = (index: number) => {
      const out = new Float32Array(frames);
      // planar float is asked for, whatever it came as
      data.copyTo(out, { planeIndex: index, format: 'f32-planar' });
      return out;
    };
    const left = channel(0);
    this.kept.hear(left, channels > 1 ? channel(1) : left);
  }

  /** A still of the video as it is, while it plays. */
  private look() {
    const { video, kept } = this;
    if (!kept || video.paused || video.readyState < 2 || !video.videoWidth || !video.videoHeight) return;
    const scale = Math.min(1, this.height / video.videoHeight);
    const w = Math.max(2, Math.round(video.videoWidth * scale)), h = Math.max(2, Math.round(video.videoHeight * scale));
    if (!this.canvas || this.canvas.width !== w || this.canvas.height !== h) this.canvas = new OffscreenCanvas(w, h);
    const context = this.canvas.getContext('2d')!;
    context.imageSmoothingQuality = 'high';
    try {
      context.drawImage(video, 0, 0, w, h);
    } catch {
      return;
    }
    kept.see(this.canvas, ANIMATION.quality);
  }

  /**
   * Copies of the video's sound as it comes, to record it otherwise: stopped when done with, they
   * leave what's kept going (stopping a second stream of the video's own would end this one's too).
   */
  soundCopies(): MediaStreamTrack[] {
    return this.stream.getAudioTracks().filter((t) => t.readyState === 'live').map((t) => t.clone());
  }

  stop() {
    this.stopped = true;
    clearInterval(this.timer);
    for (const reader of this.readers.values()) void reader.cancel().catch(() => {});
    this.stream.getTracks().forEach((t) => t.stop());
  }
}
