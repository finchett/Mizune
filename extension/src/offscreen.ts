// Chrome only: runs the extension's own engine in a worker (a service worker can't start one)
// and the installer that puts dictionaries into it,
// and records the tab's audio while a line replays, with the video's part of the tab filmed for
// an animated picture where the page won't let its video be read, or a still taken from it.
// Capturing a tab takes its sound away from the speakers, so it's played back to them as well.
import { FrameCollector } from './animated-webp';
import { engineReady } from './engine-client';
import { runInstaller } from './installs';
import { ANIMATION, blobBase64, encodeStill, meanLuma, StillFormat, TabVideo } from './shared';

new Worker('engine.js', { type: 'module' });

// dictionaries are downloaded and put in from here, so the page that asked can be closed; this
// page has no storage, so the background keeps what's landed
runInstaller({
  ready: () => engineReady(),
  landed: (name, builtIn) => chrome.runtime.sendMessage({ type: 'installLanded', name, builtIn }),
});

let recording: {
  stream: MediaStream; context: AudioContext; recorder: MediaRecorder; chunks: Blob[]; peak: () => number;
  /** Where the video is in the tab, if its picture's recorded too. */
  video?: TabVideo;
  /** A still of it, if one was taken ([grab]). */
  still?: Promise<{ image: string; imageType: string } | null>;
  /** The picture, while it's filmed: stopped, the animation. */
  film?: () => Promise<Blob | null>;
} | null = null;

chrome.runtime.onMessage.addListener((message, _sender, sendResponse) => {
  if (message?.target !== 'offscreen') return false;
  const work = message.type === 'start' ? start(message.streamId, message.video, message.film, message.listen)
    : message.type === 'grab' ? grab(message.format)
    : stop();
  work.then(sendResponse, (e) => sendResponse({ type: 'error', message: String(e?.message ?? e) }));
  return true;
});

async function start(streamId: string, video?: TabVideo, film = false, listen = 1) {
  if (recording) await stop();
  const tab = { chromeMediaSource: 'tab', chromeMediaSourceId: streamId };
  // the tab at its full size, so the video's part of it is as sharp as it's shown
  const width = video && Math.round(video.viewportWidth * video.pixelRatio);
  const height = video && Math.round(video.viewportHeight * video.pixelRatio);
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: { mandatory: tab } as any,
    video: video ? { mandatory: { ...tab, minWidth: width, maxWidth: width, minHeight: height, maxHeight: height, maxFrameRate: 30 } } as any : false,
  });
  const context = new AudioContext();
  const source = context.createMediaStreamSource(stream);
  // the tab's sound goes on being heard, as loud as it was (it's recorded louder, at the video's full volume)
  const heard = context.createGain();
  heard.gain.value = listen;
  source.connect(heard).connect(context.destination);
  const analyser = context.createAnalyser();
  analyser.fftSize = 2048;
  source.connect(analyser);
  const buffer = new Float32Array(analyser.fftSize);
  let peak = 0;
  const timer = setInterval(() => {
    analyser.getFloatTimeDomainData(buffer);
    for (const v of buffer) peak = Math.max(peak, Math.abs(v));
  }, 50);

  const recorder = new MediaRecorder(new MediaStream(stream.getAudioTracks()), { mimeType: 'audio/webm;codecs=opus' });
  const chunks: Blob[] = [];
  recorder.ondataavailable = (e) => chunks.push(e.data);
  recorder.start();
  recording = { stream, context, recorder, chunks, peak: () => (clearInterval(timer), peak), video };
  if (video && film && stream.getVideoTracks().length) recording.film = await filmTab(stream, video);
  return { type: 'recording' };
}

async function stop() {
  const current = recording;
  recording = null;
  if (!current) return { type: 'error', message: 'Nothing was being recorded' };
  await new Promise<void>((resolve) => {
    current.recorder.onstop = () => resolve();
    current.recorder.stop();
  });
  const picture = await current.film?.().catch(() => null);
  const still = await current.still;
  current.stream.getTracks().forEach((t) => t.stop());
  await current.context.close();
  const blob = new Blob(current.chunks, { type: current.recorder.mimeType });
  return {
    type: 'recorded',
    audio: await blobBase64(blob),
    audioType: current.recorder.mimeType,
    peak: current.peak(),
    ...(picture ? { image: await blobBase64(picture), imageType: picture.type } : still ? still : {}),
  };
}

/**
 * Films [video]'s part of the tab's capture, a frame at a time; what it answers
 * stops it and makes the animation.
 */
async function filmTab(stream: MediaStream, video: TabVideo): Promise<() => Promise<Blob | null>> {
  const player = document.createElement('video');
  player.muted = true;
  player.srcObject = new MediaStream(stream.getVideoTracks());
  await player.play();
  const frames = new FrameCollector(ANIMATION.fps, video.height, ANIMATION.quality);
  const started = performance.now();
  // on a timer: this page is never drawn, so a video in it never says when a frame's come
  const take = () => {
    const { videoWidth: width, videoHeight: height } = player;
    if (width && height) {
      // the capture is the page, fitted into the size asked for: where the video is in it
      const scale = Math.min(width / video.viewportWidth, height / video.viewportHeight);
      const left = (width - video.viewportWidth * scale) / 2, top = (height - video.viewportHeight * scale) / 2;
      const r = video.rect;
      const sx = left + r.x * scale, sy = top + r.y * scale, sw = r.width * scale, sh = r.height * scale;
      frames.add(performance.now() - started, sw, sh, (context, w, h) => context.drawImage(player, sx, sy, sw, sh, 0, 0, w, h));
    }
  };
  const timer = setInterval(take, 1000 / ANIMATION.fps / 2);
  return async () => {
    clearInterval(timer);
    const end = performance.now() - started;
    player.pause();
    player.srcObject = null;
    return frames.finish(end);
  };
}

/**
 * A still of the video's part of the tab being recorded, answered once it's taken; it's encoded
 * meanwhile, and comes with the recording. The page has just put Mizune out of the way: the frame
 * after next is surely without it, a frame being on its way already.
 */
async function grab(format: StillFormat) {
  const current = recording;
  const track = current?.stream.getVideoTracks()[0];
  const video = current?.video;
  if (!current || !track || !video || track.readyState !== 'live') return { type: 'error', message: 'no picture recorded' };
  const capture = new (globalThis as any).ImageCapture(track);
  (await capture.grabFrame() as ImageBitmap).close();
  const frame = await capture.grabFrame() as ImageBitmap;
  // the capture is the page, fitted into the size asked for: where the video is in it
  const scale = Math.min(frame.width / video.viewportWidth, frame.height / video.viewportHeight);
  const left = (frame.width - video.viewportWidth * scale) / 2, top = (frame.height - video.viewportHeight * scale) / 2;
  const r = video.rect;
  const x = Math.max(0, left + r.x * scale), y = Math.max(0, top + r.y * scale);
  const width = Math.min(frame.width - x, r.width * scale), height = Math.min(frame.height - y, r.height * scale);
  if (width < 16 || height < 16) {
    frame.close();
    return { type: 'error', message: 'The video is too small for a picture' };
  }
  const canvas = new OffscreenCanvas(Math.round(width), Math.round(height));
  const context = canvas.getContext('2d')!;
  context.drawImage(frame, x, y, width, height, 0, 0, canvas.width, canvas.height);
  frame.close();
  current.still = (async () => {
    if (meanLuma(context.getImageData(0, 0, canvas.width, canvas.height).data) < 3) return null;
    const picture = await encodeStill(canvas, canvas.width, canvas.height, format);
    return { image: picture.image, imageType: picture.type };
  })().catch(() => null);
  return { type: 'grabbed' };
}
