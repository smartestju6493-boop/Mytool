// 아래쪽 재생 칸: 30초 맛보기와 유튜브 전체 듣기.
import { h, fill, toast, clock } from '../dom.js';
import { icon } from '../icons.js';
import { Player } from '../player.js';
import { app, on, emit, rate, rating, markHeard, findVideo, searchLink, remember, keepSupplied } from '../state.js';
import { youtubeDialog } from './dialogs.js';

const YOUTUBE_WINDOW = 'music-finder-youtube';

class Deck {
  constructor() {
    this.track = null;
    this.mode = remember('mode') === 'video' ? 'video' : 'preview';
    this.past = [];
    this.source = 'ranking'; // 다음 곡을 고르는 곳: 추천 순위 또는 좋아요 목록
    this.failures = 0;
  }

  mount(root) {
    this.root = root;
    this.screen = h('div.screen');
    this.cover = h('img.deck-cover', { alt: '', width: 64, height: 64 });
    this.title = h('b');
    this.artist = h('span');
    this.playButton = h('button.round', { type: 'button', onclick: () => this.toggle() });
    this.like = h('button.quiet.like', { type: 'button', title: '좋아요 (L)', 'aria-label': '좋아요', onclick: () => this.rate('likes') }, icon('heart', 22));
    this.down = h('button.quiet.down', { type: 'button', title: '별로예요, 다음 곡 (D)', 'aria-label': '별로예요, 다음 곡으로', onclick: () => this.rate('dislikes') }, icon('down', 22));
    this.now = h('span.time', '0:00');
    this.end = h('span.time', '0:00');
    this.bar = h('input.seek', { type: 'range', min: '0', max: '1000', value: '0', 'aria-label': '재생 위치', oninput: () => this.player.seek(this.bar.value / 1000) });
    this.volume = h('input.volume', { type: 'range', min: '0', max: '100', 'aria-label': '소리 크기', oninput: () => { this.player.setVolume(this.volume.value / 100); remember('volume', this.volume.value); } });
    this.modes = h('div.choice.mode', { role: 'group', 'aria-label': '듣는 방법' },
      h('button', { type: 'button', data: { mode: 'preview' }, onclick: () => this.setMode('preview') }, '30초씩'),
      h('button', { type: 'button', data: { mode: 'video' }, onclick: () => this.setMode('video') }, '유튜브 전체 곡'));
    this.open = h('a.quiet', { target: YOUTUBE_WINDOW, rel: 'noopener', title: '유튜브에서 열기', 'aria-label': '유튜브에서 열기' }, icon('external', 20));
    fill(root, this.screen, h('div.deck-row',
      h('div.deck-song', this.cover, h('div.deck-text', this.title, this.artist)),
      h('div.deck-main',
        h('div.deck-buttons',
          this.down,
          h('button.quiet', { type: 'button', title: '이전 곡 (←)', 'aria-label': '이전 곡', onclick: () => this.previous() }, icon('prev', 22)),
          this.playButton,
          h('button.quiet', { type: 'button', title: '다음 곡 (→)', 'aria-label': '다음 곡', onclick: () => this.next() }, icon('next', 22)),
          this.like),
        h('div.deck-time', this.now, this.bar, this.end)),
      h('div.deck-side', this.modes, h('label.volume-box', { title: '소리 크기' }, icon('volume', 20), this.volume), this.open)));

    this.player = new Player({
      holder: this.screen,
      onstate: () => this.show(),
      onended: () => this.ended(),
      onfail: (code) => this.failed(code),
    });
    const volume = Number(remember('volume') ?? 80);
    this.volume.value = String(Number.isFinite(volume) ? volume : 80);
    this.player.setVolume(this.volume.value / 100);
    on('ranking', () => this.show());
    this.keys();
    this.media();
  }

  // ── 고르기 ──
  play(track, mode = this.mode, { remember: keep = true, source = 'ranking' } = {}) {
    if (this.track && keep && this.track.key !== track.key) this.past.push(this.track);
    this.track = track;
    this.source = source;
    this.root.hidden = false;
    document.body.classList.add('has-deck');
    this.setMode(mode, false);
    this.start();
    emit('now');
    if (source === 'ranking') keepSupplied();
  }

  playFrom(rows, mode, source = 'ranking') {
    const heard = new Set(app.style.heard);
    const first = rows.find((r) => !heard.has(r.track.key)) || rows[0];
    if (first) this.play(first.track, mode, { source });
  }

  list() {
    if (this.source === 'likes') return app.style.likes.map((k) => app.library.get(k)).filter(Boolean);
    return app.ranking;
  }

  /** 지금 곡 아래에서 아직 안 들은 첫 곡. 아래에 없으면 맨 위부터 찾는다. */
  upcoming() {
    const rows = this.list();
    const at = rows.findIndex((r) => r.track.key === this.track?.key);
    const heard = new Set(app.style.heard);
    const open = (r) => r.track.key !== this.track?.key && (this.source === 'likes' || !heard.has(r.track.key));
    return (rows.slice(at + 1).find(open) || rows.slice(0, Math.max(0, at)).find(open))?.track || null;
  }

  next() {
    const track = this.upcoming();
    if (track) this.play(track, this.mode, { source: this.source });
    else {
      this.player.stop();
      this.show();
      toast('목록의 곡을 모두 들었어요. ‘더 찾기’를 누르면 새 곡을 찾아요.');
    }
  }

  previous() {
    if (this.player.time > 4 || !this.past.length) {
      this.player.seek(0);
      return;
    }
    this.play(this.past.pop(), this.mode, { remember: false, source: this.source });
  }

  // ── 재생 ──
  setMode(mode, restart = true) {
    if (mode === 'video' && !app.youtube) {
      if (restart) {
        youtubeDialog(this.track);
        return;
      }
    }
    const changed = mode !== this.mode;
    this.mode = mode;
    remember('mode', mode);
    this.root.dataset.mode = mode;
    if (changed && restart && this.track) this.start();
    this.show();
  }

  async start() {
    const { track } = this;
    this.show();
    if (this.mode === 'preview') {
      this.player.playPreview(track.key);
      return;
    }
    if (!app.youtube) {
      this.player.stop();
      this.mode = 'preview';
      this.root.dataset.mode = 'preview';
      youtubeDialog(track);
      return;
    }
    this.player.stop();
    this.root.classList.add('loading');
    try {
      const video = await findVideo(track);
      if (this.track !== track || this.mode !== 'video') return;
      if (!video) {
        this.skip(`유튜브에서 ‘${track.title}’을(를) 찾지 못해서 다음 곡으로 넘어갔어요.`);
        return;
      }
      await this.player.playVideo(video.id);
      this.open.href = `https://www.youtube.com/watch?v=${video.id}`;
    } catch (error) {
      if (this.track !== track) return;
      if (error.code === 'quota' || error.code === 'bad_key') {
        toast(error.message, { long: true, action: '30초씩 듣기', onaction: () => this.setMode('preview') });
      } else toast(error.message, { long: true });
    } finally {
      this.root.classList.remove('loading');
      this.show();
    }
  }

  skip(message) {
    this.failures++;
    if (this.failures > 4) {
      this.failures = 0;
      this.player.stop();
      toast('여러 곡을 이어서 재생하지 못했어요. 인터넷 연결을 확인해 주세요.', { long: true });
      return;
    }
    const { track } = this;
    toast(message, { action: '유튜브에서 찾기', onaction: () => window.open(searchLink(track), YOUTUBE_WINDOW) });
    markHeard(track.key);
    this.next();
  }

  failed(code) {
    const name = this.track?.title;
    this.skip(code === 'preview' ? `‘${name}’은(는) 미리듣기가 안 돼서 다음 곡으로 넘어갔어요.` : `‘${name}’ 영상은 여기서 재생할 수 없어서 다음 곡으로 넘어갔어요.`);
  }

  ended() {
    this.failures = 0;
    markHeard(this.track.key);
    this.next();
  }

  toggle() {
    if (!this.track) return;
    if (this.player.kind) this.player.toggle();
    else this.start();
  }

  rate(kind) {
    if (!this.track) return;
    const { track } = this;
    if (kind === 'dislikes') {
      const next = this.upcoming(); // 순위가 바뀌기 전에 다음 곡을 정해 둔다
      rate(track.key, kind);
      markHeard(track.key);
      if (next && rating(track.key) === 'dislikes') this.play(next, this.mode, { source: this.source });
    } else rate(track.key, kind);
    this.show();
  }

  // ── 화면 ──
  show() {
    const { track, player } = this;
    if (!track) return;
    document.body.classList.toggle('has-screen', this.mode === 'video');
    this.cover.src = track.cover || '';
    this.title.textContent = track.title;
    this.artist.textContent = track.artist;
    fill(this.playButton, icon(player.playing ? 'pause' : 'play', 26));
    this.playButton.setAttribute('aria-label', player.playing ? '멈추기' : '재생');
    this.playButton.title = `${player.playing ? '멈추기' : '재생'} (스페이스)`;
    this.like.setAttribute('aria-pressed', String(rating(track.key) === 'likes'));
    for (const b of this.modes.children) b.setAttribute('aria-pressed', String(b.dataset.mode === this.mode));
    const { time, duration } = player;
    this.now.textContent = clock(time);
    this.end.textContent = clock(duration || (this.mode === 'preview' ? 30 : track.duration));
    if (document.activeElement !== this.bar || !this.bar.matches(':active')) this.bar.value = String(duration ? Math.round((time / duration) * 1000) : 0);
    this.bar.style.setProperty('--at', `${duration ? (time / duration) * 100 : 0}%`);
    if (this.mode !== 'video' || !app.videos[track.key]?.id) this.open.href = searchLink(track);
    if (player.playing && time > (this.mode === 'preview' ? 15 : 60)) {
      this.failures = 0;
      markHeard(track.key);
    }
    document.title = player.playing ? `${track.title} - ${track.artist}` : '비슷한 음악 찾기';
    this.prefetch();
  }

  /** 다음 곡의 유튜브 영상을 미리 찾아 두면 끊기지 않고 넘어간다. */
  prefetch() {
    const { player } = this;
    if (this.mode !== 'video' || !player.playing || !player.duration || player.duration - player.time > 25) return;
    const next = this.upcoming();
    if (!next || this.fetched === next.key || app.videos[next.key]) return;
    this.fetched = next.key;
    findVideo(next).catch(() => {});
  }

  keys() {
    addEventListener('keydown', (event) => {
      if (event.ctrlKey || event.metaKey || event.altKey || event.isComposing) return;
      if (event.target.closest?.('input:not([type="range"]), textarea, dialog, select')) return;
      const { code } = event;
      // 한글 입력 상태에서도 되도록 글자가 아니라 자판 위치로 본다
      const act = { ArrowRight: () => this.next(), ArrowLeft: () => this.previous(), KeyL: () => this.rate('likes'), KeyD: () => this.rate('dislikes') }[code];
      if (code === 'Space' && !event.target.closest?.('button, a, summary')) {
        event.preventDefault();
        this.toggle();
      } else if (act && this.track && !(event.target.type === 'range' && code.startsWith('Arrow'))) {
        event.preventDefault();
        act();
      }
    });
  }

  /** 키보드의 재생·다음 곡 단추. */
  media() {
    const session = navigator.mediaSession;
    if (!session) return;
    for (const [name, fn] of [['nexttrack', () => this.next()], ['previoustrack', () => this.previous()], ['play', () => this.toggle()], ['pause', () => this.toggle()]]) {
      try {
        session.setActionHandler(name, fn);
      } catch {
        /* 지원하지 않는 단추는 건너뛴다 */
      }
    }
    on('now', () => {
      if (this.track) session.metadata = new MediaMetadata({ title: this.track.title, artist: this.track.artist, artwork: this.track.cover ? [{ src: this.track.cover }] : [] });
    });
  }
}

export const deck = new Deck();
