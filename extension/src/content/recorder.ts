// Recording the line for a card's audio. Chrome records the whole tab, from the background
// (background.ts and offscreen.ts), once the toolbar button's been clicked on it; till then, and
// in Firefox, which can't record the tab, the video element's own sound is recorded, which
// works for video without DRM (YouTube): Netflix won't give it up.
import { tr } from '../language';
import { api, blobBase64, isGecko, StillFormat, TabVideo, ToBackground } from '../shared';

export interface Recording {
  audio: string;
  audioType: string;
  peak: number;
  /** The tab's picture over the line, animated, when [startRecording] was asked to film it; else the still [Recorder.grab] took. */
  image?: string;
  imageType?: string;
}

export interface Recorder {
  stop(): Promise<Recording>;
  /** A still of the tab's picture as it is, when that's recorded too (Chrome, with a [TabVideo]): true once it's taken. It comes with the recording. */
  grab?(format: StillFormat): Promise<boolean>;
}

/** Why there's no recording, said on the card's notice. */
export class NoAudio extends Error {}

const send = (message: ToBackground) => api.runtime.sendMessage(message);

/**
 * Records the line's sound; with [tabVideo] (Chrome), the video's place in the tab too: filmed
 * with [film], else for stills of it.
 */
export async function startRecording(video: HTMLVideoElement, tabVideo?: TabVideo, film = false, listen = 1, sound?: () => MediaStreamTrack[]): Promise<Recorder> {
  if (isGecko) return startElementRecording(video, sound);
  const started: any = await send({ type: 'recordStart', video: tabVideo, film, listen });
  if (started?.type === 'error') {
    if (started.message === 'needsClick') {
      // without the button's say-so (Mizune's started with it, so this is rare): the video itself, if it lets itself be recorded
      if (!tabVideo && !video.mediaKeys) {
        try {
          return await startElementRecording(video, sound);
        } catch {
          // as if it had been asked for the tab
        }
      }
      throw new NoAudio(tr('Chrome lets Mizune record this tab once its toolbar button’s been clicked here'));
    }
    throw new NoAudio(started.message);
  }
  return {
    async stop() {
      const recorded: any = await send({ type: 'recordStop' });
      if (recorded?.type !== 'recorded') throw new NoAudio(recorded?.message ?? tr('nothing was recorded'));
      return recorded as Recording;
    },
    async grab(format) {
      return (await send({ type: 'recordGrab', format }).catch(() => null) as any)?.type === 'grabbed';
    },
  };
}

/** [sound]: the video's sound as Mizune already has it, if it does, rather than a stream of its own. */
async function startElementRecording(video: HTMLVideoElement, sound?: () => MediaStreamTrack[]): Promise<Recorder> {
  if (video.mediaKeys) throw new NoAudio(tr("Firefox can't record video with DRM"));
  const copies = sound?.() ?? [];
  if (copies.length) return recordTracks(new MediaStream(copies), false);
  // the standard call leaves the sound playing; older Firefox only has its own, which takes it away
  const standard = typeof (video as any).captureStream === 'function';
  const capture = standard ? (video as any).captureStream : (video as any).mozCaptureStream;
  if (!capture) throw new NoAudio(tr("this browser can't record the video"));
  let stream: MediaStream;
  try {
    stream = capture.call(video);
  } catch {
    throw new NoAudio(tr("the site doesn't let its video be recorded"));
  }
  const tracks = stream.getAudioTracks();
  if (!tracks.length) throw new NoAudio(tr('the video has no sound to record'));
  // (its picture isn't wanted)
  stream.getVideoTracks().forEach((t) => t.stop());
  return recordTracks(new MediaStream(tracks), !standard);
}

/** Records [audio]'s sound till stopped, and stops its tracks then; with [playBack], playing it meanwhile too. */
async function recordTracks(audio: MediaStream, playBack: boolean): Promise<Recorder> {
  const stream = audio;
  const context = new AudioContext();
  const source = context.createMediaStreamSource(audio);
  // mozCaptureStream takes the element's sound away from the speakers: play it back
  if (playBack) source.connect(context.destination);
  const analyser = context.createAnalyser();
  analyser.fftSize = 2048;
  source.connect(analyser);
  const buffer = new Float32Array(analyser.fftSize);
  let peak = 0;
  const timer = setInterval(() => {
    analyser.getFloatTimeDomainData(buffer);
    for (const v of buffer) peak = Math.max(peak, Math.abs(v));
  }, 50);
  const recorder = new MediaRecorder(audio);
  const chunks: Blob[] = [];
  recorder.ondataavailable = (e) => chunks.push(e.data);
  recorder.start();
  return {
    async stop() {
      await new Promise<void>((resolve) => {
        recorder.onstop = () => resolve();
        recorder.stop();
      });
      clearInterval(timer);
      stream.getTracks().forEach((t) => t.stop());
      await context.close();
      const blob = new Blob(chunks, { type: recorder.mimeType });
      return { audio: await blobBase64(blob), audioType: recorder.mimeType, peak };
    },
  };
}
