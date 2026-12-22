// 16kHz 모노 소리 → 로그 멜 스펙트로그램.
// Discogs-EffNet이 학습할 때 쓴 전처리(Essentia의 TensorflowInputMusiCNN)와 같은 값이 나와야 한다.
//   프레임 512, 홉 256, 대칭 Hann 창, 파워 스펙트럼, Slaney 멜 96밴드(0~8000Hz), log10(1 + 10000·x)

export const SAMPLE_RATE = 16000;
export const FRAME = 512;
export const HOP = 256;
export const BANDS = 96;
export const PATCH = 128;           // 모델 입력 한 조각 = 128프레임 ≈ 2.05초
export const FPS = SAMPLE_RATE / HOP; // 62.5

const BINS = FRAME / 2 + 1;

// ── Slaney 멜 눈금 ─────────────────────────────────────────
const LOG_STEP = Math.log(6.4) / 27;
const hzToMel = (hz) => (hz < 1000 ? (hz * 3) / 200 : 15 + Math.log(hz / 1000) / LOG_STEP);
const melToHz = (mel) => (mel < 15 ? (mel * 200) / 3 : 1000 * Math.exp((mel - 15) * LOG_STEP));

function buildFilters() {
  const edges = new Float64Array(BANDS + 2);
  const top = hzToMel(SAMPLE_RATE / 2);
  for (let i = 0; i < edges.length; i++) edges[i] = melToHz((top * i) / (BANDS + 1));
  const binHz = SAMPLE_RATE / FRAME;
  const filters = [];
  for (let b = 0; b < BANDS; b++) {
    const [left, mid, right] = [edges[b], edges[b + 1], edges[b + 2]];
    const first = Math.max(0, Math.ceil(left / binHz));
    const last = Math.min(BINS - 1, Math.floor(right / binHz));
    const weights = [];
    for (let k = first; k <= last; k++) {
      const hz = k * binHz;
      const w = hz <= mid ? (hz - left) / (mid - left) : (right - hz) / (right - mid);
      // 삼각형 넓이가 1이 되게 정규화 (unit_tri)
      weights.push(Math.max(0, w) * (2 / (right - left)));
    }
    filters.push({ first, weights: Float64Array.from(weights) });
  }
  return filters;
}

const FILTERS = buildFilters();

const WINDOW = new Float64Array(FRAME);
for (let i = 0; i < FRAME; i++) WINDOW[i] = 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / (FRAME - 1));

// ── 512점 FFT (radix-2) ───────────────────────────────────
const REV = new Uint16Array(FRAME);
for (let i = 0, bits = Math.log2(FRAME); i < FRAME; i++) {
  let r = 0;
  for (let b = 0; b < bits; b++) if (i & (1 << b)) r |= 1 << (bits - 1 - b);
  REV[i] = r;
}
const COS = new Float64Array(FRAME / 2);
const SIN = new Float64Array(FRAME / 2);
for (let i = 0; i < FRAME / 2; i++) {
  COS[i] = Math.cos((2 * Math.PI * i) / FRAME);
  SIN[i] = Math.sin((2 * Math.PI * i) / FRAME);
}

function fft(re, im) {
  for (let size = 2; size <= FRAME; size *= 2) {
    const half = size / 2;
    const step = FRAME / size;
    for (let start = 0; start < FRAME; start += size) {
      for (let j = 0, t = 0; j < half; j++, t += step) {
        const a = start + j;
        const b = a + half;
        const wr = COS[t];
        const wi = -SIN[t];
        const xr = re[b] * wr - im[b] * wi;
        const xi = re[b] * wi + im[b] * wr;
        re[b] = re[a] - xr;
        im[b] = im[a] - xi;
        re[a] += xr;
        im[a] += xi;
      }
    }
  }
}

/** 프레임 수 × 96 크기의 로그 멜 값(행 우선)을 돌려준다. */
export function melSpectrogram(audio) {
  const frames = Math.ceil(audio.length / HOP) + 1;
  const out = new Float32Array(frames * BANDS);
  const re = new Float64Array(FRAME);
  const im = new Float64Array(FRAME);
  const power = new Float64Array(BINS);
  for (let f = 0; f < frames; f++) {
    const start = f * HOP - FRAME / 2; // 프레임 중심이 f·HOP
    for (let i = 0; i < FRAME; i++) {
      const s = audio[start + i];
      re[REV[i]] = s === undefined ? 0 : s * WINDOW[i];
    }
    im.fill(0);
    fft(re, im);
    for (let k = 0; k < BINS; k++) power[k] = re[k] * re[k] + im[k] * im[k];
    for (let b = 0; b < BANDS; b++) {
      const { first, weights } = FILTERS[b];
      let e = 0;
      for (let w = 0; w < weights.length; w++) e += power[first + w] * weights[w];
      out[f * BANDS + b] = Math.log10(1 + 10000 * e);
    }
  }
  return { data: out, frames };
}
