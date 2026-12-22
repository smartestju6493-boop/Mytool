// 한 곡을 분석한 결과를 1784바이트로 묶고 푼다. app/store.py의 FEATURE_BYTES와 크기가 같아야 한다.
//   0    소리 지문 1280개 (int8)
//   1280 스타일 400개 (제곱근을 0~255로)
//   1680 분위기 56개 (제곱근을 0~255로)
//   1736 숫자 12개 (float32)

export const EMB = 1280;
export const STYLES = 400;
export const MOODS = 56;
export const NUMBERS = [
  'happy', 'sad', 'relaxed', 'aggressive', 'party', 'voice', // 0~1. voice는 모델이 없으면 -1
  'loud', 'flux', 'bright', 'bpm', 'beat', 'seconds',
];
const NUM_AT = EMB + STYLES + MOODS;
export const RECORD_BYTES = NUM_AT + NUMBERS.length * 4;

export function pack({ emb, styles, moods, numbers }) {
  const buffer = new ArrayBuffer(RECORD_BYTES);
  const e = new Int8Array(buffer, 0, EMB);
  let top = 1e-9;
  for (const v of emb) top = Math.max(top, Math.abs(v));
  for (let i = 0; i < EMB; i++) e[i] = Math.round((emb[i] / top) * 127);
  const root = (from, at, n) => {
    const out = new Uint8Array(buffer, at, n);
    for (let i = 0; i < n; i++) out[i] = Math.round(Math.sqrt(Math.min(1, Math.max(0, from[i]))) * 255);
  };
  root(styles, EMB, STYLES);
  root(moods, EMB + STYLES, MOODS);
  const f = new Float32Array(buffer, NUM_AT, NUMBERS.length);
  NUMBERS.forEach((name, i) => (f[i] = numbers[name] ?? 0));
  return buffer;
}

/** buffer 안 offset 위치의 기록 하나를 읽는다. 지문(emb)은 복사하지 않고 그대로 가리킨다. */
export function unpack(buffer, offset = 0) {
  const f = new DataView(buffer, offset + NUM_AT, NUMBERS.length * 4);
  const numbers = {};
  NUMBERS.forEach((name, i) => (numbers[name] = f.getFloat32(i * 4, true)));
  const back = (at, n) => {
    const from = new Uint8Array(buffer, offset + at, n);
    const out = new Float32Array(n);
    for (let i = 0; i < n; i++) out[i] = (from[i] / 255) ** 2;
    return out;
  };
  return {
    emb: new Int8Array(buffer, offset, EMB),
    styles: back(EMB, STYLES),
    moods: back(EMB + STYLES, MOODS),
    numbers,
  };
}

export function toBase64(buffer) {
  const bytes = new Uint8Array(buffer);
  let s = '';
  for (let i = 0; i < bytes.length; i += 8192) s += String.fromCharCode(...bytes.subarray(i, i + 8192));
  return btoa(s);
}

export function fromBase64(text) {
  const s = atob(text);
  const bytes = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) bytes[i] = s.charCodeAt(i);
  return bytes.buffer;
}
