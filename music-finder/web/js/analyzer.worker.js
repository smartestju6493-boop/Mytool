// 소리 → 음악 모델 → 분석 기록. 화면이 멈추지 않도록 별도 스레드에서 돈다.
import * as ort from '../vendor/ort/ort.wasm.min.mjs';
import { melSpectrogram, BANDS, PATCH, SAMPLE_RATE } from './mel.js';
import { describe } from './features.js';
import { pack, EMB, STYLES, MOODS } from './record.js';

const BATCH = 8;
const MAX_PATCHES = 120; // 긴 파일은 고르게 120조각(약 4분)만 본다

// 분위기 모델의 두 출력 중 '그렇다'가 몇 번째인지 (Essentia 모델 설명 파일 기준)
const HEADS = { happy: 0, sad: 1, relaxed: 1, aggressive: 0, party: 1, voice: 1 };

let encoder = null;
let moodHead = null;
const heads = {};

async function load(files) {
  ort.env.wasm.numThreads = 1; // 스레드 대신 워커를 여러 개 띄운다
  ort.env.wasm.wasmPaths = new URL('../vendor/ort/', import.meta.url).href;
  const open = (bytes) => ort.InferenceSession.create(new Uint8Array(bytes), { executionProviders: ['wasm'] });
  encoder = await open(files.encoder);
  moodHead = await open(files.moods);
  for (const name of Object.keys(HEADS)) if (files[name]) heads[name] = await open(files[name]);
}

async function analyze(audio) {
  const { data: mel, frames } = melSpectrogram(audio);
  let total = Math.floor(frames / PATCH);
  if (total < 1) throw new Error('too-short');
  // 조각 시작 위치. 소리가 거의 없는 조각은 뺀다
  const starts = [];
  for (let p = 0; p < total; p++) {
    let s = 0;
    for (let i = p * PATCH * BANDS; i < (p + 1) * PATCH * BANDS; i++) s += mel[i];
    if (s / (PATCH * BANDS) > 0.05) starts.push(p * PATCH);
  }
  if (!starts.length) throw new Error('silent');
  const step = Math.max(1, starts.length / MAX_PATCHES);
  const picked = [];
  for (let i = 0; i < starts.length && picked.length < MAX_PATCHES; i += step) picked.push(starts[Math.floor(i)]);

  const emb = new Float32Array(EMB);
  const styles = new Float32Array(STYLES);
  const moods = new Float32Array(MOODS);
  const answer = Object.fromEntries(Object.keys(HEADS).map((n) => [n, 0]));
  const add = (sum, from, rows) => {
    for (let r = 0, i = 0; r < rows; r++) for (let k = 0; k < sum.length; k++, i++) sum[k] += from[i];
  };
  for (let at = 0; at < picked.length; at += BATCH) {
    const rows = Math.min(BATCH, picked.length - at);
    const input = new Float32Array(rows * PATCH * BANDS);
    for (let r = 0; r < rows; r++) {
      const s = picked[at + r] * BANDS;
      input.set(mel.subarray(s, s + PATCH * BANDS), r * PATCH * BANDS);
    }
    const out = await encoder.run({ melspectrogram: new ort.Tensor('float32', input, [rows, PATCH, BANDS]) });
    add(emb, out.embeddings.data, rows);
    add(styles, out.activations.data, rows);
    const feed = { embeddings: new ort.Tensor('float32', out.embeddings.data, [rows, EMB]) };
    add(moods, (await moodHead.run(feed)).activations.data, rows);
    for (const [name, head] of Object.entries(heads)) {
      const two = (await head.run(feed)).activations.data;
      for (let r = 0; r < rows; r++) answer[name] += two[r * 2 + HEADS[name]];
    }
  }
  const n = picked.length;
  for (const sum of [emb, styles, moods]) for (let i = 0; i < sum.length; i++) sum[i] /= n;
  for (const name of Object.keys(answer)) answer[name] = heads[name] ? answer[name] / n : -1;
  const numbers = { ...answer, ...describe(mel, frames), seconds: audio.length / SAMPLE_RATE };
  return pack({ emb, styles, moods, numbers });
}

self.onmessage = async ({ data }) => {
  try {
    if (data.type === 'load') {
      await load(data.files);
      self.postMessage({ type: 'ready' });
    } else {
      const record = await analyze(data.audio);
      self.postMessage({ type: 'done', id: data.id, record }, [record]);
    }
  } catch (error) {
    self.postMessage({ type: 'error', id: data.id, message: String(error?.message ?? error) });
  }
};
