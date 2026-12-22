// 창: 유튜브 연결, 좋아요한 곡, 설정.
import { h, fill, toast } from '../dom.js';
import { icon } from '../icons.js';
import { app, connectYouTube, findVideo, rate, searchLink, remember } from '../state.js';

const link = (href, text) => h('a', { href, target: '_blank', rel: 'noopener' }, text);

function sheet(className, ...content) {
  const dialog = h('dialog.sheet', { class: className, onclose: () => dialog.remove(), onclick: (e) => { if (e.target === dialog) dialog.close(); } }, content);
  document.body.append(dialog);
  dialog.showModal();
  return dialog;
}

/** 유튜브 전체 곡 듣기에 필요한 API 키 연결. track이 있으면 그 곡을 검색 화면으로 여는 길도 보여준다. */
export function youtubeDialog(track = null) {
  const input = h('input.find-input', { type: 'password', name: 'youtube-api-key', placeholder: 'AIza로 시작하는 키', 'aria-label': 'YouTube API 키', autocomplete: 'off', spellcheck: false });
  const note = h('p.note', { 'aria-live': 'polite' });
  const submit = h('button.button.primary', { type: 'submit' }, '연결하기');
  const form = h('form.find', {
    onsubmit: async (event) => {
      event.preventDefault();
      if (!input.value.trim()) return;
      submit.disabled = true;
      note.className = 'note';
      note.textContent = '키를 확인하고 있어요…';
      try {
        await connectYouTube(input.value.trim());
        dialog.close();
        toast('유튜브를 연결했어요. 이제 곡을 끝까지 이어 들을 수 있어요.');
      } catch (error) {
        note.className = 'note bad';
        note.textContent = error.message;
      }
      submit.disabled = false;
    },
  }, input, submit);
  const dialog = sheet('guide',
    h('h2', '유튜브 연결하기'),
    h('p', '곡을 유튜브로 끝까지 이어 들으려면 구글에서 무료 API 키를 한 번 만들어야 해요. 하루에 새 곡을 100곡까지 찾을 수 있고, 한 번 찾은 곡은 다시 세지 않아요.'),
    h('ol',
      h('li', link('https://console.cloud.google.com/projectcreate', '구글 클라우드에서 새 프로젝트'), '를 만들어요. 이름은 아무거나 괜찮아요.'),
      h('li', link('https://console.cloud.google.com/apis/library/youtube.googleapis.com', 'YouTube Data API v3'), ' 페이지에서 ‘사용’을 눌러요.'),
      h('li', link('https://console.cloud.google.com/apis/credentials', '사용자 인증 정보'), '에서 ‘사용자 인증 정보 만들기’, ‘API 키’를 차례로 골라요. 제한할 API를 물으면 ‘YouTube Data API v3’만 고르세요.'),
      h('li', '만들어진 키를 복사해서 여기에 붙여 넣어요.')),
    form, note,
    h('p.fine', '키는 이 PC의 data 폴더에만 저장돼요. 다른 사람에게 보여 주지 마세요.'),
    h('div.sheet-end',
      track && h('a.button', { href: searchLink(track), target: 'music-finder-youtube', rel: 'noopener', onclick: () => dialog.close() }, icon('external', 18), h('span', '이 곡만 유튜브에서 검색')),
      h('button.button', { type: 'button', onclick: () => dialog.close() }, '나중에')));
}

/** 좋아요한 곡 목록. */
export function likesDialog(deck) {
  const list = h('ul.likes');
  const note = h('p.note', { 'aria-live': 'polite' });
  const actions = h('div.sheet-end');
  const songs = () => app.style.likes.map((k) => app.library.get(k)?.track).filter(Boolean);
  const draw = () => {
    const tracks = songs();
    fill(list, tracks.map((track) => h('li',
      h('img', { src: track.cover, alt: '', width: 40, height: 40, loading: 'lazy' }),
      h('div.pick-text', h('b', track.title), h('span', track.artist)),
      h('button.quiet', { type: 'button', title: '듣기', 'aria-label': `${track.title} 듣기`, onclick: () => { deck.play(track, undefined, { source: 'likes' }); dialog.close(); } }, icon('play', 20)),
      h('button.quiet', { type: 'button', title: '좋아요 취소', 'aria-label': `${track.title} 좋아요 취소`, onclick: () => { rate(track.key, 'likes'); draw(); } }, icon('close', 20)))));
    if (!tracks.length) fill(note, '아직 좋아요한 곡이 없어요. 곡 옆의 하트를 누르면 여기에 모이고, 그 곡과 비슷한 곡이 더 위로 올라와요.');
    fill(actions,
      tracks.length > 0 && h('button.button', { type: 'button', onclick: () => copy(tracks) }, '목록 복사'),
      tracks.length > 0 && h('button.button.primary', { type: 'button', onclick: () => playlist(tracks, note) }, icon('list', 18), h('span', '유튜브 재생목록으로 열기')),
      h('button.button', { type: 'button', onclick: () => dialog.close() }, '닫기'));
  };
  const dialog = sheet('', h('h2', '좋아요한 곡'), list, note, actions);
  draw();
}

async function copy(tracks) {
  const text = tracks.map((t) => `${t.artist} - ${t.title}\t${app.videos[t.key]?.id ? `https://youtu.be/${app.videos[t.key].id}` : searchLink(t)}`).join('\n');
  try {
    await navigator.clipboard.writeText(text);
    toast(`${tracks.length}곡의 제목과 유튜브 주소를 복사했어요.`);
  } catch {
    toast('복사하지 못했어요. 브라우저에서 클립보드 권한을 허용해 주세요.');
  }
}

/** 유튜브의 이름 없는 임시 재생목록으로 연다. 유튜브 쪽에서 내 재생목록으로 저장할 수 있다. */
async function playlist(tracks, note) {
  if (!app.youtube) {
    youtubeDialog();
    return;
  }
  const ids = [];
  const chosen = tracks.slice(-50);
  for (const [i, track] of chosen.entries()) {
    note.className = 'note';
    note.textContent = `유튜브에서 영상을 찾고 있어요. ${chosen.length}곡 중 ${i + 1}곡`;
    try {
      const video = await findVideo(track);
      if (video) ids.push(video.id);
    } catch (error) {
      toast(error.message, { long: true });
      break;
    }
  }
  if (!ids.length) {
    note.textContent = '유튜브에서 찾은 곡이 없어요.';
    return;
  }
  fill(note, `${ids.length}곡을 찾았어요. `, link(`https://www.youtube.com/watch_videos?video_ids=${ids.join(',')}`, '유튜브에서 재생목록 열기'));
}

export function applyTheme(theme = remember('theme') || 'auto') {
  if (theme === 'auto') delete document.documentElement.dataset.theme;
  else document.documentElement.dataset.theme = theme;
  remember('theme', theme);
}

export function settingsDialog() {
  const theme = remember('theme') || 'auto';
  const themes = [['auto', '윈도우 설정대로'], ['day', '밝게'], ['night', '어둡게']].map(([value, text]) =>
    h('button', { type: 'button', 'aria-pressed': String(value === theme), onclick: (e) => {
      applyTheme(value);
      for (const b of e.currentTarget.parentNode.children) b.setAttribute('aria-pressed', String(b === e.currentTarget));
    } }, text));
  const dialog = sheet('',
    h('h2', '설정'),
    h('h3', '유튜브'),
    app.youtube
      ? h('div.line', h('p', '연결돼 있어요. 곡을 끝까지 이어 들을 수 있어요.'), h('button.button', { type: 'button', onclick: async () => { await connectYouTube('').catch((e) => toast(e.message)); dialog.close(); toast('유튜브 연결을 끊고 저장한 키를 지웠어요.'); } }, '연결 끊기'))
      : h('div.line', h('p', '연결하지 않으면 30초 미리듣기와 유튜브 검색 화면만 쓸 수 있어요.'), h('button.button.primary', { type: 'button', onclick: () => { dialog.close(); youtubeDialog(); } }, '연결하기')),
    h('h3', '화면'),
    h('div.choice', { role: 'group', 'aria-label': '화면 밝기' }, themes),
    h('h3', '저장된 것'),
    h('p', `지금까지 ${app.library.size.toLocaleString('ko')}곡을 분석했어요. 소리는 저장하지 않고 분석한 숫자만 남겨요. 모든 기록은 프로그램 폴더의 data 폴더에 있어요.`),
    h('h3', '쓰는 것들'),
    h('p.fine', '소리 비교: Essentia Discogs-EffNet 모델 (Music Technology Group, UPF, CC BY-NC-SA 4.0). 곡 정보와 미리듣기: ', link('https://www.deezer.com', 'Deezer'), ', ', link('https://www.apple.com/kr/apple-music/', 'Apple Music'), '. 전체 곡 재생: ', link('https://www.youtube.com/t/terms', 'YouTube'), ' (YouTube API 서비스, ', link('https://policies.google.com/privacy', 'Google 개인정보처리방침'), '). 개인용, 비영리로만 쓰세요.'),
    h('div.sheet-end', h('button.button', { type: 'button', onclick: () => dialog.close() }, '닫기')));
}

/** 스타일 이름 바꾸기·지우기. */
export function styleDialog(style, name, { onrename, ondelete }) {
  const input = h('input.find-input', { type: 'text', value: name, maxLength: 40, 'aria-label': '스타일 이름' });
  const dialog = sheet('', h('h2', '스타일 이름'),
    h('form.find', { onsubmit: (e) => { e.preventDefault(); onrename(input.value); dialog.close(); } }, input, h('button.button.primary', { type: 'submit' }, '저장')),
    h('p.fine', '비워 두면 들려준 음악의 느낌으로 이름을 지어요.'),
    h('div.sheet-end',
      h('button.button.danger', { type: 'button', onclick: () => { if (confirm('이 스타일과 좋아요 기록을 지울까요? 되돌릴 수 없어요.')) { ondelete(); dialog.close(); } } }, icon('trash', 18), h('span', '스타일 지우기')),
      h('button.button', { type: 'button', onclick: () => dialog.close() }, '닫기')));
  input.select();
}
