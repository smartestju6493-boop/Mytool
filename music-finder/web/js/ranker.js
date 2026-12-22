// 느낌 비교: 분석 기록을 비교하기 좋은 꼴로 바꾸고, 내 취향과 얼마나 비슷한지 점수를 매긴다.
import { EMB, unpack, fromBase64 } from './record.js';

const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
const logit = (p) => Math.log((p + 0.02) / (1 - p + 0.02));

/** 느낌 축 네 가지. 값은 표준편차 단위(0 = 보통 음악, +1 = 꽤 그런 편). */
export const AXES = ['energy', 'mood', 'tempo', 'texture'];
const AXIS_WEIGHT = { energy: 0.9, mood: 0.7, tempo: 0.3, texture: 0.5 };

// 어쿠스틱한 쪽 / 전자음 쪽으로 보는 스타일
const ACOUSTIC_GROUPS = new Set(['Classical', 'Folk, World, & Country', 'Jazz', 'Blues']);
const ACOUSTIC_ROCK = new Set(['Acoustic', 'Folk Rock', 'Soft Rock']);

export class Ranker {
  constructor(stats, labels) {
    this.stats = stats;
    this.labels = labels;
    this.mean = Float32Array.from(stats.mean);
    this.inv = Float32Array.from(stats.std, (s) => 1 / s);
    const { columns, basis, gain, shift } = stats.tape;
    this.columns = columns;
    this.basis = new Int8Array(fromBase64(basis));
    this.gain = gain;
    // 구멍 높이를 가르는 네 눈금. 보통 음악에서 다섯 높이가 고르게 나오도록 잡는다
    this.edges = shift.map((c) => [c - 0.84, c - 0.25, c + 0.25, c + 0.84]);
    this.electronic = [];
    this.acoustic = [];
    labels.styles.forEach((s, i) => {
      if (s.g === 'Electronic') this.electronic.push([i, 1]);
      else if (s.g === 'Hip Hop') this.electronic.push([i, 0.6]);
      else if (ACOUSTIC_GROUPS.has(s.g) || (s.g === 'Rock' && ACOUSTIC_ROCK.has(s.en))) this.acoustic.push([i, 1]);
    });
  }

  /**
   * 비교 기준점(평균·흩어짐)과 구멍 무늬의 눈금을 지금까지 분석한 곡들에 맞춘다.
   * 처음에는 여러 장르로 미리 재 둔 기본값을 쓰고, 내 곡이 쌓일수록 내 곡 쪽 비중이 커진다.
   */
  calibrate(songs) {
    const n = songs.length;
    if (n < 60) return;
    const sum = new Float64Array(EMB);
    const sq = new Float64Array(EMB);
    const v = new Float32Array(EMB);
    const step = Math.max(1, Math.floor(n / 3000));
    const used = [];
    for (let k = 0; k < n; k += step) used.push(songs[k]);
    for (const song of used) {
      unit(new Int8Array(song.buffer, song.offset, EMB), v);
      for (let i = 0; i < EMB; i++) {
        sum[i] += v[i];
        sq[i] += v[i] * v[i];
      }
    }
    const mine = Math.min(used.length, 600);
    const base = 300;
    for (let i = 0; i < EMB; i++) {
      const m = sum[i] / used.length;
      const variance = Math.max(1e-10, sq[i] / used.length - m * m);
      const [m0, v0] = [this.stats.mean[i], this.stats.std[i] ** 2];
      const mean = (base * m0 + mine * m) / (base + mine);
      // 두 무리를 합쳤을 때의 흩어짐
      const spread = (base * (v0 + (m0 - mean) ** 2) + mine * (variance + (m - mean) ** 2)) / (base + mine);
      this.mean[i] = mean;
      this.inv[i] = 1 / Math.sqrt(spread);
    }
    const heights = Array.from({ length: this.columns }, () => []);
    for (const song of used.slice(0, 800)) {
      const at = this.columnHeights(this.standard(new Int8Array(song.buffer, song.offset, EMB)));
      heights.forEach((list, c) => list.push(at[c]));
    }
    this.edges = heights.map((list) => {
      list.sort((a, b) => a - b);
      return [0.2, 0.4, 0.6, 0.8].map((q) => list[Math.floor(list.length * q)]);
    });
  }

  /** 소리 지문을 기준점에서 얼마나 벗어났는지로 바꾸고 길이를 1로 맞춘다. */
  standard(emb) {
    const vec = new Float32Array(EMB);
    unit(emb, vec);
    let s = 0;
    for (let i = 0; i < EMB; i++) {
      vec[i] = (vec[i] - this.mean[i]) * this.inv[i];
      s += vec[i] * vec[i];
    }
    s = 1 / (Math.sqrt(s) || 1);
    for (let i = 0; i < EMB; i++) vec[i] *= s;
    return vec;
  }

  columnHeights(vec) {
    const out = new Float32Array(this.columns);
    for (let c = 0; c < this.columns; c++) {
      let s = 0;
      for (let i = 0, at = c * EMB; i < EMB; i++) s += vec[i] * this.basis[at + i];
      out[c] = s * this.gain[c];
    }
    return out;
  }

  /** 분석 기록 → 비교용 값. */
  prepare(buffer, offset = 0) {
    const r = unpack(buffer, offset);
    const vec = this.standard(r.emb);
    const feel = this.feel(r);
    const edges = this.edges;
    // 무늬와 이름표는 화면에 보여줄 곡만 필요해서 처음 쓸 때 만든다
    let tape;
    let tags;
    const ranker = this;
    return {
      vec,
      feel,
      numbers: r.numbers,
      get tape() {
        return (tape ??= Uint8Array.from(ranker.columnHeights(vec), (h, c) => edges[c].filter((e) => h >= e).length));
      },
      get tags() {
        return (tags ??= ranker.tags(r, feel));
      },
    };
  }

  feel(r) {
    const z = (name, value) => (value - this.stats.num[name][0]) / this.stats.num[name][1];
    const n = r.numbers;
    const energy =
      0.5 * z('aggressive', logit(n.aggressive)) + 0.7 * z('party', logit(n.party)) - 0.8 * z('relaxed', logit(n.relaxed)) +
      0.8 * z('flux', n.flux) + 0.4 * z('loud', n.loud);
    const mood = z('happy', logit(n.happy)) - z('sad', logit(n.sad));
    const sum = (list) => list.reduce((s, [i, w]) => s + r.styles[i] * w, 0);
    const texture = Math.log((sum(this.electronic) + 0.08) / (sum(this.acoustic) + 0.08));
    return {
      energy: clamp(z('energy', energy), -3, 3),
      mood: clamp(z('mood', mood), -3, 3),
      tempo: n.bpm ? clamp(Math.log2(n.bpm / 110) / 0.35, -3, 3) : 0,
      texture: clamp(z('electronic', texture), -3, 3),
    };
  }

  /** 스타일과 느낌을 나타내는 말. feel은 이 곡의 느낌 축 값. */
  tags(r, feel) {
    const styles = [...r.styles.keys()].sort((a, b) => r.styles[b] - r.styles[a]).slice(0, 6)
      .filter((i, rank) => rank === 0 || r.styles[i] >= 0.07)
      .map((i) => ({ ...this.labels.styles[i], p: r.styles[i] }));

    // 정확도가 높은 모델(잔잔함·신남·강렬함·슬픔·밝음)로 먼저 말하고, 뚜렷한 분위기를 두 개까지 덧붙인다
    const n = r.numbers;
    const moods = [];
    if (n.aggressive > 0.6 && feel.energy > 0.2) moods.push('강렬한');
    else if (feel.energy > 0.9) moods.push(n.party > 0.55 ? '신나는' : '에너지 넘치는');
    else if (feel.energy < -0.7) moods.push('잔잔한');
    if (feel.mood < -0.7) moods.push('쓸쓸한');
    else if (feel.mood > 0.9 && !moods.includes('강렬한')) moods.push('밝은');
    const high = this.stats.moodHigh;
    const extra = [...r.moods.keys()]
      .filter((i) => this.labels.moods[i].ko && r.moods[i] > Math.max(0.045, high[i]))
      .sort((a, b) => r.moods[b] / high[b] - r.moods[a] / high[a])
      .map((i) => this.labels.moods[i]);
    const words = extra.filter((m) => !moods.includes(m.ko)).slice(0, 2);
    return { styles, moods: [...moods, ...words.map((m) => m.ko)], moodWords: extra.slice(0, 3).map((m) => m.en) };
  }
}

/** 길이가 1이 되게 맞춘다. */
function unit(from, to) {
  let s = 0;
  for (let i = 0; i < EMB; i++) s += from[i] * from[i];
  s = 1 / (Math.sqrt(s) || 1);
  for (let i = 0; i < EMB; i++) to[i] = from[i] * s;
}

export function dot(a, b) {
  let s = 0;
  for (let i = 0; i < a.length; i++) s += a[i] * b[i];
  return s;
}

/**
 * 내 취향 하나를 '목표'로 만든다.
 * seeds: 들려준 곡, likes: 좋아요한 곡, dislikes: 별로인 곡 (모두 prepare 결과)
 * dials: 느낌 조절 {energy, mood, tempo, texture} -2~2
 */
export function makeTarget({ seeds, likes = [], dislikes = [], dials = {} }) {
  const plus = [...seeds.map((p) => [p, 1]), ...likes.map((p) => [p, 0.6])];
  if (!plus.length) return null;
  const center = new Float32Array(EMB);
  const feel = { energy: 0, mood: 0, tempo: 0, texture: 0 };
  let total = 0;
  for (const [p, w] of plus) {
    for (let i = 0; i < EMB; i++) center[i] += p.vec[i] * w;
    for (const a of AXES) feel[a] += p.feel[a] * w;
    total += w;
  }
  const size = Math.sqrt(dot(center, center)) || 1;
  for (let i = 0; i < EMB; i++) center[i] /= size;
  let turned = 0;
  for (const a of AXES) {
    const dial = dials[a] || 0;
    feel[a] = feel[a] / total + dial * 0.8;
    turned += Math.abs(dial);
  }
  return {
    center,
    feel,
    dials,
    plus: plus.map(([p]) => p),
    minus: dislikes,
    feelWeight: Math.min(0.55, 0.15 + 0.1 * turned), // 조절할수록 느낌 축을 더 따진다
  };
}

/** 빠르기는 두 배·절반으로 잡히기 쉬워서 그 경우 거리를 줄여 준다. */
function tempoGap(a, b) {
  const octave = 1 / 0.35;
  const d = Math.abs(a - b);
  return Math.min(d, Math.abs(d - octave) + 0.7);
}

/** 소리만 견준 점수. 들려준 곡·좋아요·별로가 그대로면 값도 그대로라서 한 번만 계산하면 된다. */
export function soundScore(target, item) {
  const center = dot(target.center, item.vec);
  let near = -1;
  for (const p of target.plus) if (p !== item) near = Math.max(near, dot(p.vec, item.vec)); // 좋아요한 곡 자신은 뺀다
  if (near < -0.99) near = center;
  let bad = -1;
  for (const m of target.minus) bad = Math.max(bad, dot(m.vec, item.vec));
  return {
    sound: target.plus.length > 1 ? 0.5 * center + 0.5 * near : near,
    // 좋아한 곡보다 별로인 곡에 더 가까우면 그만큼 깎는다
    penalty: 0.6 * Math.max(0, bad - near + 0.03),
  };
}

/** 소리 점수에 느낌 축(에너지·기분·빠르기·소리결)을 더한 최종 점수. */
export function score(target, item, { sound, penalty } = soundScore(target, item)) {
  let gap = 0;
  for (const a of AXES) {
    const d = a === 'tempo' ? tempoGap(item.feel.tempo, target.feel.tempo) : item.feel[a] - target.feel[a];
    gap += AXIS_WEIGHT[a] * (1 + Math.abs(target.dials[a] || 0)) * d * d;
  }
  const w = target.feelWeight;
  return (1 - w) * sound + w * Math.exp(-0.5 * gap) - penalty;
}

/** 점수 → 화면에 보여줄 0~99. 아무 곡이나 고르면 보통 20~40, 80이 넘으면 꽤 비슷하다. */
export const percent = (s) => Math.round(clamp(99 / (1 + Math.exp(-(s - 0.27) / 0.12)), 1, 99));

/** 두 무늬에서 구멍 위치가 같은 칸. */
export const sameHoles = (a, b) => Array.from(a, (v, i) => v === b[i]);

/** 여러 곡을 묶어서 한마디로: { moods: ['잔잔한', …], styles: [{ko, …}, …] } */
export function summarize(items) {
  const styles = new Map();
  const moods = new Map();
  for (const { tags } of items) {
    for (const s of tags.styles) {
      const known = styles.get(s.ko) || { ...s, p: 0 };
      known.p += s.p / items.length;
      styles.set(s.ko, known);
    }
    tags.moods.forEach((m, i) => moods.set(m, (moods.get(m) || 0) + 1 - i * 0.1));
  }
  const need = items.length > 2 ? items.length * 0.4 : 0;
  return {
    styles: [...styles.values()].sort((a, b) => b.p - a.p).slice(0, 3),
    moods: [...moods.entries()].filter(([, n]) => n >= need).sort((a, b) => b[1] - a[1]).slice(0, 3).map(([m]) => m),
  };
}

export const phrase = ({ moods, styles }) => [moods.slice(0, 2).join(', '), styles[0]?.ko || '음악'].filter(Boolean).join(' ');
