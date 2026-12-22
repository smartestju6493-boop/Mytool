// 지금까지 분석한 모든 곡. 한 번 들어 본 곡은 다음부터 바로 비교에 쓴다.
import { getBytes, postBytes } from './api.js';
import { RECORD_BYTES } from './record.js';

const HANGUL = /[\uac00-\ud7a3]/;
const INSTRUMENTAL = /\binst(?:rumental)?\b\.?/i;

/** 한국 곡인지: 국제 음원 번호(ISRC)가 KR로 시작하거나 제목·가수에 한글이 있으면. */
export const isKorean = (track) => /^KR/i.test(track.isrc || '') || HANGUL.test(`${track.title} ${track.artist}`);
export const isInstrumentalVersion = (track) => INSTRUMENTAL.test(track.title);

/** 같은 노래의 다른 음반판을 알아보는 이름표. */
export const songId = (track) => {
  const plain = (s) => s.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '');
  const base = track.title
    .replace(/[([].*?[)\]]/g, ' ')
    .replace(/\s-\s.*?(remaster|version|ver\.?|edit|mix|live|mono|stereo).*$/i, ' ');
  return `${plain(base) || plain(track.title)}|${plain(track.artist)}`;
};

export class Library {
  constructor(ranker) {
    this.ranker = ranker;
    this.songs = new Map(); // key → { track, buffer, offset, item }
    this.version = 0; // 비교 기준점이 바뀔 때마다 1씩 는다
  }

  get size() {
    return this.songs.size;
  }

  async load() {
    const bytes = await getBytes('library');
    const size = new DataView(bytes).getUint32(0, true);
    const tracks = JSON.parse(new TextDecoder().decode(new Uint8Array(bytes, 4, size)));
    tracks.forEach((track, i) => this.songs.set(track.key, { track, buffer: bytes, offset: 4 + size + i * RECORD_BYTES }));
    this.recalibrate();
  }

  /** 비교 기준점을 쌓인 곡에 맞추고 비교용 값을 다시 만든다. */
  recalibrate() {
    const all = [...this.songs.values()];
    this.ranker.calibrate(all);
    this.version++;
    for (const song of all) song.item = this.ranker.prepare(song.buffer, song.offset);
  }

  has(key) {
    return this.songs.has(key);
  }

  get(key) {
    return this.songs.get(key);
  }

  add(track, record) {
    const song = { track, buffer: record, offset: 0, item: this.ranker.prepare(record) };
    this.songs.set(track.key, song);
    const head = new TextEncoder().encode(JSON.stringify(track));
    const body = new Uint8Array(4 + head.length + RECORD_BYTES);
    new DataView(body.buffer).setUint32(0, head.length, true);
    body.set(head, 4);
    body.set(new Uint8Array(record), 4 + head.length);
    postBytes('features', body).catch(() => {}); // 저장에 실패해도 이번에는 그대로 쓸 수 있다
    return song;
  }
}
