// 들려주기: 유튜브 링크·곡 제목, PC 소리, 마이크, 음악 파일.
import { h, fill, toast } from '../dom.js';
import { icon } from '../icons.js';
import { getJson, getBytes } from '../api.js';
import { decode } from '../analyzer.js';
import { listen, CaptureError } from '../capture.js';
import { LiveTape } from '../tape.js';
import { summarize, phrase } from '../ranker.js';
import { app, addSeed, updateSeed, explore, remember } from '../state.js';

const ENOUGH = 30; // 이만큼 들으면 알아서 끝낸다
const AT_LEAST = 8;
const SURE = 1.9; // 제목과 가수가 모두 맞은 것으로 보는 점수

/** 곡 하나를 미리듣기로 분석해서 '들려준 음악'에 넣는다. */
async function chooseTrack(track) {
  const known = app.library.get(track.key);
  let record;
  if (known) record = known.buffer.slice(known.offset, known.offset + 1784);
  else {
    record = await app.analyzer.analyze(await decode(await getBytes(`preview/${track.key}`)), true);
    app.library.add(track, record.slice(0));
  }
  addSeed({ kind: 'song', ...track }, record);
}

function trackButton(track, onclick) {
  return h('button.pick', { type: 'button', onclick },
    h('img', { src: track.cover, alt: '', width: 40, height: 40, loading: 'lazy' }),
    h('span.pick-text', h('b', track.title), h('span', track.artist)));
}

/** 들려주기 칸. big이면 첫 화면용 큰 모양. */
export function listenPanel({ big = false } = {}) {
  const input = h('input.find-input', { type: 'text', name: 'q', placeholder: '유튜브 링크나 곡 제목', autocomplete: 'off', spellcheck: false, 'aria-label': '유튜브 링크나 곡 제목' });
  const submit = h('button.button.primary', { type: 'submit' }, icon('search', 18), h('span', '찾기'));
  const answer = h('div.answer', { 'aria-live': 'polite' });
  const file = h('input', { type: 'file', accept: 'audio/*,video/mp4,.flac,.m4a,.ogg,.opus,.webm', multiple: true, hidden: true });
  let turn = 0;

  const say = (...content) => fill(answer, ...content);
  const pick = async (track) => {
    const mine = ++turn;
    say(h('p.note', `‘${track.title}’을(를) 들어 보고 있어요…`));
    try {
      await chooseTrack(track);
      if (mine === turn) {
        say();
        input.value = '';
      }
    } catch (error) {
      if (mine === turn) say(h('p.note.bad', error.code === 'no_preview' ? '이 곡은 미리듣기가 없어요. 다른 결과를 고르거나 곡을 직접 들려주세요.' : `곡을 분석하지 못했어요. ${error.message}`));
    }
  };

  const form = h('form.find', {
    onsubmit: async (event) => {
      event.preventDefault();
      const query = input.value.trim();
      if (!query) {
        input.focus();
        return;
      }
      const mine = ++turn;
      say(h('p.note', '찾고 있어요…'));
      try {
        const { video, tracks } = await getJson(`find?q=${encodeURIComponent(query)}`);
        if (mine !== turn) return;
        if (!tracks.length) {
          say(h('p.note', video
            ? `‘${video.title}’ 영상의 곡을 음악 목록에서 찾지 못했어요. 영상을 틀어 둔 채 ‘PC에서 나오는 소리 듣기’를 누르면 직접 듣고 찾을 수 있어요.`
            : '맞는 곡이 없어요. 가수 이름을 함께 넣어 보거나, 곡을 틀고 직접 들려주세요.'));
          return;
        }
        if (video && tracks[0].match >= SURE) {
          await pick(tracks[0]);
          return;
        }
        say(h('p.note', video ? `‘${video.title}’ 영상의 곡이 어떤 건가요?` : '어떤 곡인가요?'),
          h('div.picks', tracks.slice(0, 6).map((track) => trackButton(track, () => pick(track)))));
      } catch (error) {
        if (mine === turn) say(h('p.note.bad', error.message));
      }
    },
  }, input, submit);

  file.addEventListener('change', () => {
    hearFiles([...file.files]);
    file.value = '';
  });

  return h(big ? 'section.listen.big' : 'section.listen', { 'aria-label': '음악 들려주기' },
    form,
    h('div.ways',
      h('button.button.way', { type: 'button', onclick: () => (remember('shared') ? openListening('system') : shareGuide()) }, icon('sound', 18), h('span', 'PC에서 나오는 소리 듣기')),
      h('button.button.way', { type: 'button', onclick: () => openListening('mic') }, icon('mic', 18), h('span', '마이크로 듣기')),
      h('button.button.way', { type: 'button', onclick: () => file.click() }, icon('file', 18), h('span', '음악 파일 고르기'))),
    file, answer);
}

// ── 음악 파일 ─────────────────────────────────────────────

export async function hearFiles(files) {
  const music = files.filter((f) => /^(audio|video)\//.test(f.type) || /\.(mp3|m4a|flac|wav|ogg|opus|aac|webm|mp4|wma)$/i.test(f.name)).slice(0, 5);
  if (!music.length) {
    toast('음악 파일이 아니에요. mp3, m4a, flac, wav 같은 파일을 넣어 주세요.');
    return;
  }
  for (const f of music) {
    const name = f.name.replace(/\.[^.]+$/, '');
    toast(`‘${name}’을(를) 들어 보고 있어요…`);
    try {
      const record = await app.analyzer.analyze(await decode(await f.arrayBuffer()), true);
      const seed = { kind: 'file', title: name, artist: '', cover: '' };
      const tidy = name.replace(/^\d{1,3}[\s.\-_]+/, '').replace(/_/g, ' ');
      const found = await getJson(`find?q=${encodeURIComponent(tidy)}`).catch(() => ({ tracks: [] }));
      const top = found.tracks[0];
      if (top?.match >= SURE) Object.assign(seed, identity(top)); // 파일 이름으로 가수를 알아내면 비슷한 가수부터 찾을 수 있다
      addSeed(seed, record);
    } catch (error) {
      toast(error.message === 'too-short' ? `‘${name}’은(는) 너무 짧아요. 3초보다 긴 음악이어야 해요.` : `‘${name}’을(를) 읽지 못했어요. 이 브라우저가 모르는 형식일 수 있어요.`, { long: true });
    }
  }
}

const identity = ({ key, title, artist, artistId, appleArtistId, cover, isrc, link }) => ({ kind: 'song', key, title, artist, artistId, appleArtistId, cover, isrc, link });

/** 직접 들려준 소리에 곡 이름을 붙인다. 가수를 알면 비슷한 가수부터 찾을 수 있다. */
export function nameSeed(seed) {
  const answer = h('div.answer');
  const input = h('input.find-input', { type: 'text', placeholder: '가수와 곡 제목', 'aria-label': '가수와 곡 제목', autocomplete: 'off' });
  const dialog = h('dialog.sheet', { onclose: () => dialog.remove() },
    h('h2', '어떤 곡이었나요?'),
    h('p', '곡을 알려 주면 비슷한 가수들부터 찾아서 더 잘 맞는 곡이 나와요. 느낌은 직접 들은 소리를 그대로 써요.'),
    h('form.find', {
      onsubmit: async (event) => {
        event.preventDefault();
        if (!input.value.trim()) return;
        fill(answer, h('p.note', '찾고 있어요…'));
        try {
          const { tracks } = await getJson(`find?q=${encodeURIComponent(input.value.trim())}`);
          fill(answer, tracks.length
            ? h('div.picks', tracks.slice(0, 6).map((track) => trackButton(track, () => {
                updateSeed(seed, identity(track));
                dialog.close();
                explore(2);
              })))
            : h('p.note', '맞는 곡이 없어요. 가수 이름이나 제목을 조금 바꿔 보세요.'));
        } catch (error) {
          fill(answer, h('p.note.bad', error.message));
        }
      },
    }, input, h('button.button.primary', { type: 'submit' }, icon('search', 18), h('span', '찾기'))),
    answer,
    h('div.sheet-end', h('button.button', { type: 'button', onclick: () => dialog.close() }, '닫기')));
  document.body.append(dialog);
  dialog.showModal();
}

// ── 직접 듣기 ─────────────────────────────────────────────

/** 브라우저의 공유 창은 처음 보면 헷갈려서, 한 번 성공할 때까지는 무엇을 골라야 하는지 먼저 알려 준다. */
function shareGuide() {
  const dialog = h('dialog.sheet.guide', { onclose: () => dialog.remove() },
    h('h2', 'PC에서 나오는 소리 듣기'),
    h('p', '음악을 틀어 둔 채로 시작하세요. 다음 창에서 소리가 나오는 곳을 고르면 돼요.'),
    h('ul',
      h('li', h('b', '유튜브처럼 브라우저 탭이라면 '), '‘Chrome 탭’에서 그 탭을 고르고 ‘탭 오디오도 공유’를 켜요.'),
      h('li', h('b', '멜론이나 스포티파이 같은 프로그램이라면 '), '‘전체 화면’을 고르고 ‘시스템 오디오도 공유’를 켜요.')),
    h('p.fine', '화면은 쓰지 않고 소리만 들어요. 소리도 분석이 끝나면 바로 버려요.'),
    h('div.sheet-end',
      h('button.button', { type: 'button', onclick: () => dialog.close() }, '그만두기'),
      h('button.button.primary', { type: 'button', onclick: () => { dialog.close(); openListening('system'); } }, '소리 고르기')));
  document.body.append(dialog);
  dialog.showModal();
}

let listening = null;

export async function openListening(source) {
  if (listening) return;
  let session;
  try {
    listening = true;
    session = await listen(source);
  } catch (error) {
    if (!(error instanceof CaptureError && error.code === 'cancelled')) toast(error.message, { long: true });
    return;
  } finally {
    listening = null;
  }
  listening = session;
  if (source === 'system') remember('shared', '1');

  const canvas = h('canvas.live');
  const heading = h('h2', '듣고 있어요');
  const guess = h('p.guess', { 'aria-live': 'polite' }, source === 'mic' ? '마이크 가까이에서 음악을 틀어 주세요.' : '음악을 계속 틀어 두세요.');
  const bar = h('div.listen-bar', h('i'));
  const enough = h('button.button.primary', { type: 'button', disabled: true, onclick: () => finish() }, '이 정도면 됐어요');
  const dialog = h('dialog.sheet.listening', { oncancel: (e) => { e.preventDefault(); cancel(); } },
    canvas, heading, guess, bar,
    h('div.sheet-end', h('button.button', { type: 'button', onclick: () => cancel() }, '그만두기'), enough));
  document.body.append(dialog);
  dialog.showModal();
  const live = new LiveTape(canvas);
  live.start(session.spectrum);

  let busy = false;
  let closed = false;
  let guessed = 0;
  const close = () => {
    closed = true;
    clearInterval(timer);
    live.stop();
    session.stop();
    listening = null;
    dialog.close();
    dialog.remove();
  };
  const cancel = () => close();

  const finish = async () => {
    if (closed) return;
    clearInterval(timer);
    const audio = session.audio(45);
    session.stop();
    live.stop();
    enough.disabled = true;
    heading.textContent = '느낌을 정리하고 있어요';
    try {
      const record = await app.analyzer.analyze(audio, true);
      close();
      const time = new Intl.DateTimeFormat('ko', { hour: 'numeric', minute: '2-digit' }).format(new Date());
      addSeed({ kind: 'sound', title: `${time}에 들은 음악`, artist: '', cover: '' }, record);
    } catch (error) {
      close();
      toast(error.message === 'silent' ? '소리가 들어오지 않아서 분석하지 못했어요. 음악이 나오는지, 오디오 공유를 켰는지 확인해 주세요.' : '음악을 분석하지 못했어요. 조금 더 길게 들려주세요.', { long: true });
    }
  };

  session.onend = () => (session.seconds >= AT_LEAST && session.peak > 0.003 ? finish() : (close(), toast('공유가 끝나서 듣기를 멈췄어요. 8초보다 길게 들려주세요.')));

  const timer = setInterval(async () => {
    const { seconds, peak } = session;
    const quiet = peak < 0.003;
    bar.firstChild.style.width = `${Math.min(100, (seconds / ENOUGH) * 100)}%`;
    enough.disabled = quiet || seconds < AT_LEAST;
    if (quiet) {
      if (seconds > 4) guess.textContent = source === 'mic' ? '아직 소리가 안 들려요. 마이크가 켜져 있는지 확인해 주세요.' : '아직 소리가 안 들려요. 음악이 나오는지, 공유할 때 오디오를 함께 켰는지 확인해 주세요.';
      return;
    }
    if (seconds >= ENOUGH) {
      finish();
      return;
    }
    if (!busy && seconds >= 5 && seconds - guessed >= 3) {
      busy = true;
      guessed = seconds;
      try {
        const record = await app.analyzer.analyze(session.audio(12), true);
        if (!closed) guess.textContent = `${phrase(summarize([app.ranker.prepare(record)]))} 같아요.`;
      } catch {
        /* 아직 소리가 모자라면 다음 번에 다시 본다 */
      }
      busy = false;
    }
  }, 250);
}
