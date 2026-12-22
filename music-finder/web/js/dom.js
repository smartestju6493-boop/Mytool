// DOM을 짧게 쓰기 위한 도우미.

/** h('button.primary', { onclick }, '글자', 자식…) */
export function h(tag, props, ...children) {
  if (props instanceof Node || typeof props === 'string' || Array.isArray(props)) {
    children.unshift(props);
    props = null;
  }
  const [name, ...classes] = tag.split('.');
  const el = document.createElement(name || 'div');
  if (classes.length) el.className = classes.join(' ');
  for (const [key, value] of Object.entries(props || {})) {
    if (value === undefined || value === null || value === false) continue;
    if (key === 'class') el.className += ` ${value}`;
    else if (key === 'style' && typeof value === 'object') Object.assign(el.style, value);
    else if (key === 'data') Object.assign(el.dataset, value);
    else if (key.startsWith('on')) el.addEventListener(key.slice(2), value);
    else if (key in el && typeof value !== 'string' && key !== 'list') el[key] = value;
    else el.setAttribute(key, value === true ? '' : value);
  }
  add(el, children);
  return el;
}

function add(el, children) {
  for (const child of children.flat(3)) {
    if (child === null || child === undefined || child === false) continue;
    el.append(child);
  }
}

export function fill(el, ...children) {
  el.replaceChildren();
  add(el, children);
  return el;
}

export const $ = (selector, root = document) => root.querySelector(selector);

/** 화면 아래에 잠깐 뜨는 알림. */
export function toast(message, { action, onaction, long = false } = {}) {
  const box = $('#toasts');
  const item = h('div.toast', { role: 'status' }, h('span', message), action && h('button.toast-action', { type: 'button', onclick: () => { onaction?.(); item.remove(); } }, action));
  while (box.children.length > 2) box.firstChild.remove();
  box.append(item);
  setTimeout(() => item.remove(), long ? 9000 : 5000);
  return item;
}

export const clock = (seconds) => {
  const s = Math.max(0, Math.floor(seconds || 0));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
};

/** 짧은 시간에 여러 번 불려도 한 번만 실행한다. */
export function throttle(fn, wait) {
  let timer = null;
  let last = 0;
  const run = () => {
    timer = null;
    last = performance.now();
    fn();
  };
  return () => {
    if (timer) return;
    timer = setTimeout(run, Math.max(0, wait - (performance.now() - last)));
  };
}
