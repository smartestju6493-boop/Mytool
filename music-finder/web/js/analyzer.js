// 소리 풀기(디코딩)와 분석 워커 여러 개를 돌리는 곳.
import { getFile } from './api.js';
import { SAMPLE_RATE } from './mel.js';

const MODELS = {
  encoder: 'discogs-effnet-bsdynamic-1',
  moods: 'mtg_jamendo_moodtheme-discogs-effnet-1',
  happy: 'mood_happy-discogs-effnet-1',
  sad: 'mood_sad-discogs-effnet-1',
  relaxed: 'mood_relaxed-discogs-effnet-1',
  aggressive: 'mood_aggressive-discogs-effnet-1',
  party: 'mood_party-discogs-effnet-1',
};
const VOICE = 'voice_instrumental-discogs-effnet-1';

/** 파일 바이트 → 16kHz 모노 소리. mp3·m4a·flac·ogg·wav·webm 등 브라우저가 아는 형식이면 된다. */
export async function decode(bytes) {
  const context = new OfflineAudioContext(1, 1, SAMPLE_RATE); // 이 샘플레이트로 자동 변환된다
  const buffer = await context.decodeAudioData(bytes);
  const mono = new Float32Array(buffer.length);
  const channels = buffer.numberOfChannels;
  for (let c = 0; c < channels; c++) {
    const from = buffer.getChannelData(c);
    for (let i = 0; i < mono.length; i++) mono[i] += from[i] / channels;
  }
  return mono;
}

export class Analyzer {
  constructor(size = Math.min(6, Math.max(1, Math.floor((navigator.hardwareConcurrency || 4) / 2)))) {
    this.size = size;
    this.idle = [];
    this.waiting = [];
    this.jobs = new Map();
    this.nextId = 1;
    this.hasVoice = false;
  }

  /** 모델을 읽어 워커에 나눠 준다. 첫 워커가 준비되면 끝나고, 나머지는 이어서 준비된다. */
  async start(hasVoice) {
    const files = {};
    await Promise.all(Object.entries(MODELS).map(async ([name, file]) => (files[name] = await getFile(`/models/${file}.onnx`))));
    if (hasVoice) {
      try {
        files.voice = await getFile(`/models/${VOICE}.onnx`);
        this.hasVoice = true;
      } catch {
        /* 보컬 구분만 빠진다 */
      }
    }
    const workers = Array.from({ length: this.size }, () => this.#spawn(files));
    await Promise.any(workers).catch((error) => {
      throw error.errors?.[0] ?? error;
    });
  }

  #spawn(files) {
    return new Promise((resolve, reject) => {
      const worker = new Worker(new URL('./analyzer.worker.js', import.meta.url), { type: 'module' });
      worker.onmessage = ({ data }) => {
        if (data.type === 'ready') {
          this.#free(worker);
          resolve();
        } else if (data.id) {
          const job = this.jobs.get(data.id);
          this.jobs.delete(data.id);
          this.#free(worker);
          if (data.type === 'done') job.resolve(data.record);
          else job.reject(new Error(data.message));
        } else reject(new Error(data.message));
      };
      worker.onerror = (event) => reject(new Error(event.message || 'worker failed'));
      worker.postMessage({ type: 'load', files });
    });
  }

  #free(worker) {
    const next = this.waiting.shift();
    if (next) next(worker);
    else this.idle.push(worker);
  }

  /** 소리 하나를 분석한다. urgent면 줄 맨 앞에 선다. */
  async analyze(audio, urgent = false) {
    const worker = this.idle.pop() ?? (await new Promise((r) => (urgent ? this.waiting.unshift(r) : this.waiting.push(r))));
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      this.jobs.set(id, { resolve, reject });
      worker.postMessage({ type: 'analyze', id, audio }, [audio.buffer]);
    });
  }
}
