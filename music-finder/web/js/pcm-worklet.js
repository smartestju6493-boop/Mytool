// 들려준 소리를 모노로 모아 2048개씩 넘긴다.
class Pcm extends AudioWorkletProcessor {
  constructor() {
    super();
    this.block = new Float32Array(2048);
    this.at = 0;
  }

  process([input]) {
    if (!input.length) return true;
    const n = input[0].length;
    for (let i = 0; i < n; i++) {
      let s = 0;
      for (const channel of input) s += channel[i];
      this.block[this.at++] = s / input.length;
      if (this.at === this.block.length) {
        this.port.postMessage(this.block, [this.block.buffer]);
        this.block = new Float32Array(2048);
        this.at = 0;
      }
    }
    return true;
  }
}
registerProcessor('pcm', Pcm);
