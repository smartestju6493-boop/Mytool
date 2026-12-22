// 추천 후보를 찾아 하나씩 들어 보는 과정.
//   1) 들려준 곡의 가수와 비슷한 가수들, 느낌이 맞는 재생목록에서 후보를 모은다
//   2) 후보의 30초 미리듣기를 분석한다
//   3) 가장 비슷했던 곡의 가수 쪽으로 한 걸음 더 들어가서 되풀이한다
import { postJson, getBytes } from './api.js';
import { decode } from './analyzer.js';
import { score } from './ranker.js';
import { isKorean } from './library.js';

const LANES = 10; // 동시에 내려받는 곡 수
const FIRST_ROUND = 150;
const NEXT_ROUND = 110;

const MOOD_QUERY = {
  christmas: 'christmas', dark: 'dark', dream: 'dreamy', emotional: 'emotional', epic: 'epic', film: 'cinematic', groovy: 'groovy',
  heavy: 'heavy', hopeful: 'hopeful', inspiring: 'uplifting', love: 'love', meditative: 'meditation', melancholic: 'melancholy',
  nature: 'nature', powerful: 'powerful', retro: 'retro', romantic: 'romantic', soft: 'soft', soundscape: 'ambient', space: 'space',
  summer: 'summer', upbeat: 'upbeat',
};

/** 들려준 곡들의 느낌을 재생목록 검색어로 바꾼다. */
export function buildQueries({ items, region = 'all', korean = false, count = 6 }) {
  const weight = new Map();
  for (const item of items) {
    for (const s of item.tags.styles) if (s.q) weight.set(s.q, (weight.get(s.q) || 0) + s.p);
  }
  const styles = [...weight.entries()].sort((a, b) => b[1] - a[1]).map(([q]) => q).slice(0, 4);
  if (!styles.length) styles.push('indie');
  const mean = (axis) => items.reduce((s, i) => s + i.feel[axis], 0) / Math.max(1, items.length);
  const moods = [];
  if (mean('energy') < -0.6) moods.push('chill');
  if (mean('energy') > 0.8) moods.push('energetic');
  if (mean('mood') < -0.7) moods.push('sad');
  if (mean('mood') > 0.9) moods.push('happy');
  for (const item of items) for (const m of item.tags.moodWords) if (MOOD_QUERY[m] && !moods.includes(MOOD_QUERY[m])) moods.push(MOOD_QUERY[m]);

  const korean1 = (q) => (/^k-|korean/.test(q) ? q : `korean ${q}`);
  const world = [
    `${styles[0]} ${moods[0] ?? ''}`.trim(), styles[0], styles[1] && `${styles[1]} ${moods[1] ?? moods[0] ?? ''}`.trim(), styles[1], styles[2],
    moods[1] && `${styles[0]} ${moods[1]}`, styles[3],
  ];
  const kr = [
    korean1(styles[0]), styles[1] && korean1(styles[1]), moods[0] && `${korean1(styles[0])} ${moods[0]}`, styles[2] && korean1(styles[2]),
    moods[0] && `korean ${moods[0]}`, 'k-indie', styles[1] && moods[1] && `${korean1(styles[1])} ${moods[1]}`,
  ];
  const mixed = [];
  for (let i = 0; i < 7; i++) {
    if (region !== 'world' && (korean || region === 'korea')) mixed.push(kr[i]);
    if (region !== 'korea') mixed.push(world[i]);
  }
  return [...new Set(mixed.filter(Boolean))].slice(0, count);
}

export class Explorer {
  constructor({ library, analyzer, onProgress }) {
    this.library = library;
    this.analyzer = analyzer;
    this.onProgress = onProgress; // ({ phase, done, total, track, failed })
    this.stopper = null;
  }

  get running() {
    return Boolean(this.stopper);
  }

  stop() {
    this.stopper?.abort();
    this.stopper = null;
  }

  /**
   * 한 번 탐색한다. style: 내 스타일, seedItems: 들려준 곡의 비교용 값, target(): 지금 목표
   * rounds: 몇 걸음까지 들어갈지
   */
  async run({ style, seedItems, target, rounds = 2 }) {
    this.stop();
    const stopper = new AbortController();
    this.stopper = stopper;
    const { signal } = stopper;
    let heard = 0;
    let failed = 0;
    try {
      for (let round = 0; round < rounds; round++) {
        this.onProgress({ phase: 'gather', done: 0, total: 0 });
        const request = this.#plan(style, seedItems, target(), round);
        const answer = await postJson('gather', request);
        if (signal.aborted) return { stopped: true, heard };
        style.explored = [...new Set([...(style.explored || []), ...answer.expanded, ...(request.artistNames || [])])];
        const fresh = answer.tracks.filter((t) => !this.library.has(t.key)).slice(0, round === 0 ? FIRST_ROUND : NEXT_ROUND);
        const result = await this.#listen(fresh, signal);
        heard += result.done;
        failed += result.failed;
        if (signal.aborted) return { stopped: true, heard };
      }
      return { stopped: false, heard, failed };
    } finally {
      if (this.stopper === stopper) this.stopper = null;
    }
  }

  /** 다음에 어디를 찾아볼지 정한다. 처음에는 들려준 곡에서, 그다음부터는 가장 비슷했던 곡에서 뻗어 나간다. */
  #plan(style, seedItems, target, round) {
    const done = new Set(style.explored || []);
    const region = style.filters?.region || 'all';
    const seeds = style.seeds.filter((s) => s.artist);
    const freshSeeds = seeds.filter((s) => !done.has(String(s.artistId || s.artist)));
    const korean = style.seeds.some((s) => s.kind === 'song' && isKorean(s)) || seedItems.some((i) => i.tags.styles.some((s) => s.en === 'K-pop' && s.p > 0.08));

    // 지금까지 들어 본 곡 중 목표에 가장 가까운 곡들의 가수
    const ranked = [];
    if (target) {
      for (const { track, item } of this.library.songs.values()) {
        if (track.artistId) ranked.push([score(target, item), track]);
      }
      ranked.sort((a, b) => b[0] - a[0]);
    }
    const liked = (style.likes || []).map((k) => this.library.get(k)?.track).filter((t) => t?.artistId);
    const near = [];
    for (const track of [...liked, ...ranked.slice(0, 60).map(([, t]) => t)]) {
      const id = String(track.artistId);
      if (!done.has(id) && !near.includes(id)) near.push(id);
      if (near.length >= 4) break;
    }

    const ids = freshSeeds.filter((s) => s.artistId).map((s) => String(s.artistId));
    const start = round === 0 && (freshSeeds.length > 0 || !done.size); // 새로 들려준 음악에서 출발할 때
    return {
      artistIds: [...ids, ...near].slice(0, 6),
      artistNames: freshSeeds.filter((s) => !s.artistId).map((s) => s.artist),
      appleIds: freshSeeds.filter((s) => s.appleArtistId).map((s) => String(s.appleArtistId)),
      own: [...ids, ...(start ? [] : near)],
      // 가수를 모르면 느낌만으로 찾아야 하니 재생목록을 더 많이 본다
      queries: buildQueries({ items: seedItems, region, korean, count: start ? (freshSeeds.length ? 4 : 8) : 2 }),
      limit: 320,
    };
  }

  async #listen(tracks, signal) {
    let done = 0;
    let failed = 0;
    let next = 0;
    const total = tracks.length;
    this.onProgress({ phase: 'listen', done, total });
    const lane = async () => {
      while (next < total && !signal.aborted) {
        const track = tracks[next++];
        try {
          const audio = await decode(await getBytes(`preview/${track.key}`, { signal }));
          const record = await this.analyzer.analyze(audio);
          this.library.add(track, record);
          done++;
        } catch (error) {
          if (signal.aborted) return;
          if (error.code === 'offline') throw error;
          failed++;
        }
        if (signal.aborted) return;
        this.onProgress({ phase: 'listen', done: done + failed, total, track });
      }
    };
    await Promise.all(Array.from({ length: Math.min(LANES, total) }, lane));
    return { done, failed };
  }
}
