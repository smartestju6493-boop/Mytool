// 들려주기: PC에서 나오는 소리(탭·화면 공유) 또는 마이크를 16kHz 모노로 받는다.
import { SAMPLE_RATE } from './mel.js';

export class CaptureError extends Error {
  constructor(code, message) {
    super(message);
    this.code = code; // cancelled, no-audio, blocked, unsupported
  }
}

const RAW = { echoCancellation: false, noiseSuppression: false, autoGainControl: false };

async function openStream(source) {
  if (source === 'mic') {
    try {
      return await navigator.mediaDevices.getUserMedia({ audio: RAW });
    } catch (error) {
      if (error.name === 'NotFoundError') throw new CaptureError('no-audio', '마이크를 찾지 못했어요. 마이크를 연결하고 다시 해 주세요.');
      throw new CaptureError('blocked', '마이크를 쓸 수 없어요. 주소창 왼쪽 아이콘에서 마이크를 허용해 주세요.');
    }
  }
  if (!navigator.mediaDevices.getDisplayMedia) {
    throw new CaptureError('unsupported', '이 브라우저는 PC 소리를 들을 수 없어요. Chrome이나 Edge로 열어 주세요.');
  }
  let stream;
  // 공유할 탭을 고른 뒤에도 이 화면에 머물러서 듣는 모습을 볼 수 있게 한다
  const controller = 'CaptureController' in window ? new CaptureController() : undefined;
  controller?.setFocusBehavior?.('no-focus-change');
  try {
    stream = await navigator.mediaDevices.getDisplayMedia({
      ...(controller && { controller }),
      video: true, // 소리만 고를 수는 없어서 화면도 함께 받지만 쓰지 않는다
      audio: { ...RAW, suppressLocalAudioPlayback: false },
      systemAudio: 'include',
      selfBrowserSurface: 'exclude',
      surfaceSwitching: 'exclude',
    });
  } catch (error) {
    if (error.name === 'NotAllowedError') throw new CaptureError('cancelled', '공유를 취소했어요.');
    throw new CaptureError('blocked', `소리를 받지 못했어요. (${error.name})`);
  }
  if (!stream.getAudioTracks().length) {
    stream.getTracks().forEach((t) => t.stop());
    throw new CaptureError('no-audio', '소리 없이 화면만 공유됐어요. 공유 창에서 ‘탭 오디오도 공유’ 또는 ‘시스템 오디오도 공유’를 켜 주세요.');
  }
  return stream;
}

/**
 * 듣기를 시작한다. 돌려주는 객체:
 *   seconds   지금까지 들은 시간
 *   audio()   지금까지 들은 소리 전체 (마지막 n초만도 가능)
 *   spectrum  화면 그리기용 AnalyserNode
 *   stop()    듣기를 끝낸다
 *   onend     공유가 밖에서 끊겼을 때 불린다
 */
export async function listen(source) {
  const stream = await openStream(source);
  const context = new AudioContext({ sampleRate: SAMPLE_RATE });
  await context.audioWorklet.addModule(new URL('./pcm-worklet.js', import.meta.url));
  if (context.state === 'suspended') await context.resume();
  const input = context.createMediaStreamSource(new MediaStream(stream.getAudioTracks()));
  const spectrum = new AnalyserNode(context, { fftSize: 2048, smoothingTimeConstant: 0.5, minDecibels: -80, maxDecibels: -20 });
  const pcm = new AudioWorkletNode(context, 'pcm', { numberOfInputs: 1, numberOfOutputs: 1 });
  const mute = new GainNode(context, { gain: 0 }); // 스피커로 다시 내보내지 않는다
  input.connect(spectrum);
  input.connect(pcm).connect(mute).connect(context.destination);

  const blocks = [];
  let samples = 0;
  let peak = 0;
  const session = {
    spectrum,
    onend: null,
    get seconds() {
      return samples / SAMPLE_RATE;
    },
    /** 지금까지 가장 컸던 소리. 0에 가까우면 아무 소리도 안 들어온 것. */
    get peak() {
      return peak;
    },
    audio(lastSeconds = Infinity) {
      const want = Math.min(samples, Math.floor(lastSeconds * SAMPLE_RATE));
      const out = new Float32Array(want);
      let at = want;
      for (let i = blocks.length - 1; i >= 0 && at > 0; i--) {
        const b = blocks[i];
        const n = Math.min(at, b.length);
        out.set(b.subarray(b.length - n), at - n);
        at -= n;
      }
      return out;
    },
    stop() {
      session.onend = null;
      pcm.port.onmessage = null;
      stream.getTracks().forEach((t) => t.stop());
      if (context.state !== 'closed') context.close();
    },
  };
  pcm.port.onmessage = ({ data }) => {
    blocks.push(data);
    samples += data.length;
    for (let i = 0; i < data.length; i += 4) peak = Math.max(peak, Math.abs(data[i]));
  };
  for (const track of stream.getTracks()) track.addEventListener('ended', () => session.onend?.());
  return session;
}
