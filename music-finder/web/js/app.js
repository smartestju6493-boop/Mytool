// 시작점: 준비가 끝나면 화면을 만들고, 들려준 음악이 있는지에 따라 첫 화면과 목록 화면을 바꿔 보여준다.
import { $, h, fill, toast } from './dom.js';
import { icon } from './icons.js';
import { getJson, postJson } from './api.js';
import { app, boot, on, startNewStyle, selectStyle, renameStyle, deleteStyle, styleName } from './state.js';
import { listenPanel, hearFiles } from './views/listen.js';
import { sidePanel } from './views/side.js';
import { listPanel } from './views/list.js';
import { deck } from './views/deck.js';
import { melody } from './tape.js';
import { likesDialog, settingsDialog, styleDialog, applyTheme } from './views/dialogs.js';

applyTheme();

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/** 처음 실행이면 AI 모델을 다 받을 때까지 기다린다. */
async function waitForModels() {
  const box = $('#booting');
  for (;;) {
    const status = await getJson('assets');
    if (status.state === 'ready') return status;
    if (status.state === 'failed') {
      fill(box, h('span', status.error), h('button.button', { type: 'button', onclick: async () => { await postJson('assets', {}); location.reload(); } }, '다시 받기'));
      await new Promise(() => {});
    }
    if (status.state === 'downloading') {
      const percent = Math.floor((status.done / Math.max(1, status.total)) * 100);
      box.textContent = `처음 한 번만 음악 모델을 내려받고 있어요. ${percent}%`;
    }
    await wait(400);
  }
}

function tools() {
  const root = $('#tools');
  const name = h('span.style-name');
  const menu = h('div.menu', { role: 'menu', hidden: true });
  const open = h('button.button.ghost.style-open', { type: 'button', 'aria-haspopup': 'menu', 'aria-expanded': 'false', onclick: () => toggle() }, name, icon('chevron', 18));
  const likes = h('button.button.ghost', { type: 'button', onclick: () => likesDialog(deck) });
  const toggle = (show = menu.hidden) => {
    menu.hidden = !show;
    open.setAttribute('aria-expanded', String(show));
    if (show) menu.querySelector('button')?.focus();
  };
  addEventListener('pointerdown', (e) => { if (!menu.hidden && !e.target.closest('.style-box')) toggle(false); });
  addEventListener('keydown', (e) => { if (e.key === 'Escape' && !menu.hidden) { toggle(false); open.focus(); } });

  fill(root, h('div.style-box', open, menu), likes, h('button.button.ghost.square', { type: 'button', title: '설정', 'aria-label': '설정', onclick: settingsDialog }, icon('settings', 20)));

  const drawLikes = () => fill(likes, icon('heart', 18), h('span', `좋아요 ${app.style.likes.length}`));
  const draw = () => {
    name.textContent = styleName(app.style);
    drawLikes();
    fill(menu,
      app.styles.map((style) => h('div.menu-row',
        h('button', { type: 'button', role: 'menuitemradio', 'aria-checked': String(style === app.style), onclick: () => { toggle(false); selectStyle(style.id); } }, h('span', styleName(style)), h('small', `들려준 음악 ${style.seeds.length}, 좋아요 ${style.likes.length}`)),
        h('button.quiet', { type: 'button', title: '이름 바꾸기, 지우기', 'aria-label': `${styleName(style)} 이름 바꾸기, 지우기`, onclick: () => { toggle(false); styleDialog(style, style.name || styleName(style), { onrename: (n) => renameStyle(style, n === styleName(style) ? style.name : n), ondelete: () => deleteStyle(style) }); } }, icon('pencil', 18)))),
      h('button.menu-new', { type: 'button', role: 'menuitem', onclick: () => { toggle(false); startNewStyle(); } }, icon('plus', 18), h('span', '새 스타일 만들기')));
  };
  on('style', draw);
  on('ranking', drawLikes);
  draw();
}

function welcome() {
  return h('section.paper.welcome',
    melody(),
    h('h2', '지금 듣는 음악을 들려주세요'),
    h('p.lead', '소리를 직접 비교해서 느낌이 비슷한 곡을 찾고, 유튜브로 이어서 들려드려요.'),
    listenPanel({ big: true }));
}

function stage() {
  const main = $('#main');
  let mode = null;
  let panels = null; // 한 번 만들면 계속 쓴다
  const draw = () => {
    const next = app.style.seeds.length ? 'list' : 'empty';
    if (next === mode) return;
    mode = next;
    main.dataset.mode = mode;
    if (mode === 'list') panels ??= [sidePanel(), listPanel()];
    fill(main, mode === 'empty' ? welcome() : panels);
  };
  on('style', draw);
  draw();
}

/** 음악 파일은 화면 어디에 끌어다 놓아도 된다. */
function dropFiles() {
  let depth = 0;
  const hasFiles = (e) => [...(e.dataTransfer?.types || [])].includes('Files');
  addEventListener('dragenter', (e) => { if (hasFiles(e)) { depth++; document.body.classList.add('dropping'); } });
  addEventListener('dragleave', (e) => { if (hasFiles(e) && --depth <= 0) { depth = 0; document.body.classList.remove('dropping'); } });
  addEventListener('dragover', (e) => { if (hasFiles(e)) e.preventDefault(); });
  addEventListener('drop', (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
    depth = 0;
    document.body.classList.remove('dropping');
    hearFiles([...e.dataTransfer.files]);
  });
}

async function main() {
  try {
    const status = await waitForModels();
    $('#booting').textContent = '음악 모델을 준비하고 있어요…';
    await boot();
    await app.analyzer.start(status.voice);
  } catch (error) {
    fill($('#booting') || $('#main'), h('span', `시작하지 못했어요. ${error.message}`));
    console.error(error);
    return;
  }
  deck.mount($('#deck'));
  tools();
  stage();
  dropFiles();
}

// 마우스로 단추를 누른 뒤에는 초점을 푼다. 그래야 스페이스가 방금 누른 단추가 아니라 재생·멈춤으로 동작한다.
addEventListener('click', (event) => {
  if (event.detail && event.target.closest?.('button') && !event.target.closest('dialog, .menu')) document.activeElement?.blur?.();
});

addEventListener('unhandledrejection', (event) => {
  console.error(event.reason);
  toast('화면에서 문제가 생겼어요. 페이지를 새로 고쳐 주세요.');
});

main();
