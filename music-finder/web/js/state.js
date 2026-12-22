// 프로그램의 상태와, 상태를 바꾸는 동작들. 화면(views)은 여기서 보내는 알림을 받아 다시 그린다.
import { getJson, postJson, getFile } from './api.js';
import { Ranker, makeTarget, score, soundScore, percent, summarize, phrase, AXES } from './ranker.js';
import { Library, isKorean, isInstrumentalVersion, songId } from './library.js';
import { Analyzer } from './analyzer.js';
import { Explorer } from './explorer.js';
import { fromBase64, toBase64 } from './record.js';
import { throttle, toast } from './dom.js';

const bus = new EventTarget();
/** 알림: style(취향이 바뀜) ranking(순위가 바뀜) progress(탐색 진행) youtube(연결 상태) */
export const on = (name, fn) => bus.addEventListener(name, (event) => fn(event.detail));
export const emit = (name, detail) => bus.dispatchEvent(new CustomEvent(name, { detail }));

export const app = {
  styles: [],
  style: null,
  ranking: [], // [{ track, item, score, percent }]
  target: null,
  videos: {},
  youtube: false,
  progress: null,
  ranker: null,
  library: null,
  analyzer: null,
  explorer: null,
};

const DEFAULT_FILTERS = { region: 'all', voice: 'all', fame: 'all', fresh: false };

// ── 시작 ─────────────────────────────────────────────────

export async function boot() {
  const [info, stats, labels] = await Promise.all([
    getJson('boot'),
    getFile('/data/stats.json').then(parse),
    getFile('/data/labels.json').then(parse),
  ]);
  app.youtube = info.youtube;
  app.videos = info.videos;
  app.ranker = new Ranker(stats, labels);
  app.library = new Library(app.ranker);
  app.analyzer = new Analyzer();
  app.explorer = new Explorer({ library: app.library, analyzer: app.analyzer, onProgress: progressed });
  await app.library.load();
  app.styles = info.styles.map(revive);
  const last = remember('style');
  app.style = app.styles.find((s) => s.id === last) || app.styles[0] || newStyle();
  rank();
  return info;
}

const parse = (bytes) => JSON.parse(new TextDecoder().decode(bytes));

export function remember(name, value) {
  try {
    if (value === undefined) return localStorage.getItem(`music-finder:${name}`);
    localStorage.setItem(`music-finder:${name}`, value);
  } catch {
    /* 브라우저 저장소를 막아 둔 경우: 기억만 못 할 뿐 쓰는 데는 문제없다 */
  }
  return null;
}

// ── 내 스타일 ─────────────────────────────────────────────

function newStyle() {
  return {
    id: `s-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`,
    name: '', // 비어 있으면 느낌으로 이름을 지어 보여준다
    seeds: [], likes: [], dislikes: [], heard: [], explored: [],
    dials: Object.fromEntries(AXES.map((a) => [a, 0])),
    filters: { ...DEFAULT_FILTERS },
  };
}

function revive(style) {
  const base = newStyle();
  return { ...base, ...style, dials: { ...base.dials, ...style.dials }, filters: { ...base.filters, ...style.filters } };
}

const saves = new Map();
function save(style = app.style) {
  if (!style.seeds.length) return; // 아무것도 들려주지 않은 빈 스타일은 저장하지 않는다
  if (!app.styles.includes(style)) app.styles.unshift(style);
  clearTimeout(saves.get(style.id));
  saves.set(style.id, setTimeout(() => postJson('style', style).catch((e) => toast(`저장하지 못했어요. ${e.message}`)), 400));
}

/** 들려준 곡의 비교용 값. 기준점이 바뀌면 다시 만든다. */
const seedCache = new WeakMap();
export function seedItem(seed) {
  let item = seedCache.get(seed);
  if (!item) {
    item = app.ranker.prepare(fromBase64(seed.record));
    seedCache.set(seed, item);
  }
  return item;
}
export const seedItems = (style = app.style) => style.seeds.map(seedItem);
export const styleName = (style) => style.name || (style.seeds.length ? phrase(summarize(seedItems(style))) : '새 스타일');

export function startNewStyle() {
  app.explorer.stop();
  app.style = newStyle();
  rank();
  emit('style');
}

export function selectStyle(id) {
  const style = app.styles.find((s) => s.id === id);
  if (!style || style === app.style) return;
  app.explorer.stop();
  app.progress = null;
  app.style = style;
  remember('style', id);
  rank();
  emit('style');
}

export function renameStyle(style, name) {
  style.name = name.trim().slice(0, 40);
  save(style);
  emit('style');
}

export function deleteStyle(style) {
  clearTimeout(saves.get(style.id));
  postJson('style/delete', { id: style.id }).catch((e) => toast(`지우지 못했어요. ${e.message}`));
  app.styles = app.styles.filter((s) => s !== style);
  if (app.style === style) {
    app.explorer.stop();
    app.style = app.styles[0] || newStyle();
    rank();
  }
  emit('style');
}

/** 들려준 곡을 더하고 바로 찾기 시작한다. */
export function addSeed(seed, record) {
  const { style } = app;
  const { kind, key, title, artist, artistId, appleArtistId, cover, isrc, link } = seed;
  const id = `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 5)}`;
  style.seeds.push({ id, kind, key, title, artist, artistId, appleArtistId, cover, isrc, link, record: toBase64(record) });
  remember('style', style.id);
  rank();
  save();
  emit('style');
  return explore(2);
}

export function updateSeed(seed, info) {
  Object.assign(seed, info);
  save();
  emit('style');
}

export function removeSeed(seed) {
  const { style } = app;
  style.seeds = style.seeds.filter((s) => s !== seed);
  if (style.seeds.length) save();
  else {
    // 들려준 곡이 하나도 없으면 저장할 것도 없다. 저장된 스타일이었다면 지운다
    app.explorer.stop();
    app.progress = null;
    clearTimeout(saves.get(style.id));
    if (app.styles.includes(style)) postJson('style/delete', { id: style.id }).catch(() => {});
    app.styles = app.styles.filter((s) => s !== style);
  }
  rank();
  emit('style');
}

export function setDial(axis, value) {
  app.style.dials[axis] = value;
  rankSoon();
  save();
}

export function setFilter(name, value) {
  app.style.filters[name] = value;
  rank();
  save();
}

// ── 좋아요와 별로 ─────────────────────────────────────────

/** kind: 'likes' | 'dislikes'. 다시 누르면 취소된다. */
export function rate(key, kind) {
  const { style } = app;
  const other = kind === 'likes' ? 'dislikes' : 'likes';
  const had = style[kind].includes(key);
  style[kind] = style[kind].filter((k) => k !== key);
  style[other] = style[other].filter((k) => k !== key);
  if (!had) style[kind].push(key);
  rank();
  save();
  return !had;
}

export const rating = (key) => (app.style.likes.includes(key) ? 'likes' : app.style.dislikes.includes(key) ? 'dislikes' : null);

export function markHeard(key) {
  const { style } = app;
  if (style.heard.includes(key)) return;
  style.heard.push(key);
  save();
  emit('heard', key);
}

// ── 순위 ─────────────────────────────────────────────────

function fameLimits(songs) {
  // Deezer 순위는 나라마다 크게 달라서 한국 곡끼리, 해외 곡끼리 따로 견준다
  const groups = { true: [], false: [] };
  for (const { track } of songs) if (track.rank) groups[isKorean(track)].push(track.rank);
  const at = (list, q) => list.sort((a, b) => a - b)[Math.floor(list.length * q)] ?? 0;
  return { true: at(groups.true, 0.55), false: at(groups.false, 0.55) };
}

export function rank() {
  const { style, library } = app;
  const seeds = seedItems();
  const songs = [...library.songs.values()];
  const items = (keys) => keys.slice(-24).map((k) => library.get(k)?.item).filter(Boolean); // 최근에 고른 것일수록 지금 취향에 가깝다
  app.target = makeTarget({ seeds, likes: items(style.likes), dislikes: items(style.dislikes), dials: style.dials });
  if (!app.target) {
    app.ranking = [];
    emit('ranking');
    return;
  }
  const { region, voice, fame, fresh } = style.filters;
  const seedKeys = new Set(style.seeds.map((s) => s.key).filter(Boolean));
  const seedSongs = new Set(style.seeds.filter((s) => s.artist).map(songId));
  const bad = new Set(style.dislikes);
  const known = new Set([...style.likes, ...style.heard]);
  const wantsInstrumental = voice === 'inst' || style.seeds.some((s) => s.kind === 'song' && isInstrumentalVersion(s));
  const limits = fame === 'all' ? null : fameLimits(songs);
  // 느낌 조절이나 조건만 바꿨을 때는 오래 걸리는 소리 비교를 다시 하지 않는다
  const soundKey = [library.version, style.id, ...style.seeds.map((s) => s.id), '+', ...style.likes.slice(-24), '-', ...style.dislikes.slice(-24)].join();
  const best = new Map();
  for (const song of songs) {
    const { track, item } = song;
    if (seedKeys.has(track.key) || bad.has(track.key)) continue;
    if (fresh && known.has(track.key)) continue;
    if (region !== 'all' && isKorean(track) !== (region === 'korea')) continue;
    if (!wantsInstrumental && isInstrumentalVersion(track)) continue;
    const sung = item.numbers.voice;
    if (voice === 'vocal' && sung >= 0 && sung < 0.5) continue;
    if (voice === 'inst' && !(sung >= 0 && sung < 0.5) && !isInstrumentalVersion(track)) continue;
    if (limits && track.rank && (fame === 'hidden') !== track.rank < limits[isKorean(track)]) continue;
    song.id ??= songId(track);
    if (seedSongs.has(song.id)) continue;
    if (song.soundKey !== soundKey) {
      song.soundKey = soundKey;
      song.sound = soundScore(app.target, item);
    }
    const value = score(app.target, item, song.sound);
    const twin = best.get(song.id);
    if (!twin || twin.score < value) best.set(song.id, { track, item, score: value, percent: percent(value) });
  }
  const sorted = [...best.values()].sort((a, b) => b.score - a.score);
  // 한 가수가 목록을 다 채우지 않게 세 곡까지만 앞에 두고 나머지는 뒤로 보낸다
  const counts = new Map();
  const front = [];
  const back = [];
  for (const row of sorted) {
    const n = (counts.get(row.track.artist) || 0) + 1;
    counts.set(row.track.artist, n);
    (n <= 3 ? front : back).push(row);
  }
  app.ranking = [...front, ...back].slice(0, 300);
  emit('ranking');
}

export const rankSoon = throttle(rank, 120);
const rankLater = throttle(rank, 900);

// ── 찾기 ─────────────────────────────────────────────────

function progressed(progress) {
  app.progress = progress;
  if (progress.phase === 'listen' && progress.done) rankLater();
  emit('progress');
}

/** quiet: 이어 듣는 중에 알아서 찾을 때는 결과가 없어도 알리지 않는다. */
export async function explore(rounds = 1, { quiet = false } = {}) {
  const { style } = app;
  if (!style.seeds.length) return;
  const before = app.library.size;
  try {
    const result = await app.explorer.run({ style, seedItems: seedItems(style), target: () => app.target, rounds });
    if (result.stopped) return;
    app.progress = null;
    const fresh = app.library.size - before;
    if (before < 60 && app.library.size >= 60) recalibrate();
    rank();
    save(style);
    emit('progress');
    if (!fresh && !quiet) {
      toast(result.failed ? '미리듣기를 불러오지 못했어요. 인터넷 연결을 확인하고 ‘더 찾기’를 눌러 주세요.' : '새로 들어 볼 곡이 없었어요. 다른 곡을 하나 더 들려주면 찾는 범위가 넓어져요.', { long: true });
    }
  } catch (error) {
    app.progress = null;
    emit('progress');
    if (!quiet) toast(error.message, { long: true, action: '다시 찾기', onaction: () => explore(rounds) });
  }
}

/** 이어 듣는 동안 잘 맞는 새 곡이 떨어져 가면 알아서 더 찾는다. */
let suppliedAt = 0;
export function keepSupplied() {
  if (app.progress || app.explorer.running || Date.now() - suppliedAt < 90_000) return;
  const heard = new Set(app.style.heard);
  const left = app.ranking.filter((r) => r.percent >= 70 && !heard.has(r.track.key)).length;
  if (left >= 8) return;
  suppliedAt = Date.now();
  explore(1, { quiet: true });
}

export function stopExploring() {
  app.explorer.stop();
  app.progress = null;
  rank();
  emit('progress');
}

/** 곡이 충분히 쌓이면 비교 기준점을 내 곡들에 맞춘다. */
function recalibrate() {
  app.library.recalibrate();
  for (const style of app.styles) for (const seed of style.seeds) seedCache.delete(seed);
}

// ── 유튜브 ───────────────────────────────────────────────

export const searchLink = (track) => `https://www.youtube.com/results?search_query=${encodeURIComponent(`${track.artist} ${track.title}`)}`;

/** 곡에 맞는 유튜브 영상. 없으면 null. 연결이 안 됐거나 검색 횟수를 다 쓰면 오류를 던진다. */
export async function findVideo(track, again = false) {
  const known = app.videos[track.key];
  if (known && !again) return known.id ? known : null;
  const answer = await postJson('video', { key: track.key, title: track.title, artist: track.artist, duration: track.duration, again });
  if (answer.code === 'no_key') return null;
  app.videos[track.key] = answer.video || { id: null };
  return answer.video;
}

export async function connectYouTube(key) {
  const answer = await postJson('settings', { youtubeKey: key });
  app.youtube = answer.youtube;
  if (key) app.videos = Object.fromEntries(Object.entries(app.videos).filter(([, v]) => v.id));
  emit('youtube');
}
