// 오르골 종이. 곡마다 소리 지문을 32칸 × 5줄의 구멍 무늬로 보여준다.
// 비슷한 곡은 무늬도 비슷하고, 들려준 곡과 같은 자리에 뚫린 구멍은 불이 켜진다.

const NS = 'http://www.w3.org/2000/svg';
const LEVELS = 5;

const hole = (x, y, r) => `M${x - r} ${y}a${r} ${r} 0 1 0 ${2 * r} 0a${r} ${r} 0 1 0 ${-2 * r} 0`;

/** tape: 0~4가 32개, lit: 불을 켤 칸 (없으면 모두 꺼짐) */
export function strip(tape, lit = null, { cell = 9, r = 3.2 } = {}) {
  const svg = document.createElementNS(NS, 'svg');
  const width = tape.length * cell;
  svg.setAttribute('viewBox', `0 0 ${width} ${LEVELS * cell}`);
  svg.setAttribute('class', 'strip');
  svg.setAttribute('aria-hidden', 'true');
  let off = '';
  let on = '';
  tape.forEach((level, i) => {
    const d = hole(i * cell + cell / 2, (LEVELS - 1 - level) * cell + cell / 2, r);
    if (lit?.[i]) on += d;
    else off += d;
  });
  for (const [d, name] of [[off, 'hole'], [on, 'hole lit']]) {
    if (!d) continue;
    const path = document.createElementNS(NS, 'path');
    path.setAttribute('d', d);
    path.setAttribute('class', name);
    svg.append(path);
  }
  return svg;
}

/** 첫 화면의 오르골 종이. '반짝반짝 작은 별'(18세기 프랑스 민요) 첫 두 줄이 뚫려 있다. */
export function melody() {
  const notes = [0, 0, 4, 4, 5, 5, 4, null, 3, 3, 2, 2, 1, 1, 0, null, 4, 4, 3, 3, 2, 2, 1, null, 4, 4, 3, 3, 2, 2, 1, null];
  const cell = 26;
  const rows = 6;
  const width = notes.length * cell;
  const svg = document.createElementNS(NS, 'svg');
  svg.setAttribute('viewBox', `0 0 ${width} ${rows * cell}`);
  svg.setAttribute('class', 'melody');
  svg.setAttribute('aria-hidden', 'true');
  let marks = '';
  let holes = '';
  notes.forEach((note, i) => {
    for (let row = 0; row < rows; row++) {
      const at = [i * cell + cell / 2, (rows - 1 - row) * cell + cell / 2];
      if (row === note) holes += hole(...at, 8.5);
      else marks += hole(...at, 1.3);
    }
  });
  svg.innerHTML = `<path class="mark" d="${marks}"/><path class="hole" d="${holes}"/>`;
  return svg;
}

const ROWS = 12;
const LOW = 110; // 그림에 쓰는 가장 낮은 소리(Hz). 여기서부터 5옥타브를 12줄로 나눈다
const OCTAVES = 5;

/**
 * 듣는 동안 흘러가는 종이. 지금 들리는 소리 중 두드러진 높이에 구멍을 뚫는다.
 * 실제 소리로 그리기 때문에, 구멍이 뚫리지 않으면 소리가 안 들어오고 있는 것이다.
 */
export class LiveTape {
  constructor(canvas) {
    this.canvas = canvas;
    this.columns = [];
    this.analyser = null;
    this.frame = 0;
    this.calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
    this.resize = new ResizeObserver(() => this.#draw(0));
    this.resize.observe(canvas);
  }

  start(analyser) {
    this.analyser = analyser;
    this.bins = new Uint8Array(analyser.frequencyBinCount);
    this.usual = new Float32Array(ROWS).fill(40);
    this.columns = [];
    this.last = performance.now();
    this.progress = 0;
    const loop = (now) => {
      this.frame = requestAnimationFrame(loop);
      this.progress += Math.min(400, now - this.last) / 150; // 한 칸에 0.15초. 다른 탭을 보다 돌아와도 한꺼번에 몰아 뚫지 않는다
      this.last = now;
      while (this.progress >= 1) {
        this.progress -= 1;
        this.columns.push(this.#punch());
        if (this.columns.length > 400) this.columns.shift();
      }
      this.#draw(this.calm ? 0 : this.progress);
    };
    this.frame = requestAnimationFrame(loop);
  }

  stop() {
    cancelAnimationFrame(this.frame);
    this.analyser = null;
  }

  #punch() {
    this.analyser.getByteFrequencyData(this.bins);
    const hz = this.analyser.context.sampleRate / this.analyser.fftSize;
    const level = new Float32Array(ROWS);
    for (let row = 0; row < ROWS; row++) {
      const from = Math.max(1, Math.floor((LOW * 2 ** ((row / ROWS) * OCTAVES)) / hz));
      const to = Math.max(from + 1, Math.ceil((LOW * 2 ** (((row + 1) / ROWS) * OCTAVES)) / hz));
      for (let i = from; i < to; i++) level[row] = Math.max(level[row], this.bins[i]);
    }
    const punched = [];
    for (let row = 0; row < ROWS; row++) {
      const over = level[row] - this.usual[row];
      this.usual[row] += (level[row] - this.usual[row]) * 0.12;
      if (level[row] > 60 && over > 6) punched.push([over, row]);
    }
    return punched.sort((a, b) => b[0] - a[0]).slice(0, 4).map(([, row]) => row);
  }

  #draw(shift) {
    const { canvas } = this;
    const ratio = devicePixelRatio || 1;
    const w = canvas.clientWidth;
    const hgt = canvas.clientHeight;
    if (!w || !hgt) return;
    if (canvas.width !== Math.round(w * ratio) || canvas.height !== Math.round(hgt * ratio)) {
      canvas.width = Math.round(w * ratio);
      canvas.height = Math.round(hgt * ratio);
    }
    const g = canvas.getContext('2d');
    const style = getComputedStyle(canvas);
    g.setTransform(ratio, 0, 0, ratio, 0, 0);
    g.clearRect(0, 0, w, hgt);
    const cell = hgt / ROWS;
    const count = Math.ceil(w / cell) + 1;
    const mark = style.getPropertyValue('--mark').trim();
    const holeColor = style.getPropertyValue('--hole').trim();
    const lit = style.getPropertyValue('--lit').trim();
    for (let c = 0; c < count; c++) {
      const x = w - (c + shift) * cell - cell / 2;
      const column = this.columns[this.columns.length - 1 - c];
      for (let row = 0; row < ROWS; row++) {
        const open = column?.includes(row);
        g.fillStyle = open ? (c < 3 ? lit : holeColor) : mark;
        g.beginPath();
        g.arc(x, hgt - (row + 0.5) * cell, open ? cell * 0.36 : 1.2, 0, 7);
        g.fill();
      }
    }
  }
}
