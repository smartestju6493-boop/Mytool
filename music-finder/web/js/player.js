// 재생: 30초 미리듣기(<audio>)와 유튜브 공식 플레이어를 같은 방식으로 다룬다.
import { previewUrl } from './api.js';

let youtubeApi = null;
function loadYouTube() {
  youtubeApi ??= new Promise((resolve, reject) => {
    window.onYouTubeIframeAPIReady = () => resolve(window.YT);
    const script = document.createElement('script');
    script.src = 'https://www.youtube.com/iframe_api';
    script.onerror = () => {
      youtubeApi = null;
      reject(new Error('유튜브 플레이어를 불러오지 못했어요. 인터넷 연결을 확인해 주세요.'));
    };
    document.head.append(script);
  });
  return youtubeApi;
}

export class Player {
  /** holder: 유튜브 화면이 들어갈 자리. onstate(), onended(), onfail(code) */
  constructor({ holder, onstate, onended, onfail }) {
    this.holder = holder;
    this.onstate = onstate;
    this.onended = onended;
    this.onfail = onfail;
    this.kind = null; // 'preview' | 'video'
    this.playing = false;
    this.volume = 0.8;
    this.audio = new Audio();
    this.audio.preload = 'auto';
    this.video = null;
    this.wanted = null;

    const { audio } = this;
    const mine = (fn) => () => this.kind === 'preview' && fn();
    audio.addEventListener('playing', mine(() => this.#set(true)));
    audio.addEventListener('pause', mine(() => this.#set(false)));
    audio.addEventListener('timeupdate', mine(() => this.onstate()));
    audio.addEventListener('ended', mine(() => this.onended()));
    audio.addEventListener('error', mine(() => audio.getAttribute('src') && this.onfail('preview')));
    setInterval(() => this.kind === 'video' && this.playing && this.onstate(), 500);
  }

  #set(playing) {
    this.playing = playing;
    this.onstate();
  }

  playPreview(key) {
    this.stop();
    this.kind = 'preview';
    this.audio.volume = this.volume;
    this.audio.src = previewUrl(key);
    this.audio.play().catch((error) => {
      if (error.name === 'NotAllowedError') this.#set(false); // 브라우저가 자동 재생을 막음 → 재생 단추를 누르면 된다
    });
  }

  async playVideo(id) {
    this.stop();
    this.kind = 'video';
    this.wanted = id;
    const YT = await loadYouTube();
    if (this.kind !== 'video' || this.wanted !== id) return; // 기다리는 사이 다른 곡을 눌렀다
    if (this.video?.loadVideoById) {
      this.video.loadVideoById(id);
      return;
    }
    const place = document.createElement('div');
    this.holder.replaceChildren(place);
    this.video = new YT.Player(place, {
      width: '100%',
      height: '100%',
      videoId: id,
      playerVars: { autoplay: 1, playsinline: 1, rel: 0, origin: location.origin },
      events: {
        onReady: ({ target }) => {
          target.setVolume(this.volume * 100);
          if (this.wanted && this.wanted !== id) target.loadVideoById(this.wanted);
          else if (this.kind === 'video') target.playVideo();
        },
        onStateChange: ({ data }) => {
          if (this.kind !== 'video') return;
          if (data === YT.PlayerState.ENDED) this.onended();
          else if (data === YT.PlayerState.PLAYING) this.#set(true);
          else if (data === YT.PlayerState.PAUSED) this.#set(false);
        },
        onError: ({ data }) => this.kind === 'video' && this.onfail(data === 101 || data === 150 ? 'embed' : data === 100 ? 'gone' : 'video'),
      },
    });
  }

  toggle() {
    if (this.kind === 'preview') {
      if (this.audio.paused) this.audio.play().catch(() => {});
      else this.audio.pause();
    } else if (this.kind === 'video') {
      if (this.playing) this.video?.pauseVideo?.();
      else this.video?.playVideo?.();
    }
  }

  stop() {
    if (this.kind === 'preview') {
      this.kind = null;
      this.audio.pause();
      this.audio.removeAttribute('src');
      this.audio.load();
    } else if (this.kind === 'video') {
      this.kind = null;
      this.wanted = null;
      this.video?.stopVideo?.();
    }
    this.playing = false;
  }

  get time() {
    return (this.kind === 'preview' ? this.audio.currentTime : this.video?.getCurrentTime?.()) || 0;
  }

  get duration() {
    const d = this.kind === 'preview' ? this.audio.duration : this.video?.getDuration?.();
    return Number.isFinite(d) ? d : 0;
  }

  seek(fraction) {
    const to = this.duration * fraction;
    if (this.kind === 'preview') this.audio.currentTime = to;
    else if (this.kind === 'video') this.video?.seekTo?.(to, true);
    this.onstate();
  }

  setVolume(value) {
    this.volume = value;
    this.audio.volume = value;
    this.video?.setVolume?.(value * 100);
  }
}
