import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { pack, unpack, toBase64, fromBase64, RECORD_BYTES, EMB, STYLES, MOODS } from '../web/js/record.js';
import { Ranker, makeTarget, score, percent } from '../web/js/ranker.js';

const read = (name) => JSON.parse(fs.readFileSync(new URL(`../web/data/${name}`, import.meta.url)));
const ranker = new Ranker(read('stats.json'), read('labels.json'));

function random(seed) {
  let s = seed;
  return () => ((s = (s * 16807) % 2147483647) / 2147483647) - 0.5;
}

function song(seed, { near = null, noise = 1, numbers = {} } = {}) {
  const r = random(seed);
  const emb = Float32Array.from({ length: EMB }, (_, i) => (near ? near[i] : ranker.stats.mean[i] * 10) + r() * noise);
  const styles = new Float32Array(STYLES);
  styles[seed % STYLES] = 0.6;
  const moods = new Float32Array(MOODS).fill(0.01);
  moods[5] = 0.4;
  return {
    emb,
    record: pack({ emb, styles, moods, numbers: { happy: 0.2, sad: 0.3, relaxed: 0.6, aggressive: 0.1, party: 0.2, voice: -1, loud: 2, flux: 0.16, bright: 34, bpm: 100, beat: 0.5, seconds: 30, ...numbers } }),
  };
}

test('분석 기록을 묶었다 풀어도 값이 거의 같다', () => {
  const { emb, record } = song(11);
  assert.equal(record.byteLength, RECORD_BYTES);
  const back = unpack(fromBase64(toBase64(record)));
  const top = Math.max(...emb.map(Math.abs));
  for (let i = 0; i < EMB; i += 97) assert.ok(Math.abs((back.emb[i] / 127) * top - emb[i]) < top / 120);
  assert.ok(Math.abs(back.styles[11] - 0.6) < 0.01);
  assert.equal(back.numbers.bpm, 100);
});

test('비슷한 소리가 다른 소리보다 점수가 높다', () => {
  const seed = song(3);
  const twin = ranker.prepare(song(4, { near: seed.emb, noise: 0.4 }).record);
  const other = ranker.prepare(song(5).record);
  const target = makeTarget({ seeds: [ranker.prepare(seed.record)] });
  assert.ok(score(target, twin) > score(target, other) + 0.3);
  assert.ok(percent(score(target, ranker.prepare(seed.record))) >= 95, '같은 곡은 95 이상');
});

test('느낌 조절: 더 신나게 하면 에너지 높은 곡이 올라간다', () => {
  const seed = song(3);
  const calm = ranker.prepare(song(6, { near: seed.emb, noise: 0.5, numbers: { relaxed: 0.95, party: 0.02, flux: 0.08 } }).record);
  const lively = ranker.prepare(song(6, { near: seed.emb, noise: 0.5, numbers: { relaxed: 0.1, party: 0.9, flux: 0.26 } }).record);
  const seeds = [ranker.prepare(seed.record)];
  const up = makeTarget({ seeds, dials: { energy: 2 } });
  const down = makeTarget({ seeds, dials: { energy: -2 } });
  assert.ok(score(up, lively) > score(up, calm));
  assert.ok(score(down, calm) > score(down, lively));
});

test('별로라고 한 곡에 더 가까운 곡은 내려간다', () => {
  const seed = song(3);
  const bad = song(8, { near: seed.emb, noise: 0.9 });
  const likeBad = ranker.prepare(song(9, { near: bad.emb, noise: 0.3 }).record);
  const seeds = [ranker.prepare(seed.record)];
  const before = score(makeTarget({ seeds }), likeBad);
  const after = score(makeTarget({ seeds, dislikes: [ranker.prepare(bad.record)] }), likeBad);
  assert.ok(after < before - 0.1, `${before} → ${after}`);
});

test('들려준 곡이 없으면 목표도 없다', () => {
  assert.equal(makeTarget({ seeds: [] }), null);
});
