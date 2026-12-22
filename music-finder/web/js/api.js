// 로컬 서버(app/server.py)와 주고받기.
const token = document.querySelector('meta[name="app-token"]').content;

export class ApiError extends Error {
  constructor(message, code) {
    super(message);
    this.code = code;
  }
}

async function call(path, options = {}) {
  let response;
  try {
    response = await fetch(`/api/${path}`, { ...options, headers: { 'X-App-Token': token, ...options.headers } });
  } catch (error) {
    if (error.name === 'AbortError') throw error;
    throw new ApiError('프로그램이 꺼져 있어요. start.bat을 다시 실행한 뒤 이 페이지를 새로 고쳐 주세요.', 'offline');
  }
  if (!response.ok) {
    let info = {};
    try {
      info = await response.json();
    } catch {
      /* 본문이 JSON이 아니면 기본 문구를 쓴다 */
    }
    throw new ApiError(info.error || `요청이 실패했어요 (${response.status})`, info.code || 'error');
  }
  return response;
}

export const getJson = async (path, options) => (await call(path, options)).json();
export const getBytes = async (path, options) => (await call(path, options)).arrayBuffer();
export const postJson = async (path, body) =>
  (await call(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })).json();
export const postBytes = async (path, body) =>
  (await call(path, { method: 'POST', headers: { 'Content-Type': 'application/octet-stream' }, body })).json();

/** <audio>에 넣을 미리듣기 주소. */
export const previewUrl = (key) => `/api/preview/${key}?t=${encodeURIComponent(token)}`;

/** AI 모델 같은 정적 파일. */
export async function getFile(path) {
  const response = await fetch(path);
  if (!response.ok) throw new ApiError(`파일을 읽지 못했어요: ${path}`, 'file');
  return response.arrayBuffer();
}
