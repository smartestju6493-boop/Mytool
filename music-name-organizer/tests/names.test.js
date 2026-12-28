'use strict';
const test = require('node:test'), assert = require('node:assert');
const Names = require('../app/names.js');

const pairs = [
  { from: '하루온(HARUON) - 첫차 [가사⧸Lyrics].mp3', to: '첫차 - 하루온.mp3' },
  { from: 'Blue Harbor - Paper Moon (Official Video).mp3', to: 'Paper Moon - Blue Harbor.mp3' },
];
const mem = Names.learn(pairs);
const cases = [
  ['낚시 문구와 밑줄', '🔥새벽에 들으면 눈물남__하루온(HARUON)_-_고요한_밤거리_[가사Lyrics](Audio).mp3', '고요한 밤거리', '하루온', true],
  ['MV와 피처링', '[MV] 민들레 밴드 - 여름의 끝 (feat. 하루온).mp3', '여름의 끝', '민들레 밴드', false],
  ['대괄호가 하이픈으로 바뀐 이름', '민들레 밴드 - 창가에서 -어떤 드라마 OST- -가사⧸Lyrics-.mp3', '창가에서', '민들레 밴드', false],
  ['제목이 앞에 온 이름', 'Northern Lights - Blue Harbor (Lyrics).mp3', 'Northern Lights', 'Blue Harbor', true],
  ['영어 표기로 적힌 아는 가수', 'HARUON - 별밤 산책 Official MV.mp3', '별밤 산책', '하루온', true],
  ['꾸민 글자', '이걸 왜 이제 알았지🔥__𝐁𝐥𝐮𝐞_𝐇𝐚𝐫𝐛𝐨𝐫_-_𝐅𝐢𝐫𝐞(Audio).mp3', 'Fire', 'Blue Harbor', true],
  ['가수가 없는 이름', '소나기.mp3', '소나기', '', false],
];
for (const [name, file, title, artist, sure] of cases) test(name, () => {
  const s = Names.suggest(file, mem);
  assert.deepStrictEqual({ title: s.title, artist: s.artist, sure: s.sure }, { title, artist, sure });
});
test('파일 이름에 못 쓰는 글자는 뺀다', () => assert.strictEqual(Names.build('왜?', 'A/B', '.mp3'), '왜 - A B.mp3'));
test('제목이나 가수가 비면 이름을 만들지 않는다', () => assert.strictEqual(Names.build('소나기', ' ', '.mp3'), ''));
