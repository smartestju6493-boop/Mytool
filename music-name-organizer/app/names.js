// 유튜브 제목 같은 파일 이름에서 "제목"과 "가수"를 골라냅니다.
// 이전에 정리한 기록(원래 이름 -> 새 이름)을 보고 가수 이름 표기를 배웁니다.
(function (root) {
  'use strict';
  const JUNK = /가사|lyrics?|\blyr\b|official|뮤직비디오|\bm\s*\/\s*v\b|\bmv\b|해석|번역|발음|자막|audio|video|visuali[sz]er|\bost\b|직키픽|최초\s*공개|\bprod\b|쇼미더머니|remaster|\bk-?pop\b|방송|\[가$/i;
  const OPEN = '([{【［《〈『「（', CLOSE = ')]}】］》〉』」）';
  const HANGUL = /[가-힣]/, LATIN = /[A-Za-z]/, KANA = /[\u3040-\u30ff\u4e00-\u9fff]/;
  const EMOJI = /[\p{Extended_Pictographic}\u{1F1E6}-\u{1F1FF}\u{1F3FB}-\u{1F3FF}\uFE0F\u200D⊹]+/gu;

  const squash = s => s.replace(/\s+/g, ' ').trim();
  const key = s => (s || '').normalize('NFKC').toLowerCase().replace(/[\s'’‘"“”`.,!?~·・\-_()[\]]/g, '');

  function splitExt(file) {
    const m = /^(.*)(\.[A-Za-z0-9]{1,5})$/s.exec(file);
    return m ? [m[1], m[2]] : [file, ''];
  }

  // 괄호 묶음 중 가사·MV·feat 같은 말이 든 것을 지웁니다. 닫히지 않은 괄호도 처리합니다.
  function dropBrackets(s) {
    let out = '', i = 0;
    while (i < s.length) {
      const o = OPEN.indexOf(s[i]);
      if (o < 0) { out += s[i++]; continue; }
      let depth = 0, j = i;
      for (; j < s.length; j++) {
        if (OPEN.includes(s[j])) depth++;
        else if (CLOSE.includes(s[j]) && --depth === 0) break;
      }
      const closed = j < s.length;
      const inner = s.slice(i + 1, closed ? j : s.length);
      const whole = s.slice(i, closed ? j + 1 : s.length);
      const feat = /^\s*(feat|ft|with|prod)\b\.?/i.test(inner);
      const year = /^\s*(19|20)\d\d\s*$/.test(inner);
      if (JUNK.test(inner) || feat || year || !inner.trim() || !closed) out += ' ';
      else out += whole;
      i = closed ? j + 1 : s.length;
    }
    return out;
  }

  // "버즈(Buzz)" -> 버즈,  "EPIK HIGH (에픽하이)" -> 에픽하이
  function pickScript(s) {
    const m = /^(.*?)\s*[(（]([^()（）]*)[)）]\s*(.*)$/.exec(s);
    if (!m) return squash(s);
    const [, a, b, c] = m;
    if (c.trim()) return squash(s);
    if (!a.trim()) return squash(b);
    if (HANGUL.test(a) && !HANGUL.test(b)) return squash(a);
    if (!HANGUL.test(a) && HANGUL.test(b)) return squash(b);
    return squash(s);
  }

  function variants(s) {
    const m = /^(.*?)\s*[(（]([^()（）]*)[)）]\s*$/.exec(s);
    return (m ? [squash(s), squash(m[1]), squash(m[2])] : [squash(s)]).filter(Boolean);
  }

  function parse(file) {
    let s = splitExt(file)[0].normalize('NFC').replace(/([\])）])-\d+$/, '$1');
    // 저장 앱이 긴 이름의 뒤를 잘라 "...(Audio)"로 저장한 경우
    const cut = /\(audio\)\s*$/i.test(s) && [...s].length >= 66 && !/[\])）]\s*\(audio\)\s*$/i.test(s);
    let prefix = '';
    s = s.replace(/[\u{1D400}-\u{1D7FF}]/gu, c => c.normalize('NFKC'));      // 𝐏𝐚𝐩𝐞𝐫 -> Paper
    s = s.replace(/\((audio|video)\)\s*$/i, '');
    s = s.replace(/[⧸／]/g, '/').replace(/[ㅣ｜]/g, '|').replace(/：/g, ': ').replace(/[＂]/g, '"').replace(/–|—/g, '-');
    // "낚시 문구__가수_-_제목" 은 뒤쪽만 씁니다.
    if (/_-_/.test(s) && /__/.test(s)) {
      const parts = s.split('__').filter(p => /_-_/.test(p));
      if (parts.length) s = parts[parts.length - 1];
    }
    if (s.includes('_') && (s.match(/_/g).length > (s.match(/ /g) || []).length)) s = s.replace(/_/g, ' ');
    // 이모지나 "문구: " 뒤에 "가수 - 제목" 이 오면 그 부분만 씁니다.
    const byEmoji = s.split(EMOJI).filter(p => / - /.test(p));
    if (byEmoji.length) { prefix = s.slice(0, s.lastIndexOf(byEmoji[byEmoji.length - 1])); s = byEmoji[byEmoji.length - 1]; }
    s = s.replace(EMOJI, ' ');
    const colon = s.lastIndexOf(': ');
    if (colon >= 0 && / - /.test(s.slice(colon))) { prefix = s.slice(0, colon); s = s.slice(colon + 2); }
    const bar = s.split('|').filter(p => / - /.test(p));
    if (s.includes('|') && bar.length) s = bar[0];
    // [ ] 가 - - 로 바뀌어 저장된 "-가사/Lyrics-", "-클래식 OST-"
    s = s.replace(/\s-([^\s-][^-]*(?:-[^\s-][^-]*)*)-(?=\s|$)/g, ' ');
    s = s.replace(/^\s*\[[^\]]*\]\s*(?=\S)/, '');                              // 맨 앞의 [최초 공개], [M/V]
    const who = /^\s*【([^】]+)】\s*(?=\S)/.exec(s);                          // 【가수】제목
    if (who && !/ - /.test(s)) s = `${who[1]} - ${s.slice(who[0].length)}`;
    s = dropBrackets(s);
    s = s.replace(/\s\/+\s.*$/, m => JUNK.test(m) || !m.replace(/[\s/]/g, '') ? ' ' : m).replace(/\/.*$/, m => JUNK.test(m) ? ' ' : m);
    s = s.replace(/\s(feat|ft)\b\.?\s?.*?(?=\s-\s|$)/gi, ' ');
    let prev;
    do {
      prev = s;
      s = squash(s).replace(/\s*(\bspecial\b\s*)?\b(official\s*)?(music\s*|lyrics?\s*)?(video|mv|m\/v|audio)\b\s*$/i, '').replace(/\s*(가사|lyrics?|official|가사한국어자막|가사 번역 라이브 비디오)\s*$/i, '').replace(/[\s|/]+$/, '');
    } while (s !== prev);
    s = squash(s.replace(/^[\s|/:;,.]+/, ''));

    let left = '', right = '';
    const q = /^(.+?)\s*['‘"“]([^'’"”]+)['’"”]\s*$/.exec(s);
    const d = / - /.exec(s) || /\s-(?=\S)/.exec(s);
    if (d) { left = s.slice(0, d.index); right = s.slice(d.index + d[0].length); }
    else if (q) { left = q[1]; right = q[2]; }
    else return { artist: '', title: tidy(s), names: [], cut };
    right = right.replace(/^\s*['‘"“]([^'’"”]+)['’"”]\s*$/, '$1');
    let title = tidy(right), unsure = cut;
    // "한국어 제목: 가수 - 일본어 원제" 는 앞의 한국어 제목을 씁니다.
    prefix = squash(prefix.replace(/\[[^\]]*\]/g, ' ').replace(EMOJI, ' ').replace(/:\s*$/, ''));
    if (KANA.test(title) && !HANGUL.test(title) && HANGUL.test(prefix)) { title = prefix; unsure = true; }
    return { artist: pickScript(left), title, names: variants(squash(left)), cut: unsure };
  }

  function tidy(s) {
    s = pickScript(squash(s));
    const twin = /^(.+?)\s*[[(](.+?)[\])]$/.exec(s);
    if (twin && key(twin[1]) === key(twin[2])) s = twin[1];
    if (/^[가-힣]/.test(s)) s = s.replace(/\s+[\u3040-\u30ff\u4e00-\u9fff][\u3040-\u30ff\u4e00-\u9fff\s]*(\([^)]*\))?$/, '');
    return squash(s);
  }

  // 기록에서 아는 가수와 표기 바꿈(예: Kenshi Yonezu -> 요네즈 켄시)을 배웁니다.
  function learn(pairs) {
    const known = new Map(), alias = new Map();
    for (const p of pairs) {
      const f = splitFinal(p.to);
      if (f.artist) known.set(key(f.artist), f.artist);
    }
    for (const p of pairs) {
      const f = splitFinal(p.to), r = parse(p.from);
      if (!f.artist || !r.artist) continue;
      if (r.names.some(n => key(n) === key(f.title)) || key(r.title) === key(f.artist)) continue;   // 순서가 뒤집힌 이름
      for (const n of r.names) { const a = key(n); if (a && !known.has(a)) alias.set(a, f.artist); }
    }
    return { known, alias };
  }

  function splitFinal(file) {
    const s = splitExt(file)[0].replace(/ \(중복\)$/, '');
    const i = s.lastIndexOf(' - ');
    return i < 0 ? { title: s, artist: '' } : { title: s.slice(0, i), artist: s.slice(i + 3) };
  }

  function suggest(file, mem) {
    const r = parse(file);
    mem = mem || { known: new Map(), alias: new Map() };
    const who = s => mem.known.get(key(s)) || mem.alias.get(key(s)) || '';
    let { artist, title } = r;
    const a = who(artist) || r.names.map(who).find(Boolean) || '', t = who(title);
    if (a) artist = a;
    else if (t && artist) { title = r.artist; artist = t; }          // "제목 - 가수" 순서로 된 이름
    else if (!artist) {
      const m = /^(.+?)\s*[(（]([^()（）]+)[)）]$/.exec(title);
      if (m && who(m[2])) { artist = who(m[2]); title = squash(m[1]); }
      else for (const [k, v] of mem.known) {                          // "윤종신 오르막길"
        if (title.length > v.length + 1 && title.startsWith(v + ' ') && k.length > 1) { artist = v; title = squash(title.slice(v.length)); break; }
      }
    }
    return { artist, title, sure: !!(artist && title && (a || t) && !r.cut) };
  }

  const BAD = /[\\/:*?"<>|\u0000-\u001f]/g;
  function build(title, artist, ext) {
    const c = s => squash((s || '').replace(BAD, ' '));
    const t = c(title), a = c(artist).replace(/\.+$/, '');
    return t && a ? `${t} - ${a}${ext}` : '';
  }

  const api = { parse, learn, suggest, splitFinal, splitExt, build, key };
  if (typeof module !== 'undefined') module.exports = api; else root.Names = api;
})(this);
