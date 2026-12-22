// 왼쪽: 들려준 음악, 느낌 조절, 골라 듣기.
import { h, fill } from '../dom.js';
import { icon } from '../icons.js';
import { strip } from '../tape.js';
import { summarize, phrase } from '../ranker.js';
import { app, on, seedItem, removeSeed, setDial, setFilter } from '../state.js';
import { listenPanel, nameSeed } from './listen.js';

const DIALS = [
  ['energy', '잔잔하게', '신나게'],
  ['mood', '쓸쓸하게', '밝게'],
  ['tempo', '느리게', '빠르게'],
  ['texture', '어쿠스틱', '전자음'],
];

const FILTERS = [
  ['region', '나라', [['all', '모두'], ['korea', '한국 곡'], ['world', '해외 곡']]],
  ['voice', '목소리', [['all', '모두'], ['vocal', '보컬 있는 곡'], ['inst', '연주곡']]],
  ['fame', '인기', [['all', '모두'], ['hidden', '숨은 곡'], ['known', '알려진 곡']]],
];

function seedCard(seed) {
  const item = seedItem(seed);
  return h('li.seed',
    seed.cover ? h('img.seed-cover', { src: seed.cover, alt: '', width: 44, height: 44 }) : h('span.seed-cover.blank', icon(seed.kind === 'file' ? 'file' : 'sound', 20)),
    h('div.seed-text',
      h('b', seed.title),
      seed.artist ? h('span', seed.artist) : h('button.linklike', { type: 'button', onclick: () => nameSeed(seed) }, '곡 이름 알려 주기'),
      h('span.seed-feel', phrase(summarize([item])))),
    h('button.quiet', { type: 'button', title: '빼기', 'aria-label': `‘${seed.title}’ 빼기`, onclick: () => removeSeed(seed) }, icon('close', 18)),
    strip(item.tape, item.tape.map(() => 1)));
}

export function sidePanel() {
  const seeds = h('ul.seeds');
  const add = h('details.add', h('summary', icon('plus', 18), h('span', '음악 더 들려주기')), listenPanel());

  const dials = DIALS.map(([axis, low, high]) => {
    const input = h('input', { type: 'range', min: '-2', max: '2', step: '0.5', 'aria-label': `${low} ↔ ${high}` });
    input.addEventListener('input', () => setDial(axis, Number(input.value)));
    return { axis, input, el: h('label.dial', h('span', low), input, h('span', high)) };
  });
  const reset = h('button.linklike', { type: 'button', onclick: () => { for (const d of dials) { d.input.value = '0'; setDial(d.axis, 0); } show(); } }, '처음대로');

  const groups = FILTERS.map(([name, label, choices]) => {
    const buttons = choices.map(([value, text]) => h('button', { type: 'button', data: { value }, onclick: () => { setFilter(name, value); show(); } }, text));
    return { name, buttons, el: h('div.choice', { role: 'group', 'aria-label': label }, buttons) };
  });
  const fresh = h('input', { type: 'checkbox', onchange: () => setFilter('fresh', fresh.checked) });

  const root = h('aside.side',
    h('section', h('h2', '들려준 음악'), seeds, add),
    h('section', h('div.side-head', h('h2', '느낌 조절'), reset), dials.map((d) => d.el)),
    h('section', h('h2', '골라 듣기'), groups.map((g) => g.el), h('label.check', fresh, h('span', '이미 들은 곡 빼기'))));

  function show() {
    const { style } = app;
    for (const d of dials) d.input.value = String(style.dials[d.axis] || 0);
    reset.hidden = dials.every((d) => !style.dials[d.axis]);
    for (const g of groups) for (const b of g.buttons) b.setAttribute('aria-pressed', String(b.dataset.value === style.filters[g.name]));
    groups.find((g) => g.name === 'voice').el.hidden = !app.analyzer.hasVoice;
    fresh.checked = style.filters.fresh;
  }
  function showSeeds() {
    fill(seeds, app.style.seeds.map(seedCard));
    add.open = false;
    show();
  }
  for (const d of dials) d.input.addEventListener('change', show);
  on('style', showSeeds);
  showSeeds();
  return root;
}
