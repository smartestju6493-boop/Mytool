// 로그 멜에서 바로 계산하는 특징: 음량, 변화량(타격감), 밝기, 빠르기(BPM).
import { BANDS, FPS } from './mel.js';

const MIN_BPM = 55;
const MAX_BPM = 200;

/** 소리가 갑자기 커지는 정도(온셋)를 프레임마다 구한다. */
function onsetCurve(mel, frames) {
  const on = new Float32Array(frames);
  for (let t = 2; t < frames; t++) {
    let s = 0;
    for (let b = 0; b < BANDS; b++) {
      const d = mel[t * BANDS + b] - 0.5 * (mel[(t - 1) * BANDS + b] + mel[(t - 2) * BANDS + b]);
      if (d > 0) s += d;
    }
    on[t] = s / BANDS;
  }
  return on;
}

/** 앞뒤 0.6초 평균을 빼서 큰 흐름을 없애고 박자만 남긴다. */
function flatten(on) {
  const n = on.length;
  const r = Math.round(0.6 * FPS);
  const sum = new Float64Array(n + 1);
  for (let i = 0; i < n; i++) sum[i + 1] = sum[i] + on[i];
  const out = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const a = Math.max(0, i - r);
    const b = Math.min(n, i + r + 1);
    out[i] = Math.max(0, on[i] - (sum[b] - sum[a]) / (b - a));
  }
  return out;
}

export function estimateTempo(on) {
  const x = flatten(on);
  const n = x.length;
  const maxLag = Math.ceil((60 / MIN_BPM) * FPS) * 4 + 2;
  if (n < maxLag * 1.2) return { bpm: 0, beat: 0 };
  const ac = new Float64Array(maxLag + 1);
  for (let lag = 0; lag <= maxLag; lag++) {
    let s = 0;
    for (let i = lag; i < n; i++) s += x[i] * x[i - lag];
    ac[lag] = s / (n - lag);
  }
  if (!(ac[0] > 0)) return { bpm: 0, beat: 0 };
  const at = (lag) => {
    const i = Math.floor(lag);
    const f = lag - i;
    return i + 1 <= maxLag ? (ac[i] * (1 - f) + ac[i + 1] * f) / ac[0] : 0;
  };
  // 박자 간격의 1·2·3·4배에서도 소리가 겹치는지 함께 본다. 110BPM 근처를 조금 더 믿는다.
  let best = 0;
  let bestScore = -1;
  for (let bpm = MIN_BPM; bpm <= MAX_BPM; bpm += 0.5) {
    const lag = (60 / bpm) * FPS;
    const comb = at(lag) + 0.7 * at(lag * 2) + 0.4 * at(lag * 3) + 0.5 * at(lag * 4);
    const prior = Math.exp(-0.5 * (Math.log2(bpm / 112) / 0.75) ** 2);
    const score = comb * prior;
    if (score > bestScore) {
      bestScore = score;
      best = bpm;
    }
  }
  return { bpm: best, beat: Math.max(0, at((60 / best) * FPS)) };
}

export function describe(mel, frames) {
  let total = 0;
  const bands = new Float64Array(BANDS);
  for (let t = 0; t < frames; t++) {
    for (let b = 0; b < BANDS; b++) bands[b] += mel[t * BANDS + b];
  }
  let weighted = 0;
  for (let b = 0; b < BANDS; b++) {
    total += bands[b];
    weighted += bands[b] * b;
  }
  const on = onsetCurve(mel, frames);
  let flux = 0;
  for (let t = 2; t < frames; t++) flux += on[t];
  const { bpm, beat } = estimateTempo(on);
  return {
    loud: total / (frames * BANDS),
    flux: flux / Math.max(1, frames - 2),
    bright: total > 0 ? weighted / total : 0,
    bpm,
    beat,
  };
}
