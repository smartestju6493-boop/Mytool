// 가운데: 느낌이 비슷한 순서로 늘어놓은 곡 목록. 한 장의 긴 종이처럼 이어진다.
import { h, fill, throttle } from '../dom.js';
import { icon } from '../icons.js';
import { strip } from '../tape.js';
import { sameHoles } from '../ranker.js';
import { app, on, seedItems, styleName, rate, rating, explore, stopExploring } from '../state.js';
import { deck } from './deck.js';

const STEP = 40;

/** 들려준 곡이 여러 개면 칸마다 가운데 값을 쓴다. */
function referenceTape() {
  const tapes = seedItems().map((i) => i.tape);
  return Uint8Array.from(tapes[0], (_, c) => tapes.map((t) => t[c]).sort((a, b) => a - b)[Math.floor((tapes.length - 1) / 2)]);
}

function makeRow({ track, item }) {
  const cover = h('button.cover', { type: 'button', 'aria-label': `${track.title} 30초 듣기`, title: '30초 듣기', onclick: () => deck.play(track, 'preview') },
    h('img', { src: track.cover, alt: '', width: 52, height: 52, loading: 'lazy' }), h('span.go', icon('play', 22)), h('span.on', icon('volume', 22)));
  const { styles, moods } = item.tags;
  const feel = [...moods.slice(0, 2), styles[0]?.ko].filter(Boolean).join(', ');
  const full = h('button.button.small.full', { type: 'button', title: '유튜브로 끝까지 듣기', onclick: () => deck.play(track, 'video') }, icon('video', 18), h('span', '유튜브'));
  const like = h('button.quiet.like', { type: 'button', title: '좋아요', 'aria-label': '좋아요', onclick: () => rate(track.key, 'likes') }, icon('heart', 20));
  const down = h('button.quiet.down', { type: 'button', title: '별로예요. 목록에서 빼기', 'aria-label': '별로예요', onclick: () => rate(track.key, 'dislikes') }, icon('down', 20));
  const print = h('div.print');
  const match = h('div.match');
  const el = h('li.row', { data: { key: track.key } }, cover,
    h('div.what', h('b.title', track.title), h('span.artist', track.artist), h('span.feel', feel)),
    print, match, h('div.acts', full, like, down));
  return {
    el,
    update(row, reference, tapeId) {
      if (el.dataset.tape !== tapeId) {
        el.dataset.tape = tapeId;
        print.replaceChildren(strip(item.tape, sameHoles(item.tape, reference)));
      }
      match.textContent = row.percent;
      const mark = rating(track.key);
      like.setAttribute('aria-pressed', String(mark === 'likes'));
      el.classList.toggle('heard', app.style.heard.includes(track.key));
      el.classList.toggle('now', deck.track?.key === track.key);
    },
  };
}

export function listPanel() {
  let shown = STEP;
  let hovering = false;
  let pending = false;
  let rows = new Map();

  const title = h('h2');
  const status = h('p.status', { 'aria-live': 'polite' });
  const meter = h('div.meter', h('i'));
  const more = h('button.button', { type: 'button' });
  const sample = h('button.button.primary', { type: 'button', onclick: () => deck.playFrom(app.ranking, 'preview') }, icon('headphones', 18), h('span', '30초씩 훑어 듣기'));
  const full = h('button.button', { type: 'button', onclick: () => deck.playFrom(app.ranking, 'video') }, icon('video', 18), h('span', '유튜브로 이어 듣기'));
  const reference = h('div.print');
  const list = h('ol.rows');
  const wider = h('button.button.wide', { type: 'button', onclick: () => { shown += STEP; draw(true); } }, '더 보기');
  const empty = h('div.none');

  const root = h('section.paper', { 'aria-label': '느낌이 비슷한 곡' },
    h('header.paper-head', h('div.paper-title', title, status, meter), h('div.paper-acts', sample, full, more)),
    h('div.legend', h('p', '들려준 음악의 소리 무늬예요. 아래 곡에서 불이 켜진 구멍은 이 무늬와 똑같은 자리예요.'), reference, h('span.legend-match', '비슷함')),
    list, empty, wider);

  list.addEventListener('pointerenter', () => (hovering = true));
  list.addEventListener('pointerleave', () => {
    hovering = false;
    if (pending) draw(true);
  });

  /** 찾는 중에는 순위가 계속 바뀐다. 마우스가 목록 위에 있으면 누르려던 곡이 도망가지 않게 잠시 미룬다. */
  function draw(now = false) {
    if (!now && hovering && app.progress) {
      pending = true;
      return;
    }
    pending = false;
    if (!app.style.seeds.length) return;
    const tape = referenceTape();
    const tapeId = `${app.style.id}:${tape.join('')}`;
    if (reference.dataset.tape !== tapeId) {
      reference.dataset.tape = tapeId;
      reference.replaceChildren(strip(tape, tape.map(() => 1)));
    }
    const top = app.ranking.slice(0, shown);
    const next = new Map();
    const elements = top.map((row) => {
      const view = rows.get(row.track.key) || makeRow(row);
      view.update(row, tape, tapeId);
      next.set(row.track.key, view);
      return view.el;
    });
    rows = next;
    const same = elements.length === list.children.length && elements.every((el, i) => list.children[i] === el);
    if (!same) {
      const focused = document.activeElement;
      list.replaceChildren(...elements);
      if (focused && list.contains(focused)) focused.focus({ preventScroll: true });
    }
    wider.hidden = app.ranking.length <= shown;
    sample.disabled = full.disabled = !app.ranking.length;
    empty.hidden = app.ranking.length > 0;
    if (!app.ranking.length) {
      fill(empty, app.progress ? h('p', '첫 곡을 들어 보고 있어요.') : h('p', app.library.size ? '조건에 맞는 곡이 없어요. ‘골라 듣기’ 조건을 줄이거나 ‘더 찾기’를 눌러 주세요.' : '‘더 찾기’를 누르면 비슷한 곡을 찾기 시작해요.'));
    }
  }

  function drawHead() {
    title.textContent = styleName(app.style);
    const p = app.progress;
    root.classList.toggle('busy', Boolean(p));
    if (p?.phase === 'gather') status.textContent = '비슷한 가수와 재생목록을 살펴보고 있어요…';
    else if (p) status.textContent = `${p.total}곡 중 ${p.done}곡을 들어 봤어요.${p.track ? ` 지금은 ${p.track.artist}의 ‘${p.track.title}’` : ''}`;
    else status.textContent = `이 느낌과 비슷한 순서예요. 지금까지 ${app.library.size.toLocaleString('ko')}곡을 들어 봤어요.`;
    meter.firstChild.style.width = p?.total ? `${(p.done / p.total) * 100}%` : '0%';
    fill(more, p ? [icon('stop', 16), h('span', '그만 찾기')] : [icon('search', 18), h('span', '더 찾기')]);
    more.onclick = () => (p ? stopExploring() : explore(1));
  }

  const drawHeadSoon = throttle(drawHead, 120);
  on('style', () => { shown = STEP; rows = new Map(); drawHead(); draw(true); });
  on('ranking', () => { draw(!app.progress); drawHeadSoon(); });
  on('progress', drawHeadSoon);
  on('heard', () => draw());
  on('now', () => draw(true));
  drawHead();
  draw(true);
  return root;
}
