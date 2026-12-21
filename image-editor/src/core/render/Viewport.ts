import type { Point, Size } from '../geometry'

/**
 * 화면에 문서를 어떻게 보여 줄지 (확대 배율과 위치).
 *
 *   화면 좌표 = 문서 좌표 × zoom + pan
 *
 * 화면 좌표는 캔버스 요소 왼쪽 위 기준 CSS 픽셀이다.
 * 값이 바뀌면 새 객체를 만든다 (불변). 그래서 React가 바뀐 것만 다시 그릴 수 있다.
 */
export interface Viewport {
  readonly zoom: number
  readonly panX: number
  readonly panY: number
}

export const MIN_ZOOM = 0.01
export const MAX_ZOOM = 32
export const INITIAL_VIEWPORT: Viewport = { zoom: 1, panX: 0, panY: 0 }

/** 확대/축소 버튼과 Ctrl+= / Ctrl+- 가 거쳐 가는 배율 (포토샵과 같은 단계) */
export const ZOOM_PRESETS = [
  0.01, 0.02, 0.03, 0.04, 0.05, 0.0625, 0.0833, 0.125, 0.1667, 0.25, 0.3333, 0.5, 0.6667, 1, 2, 3, 4, 5, 6, 7, 8,
  12, 16, 32,
]

export function clampZoom(zoom: number): number {
  return Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, zoom))
}

export function screenToDoc(v: Viewport, p: Point): Point {
  return { x: (p.x - v.panX) / v.zoom, y: (p.y - v.panY) / v.zoom }
}

export function docToScreen(v: Viewport, p: Point): Point {
  return { x: p.x * v.zoom + v.panX, y: p.y * v.zoom + v.panY }
}

/** anchor(화면 좌표) 아래의 문서 지점이 그대로 있도록 배율을 바꾼다. */
export function zoomAt(v: Viewport, zoom: number, anchor: Point): Viewport {
  const z = clampZoom(zoom)
  const d = screenToDoc(v, anchor)
  return { zoom: z, panX: anchor.x - d.x * z, panY: anchor.y - d.y * z }
}

export function panBy(v: Viewport, dx: number, dy: number): Viewport {
  return { zoom: v.zoom, panX: v.panX + dx, panY: v.panY + dy }
}

/** 마우스 휠 한 번의 움직임을 배율 변화량(곱할 값)으로 바꾼다. 휠 한 칸(약 100px)에 약 1.2배. */
export function wheelZoomFactor(deltaY: number, deltaMode: number): number {
  // deltaMode: 0 = 픽셀, 1 = 줄, 2 = 페이지
  const px = deltaMode === 1 ? deltaY * 16 : deltaMode === 2 ? deltaY * 400 : deltaY
  const limited = Math.max(-200, Math.min(200, px))
  return Math.exp(-limited * 0.0018)
}

/** 다음(1) 또는 이전(-1) 단계 배율 */
export function stepZoom(zoom: number, direction: 1 | -1): number {
  const eps = 1e-6
  if (direction > 0) {
    return ZOOM_PRESETS.find((z) => z > zoom * (1 + eps)) ?? MAX_ZOOM
  }
  for (let i = ZOOM_PRESETS.length - 1; i >= 0; i--) {
    if (ZOOM_PRESETS[i] < zoom * (1 - eps)) return ZOOM_PRESETS[i]
  }
  return MIN_ZOOM
}

/** 주어진 배율로 문서를 화면 가운데에 놓는다. */
export function centered(doc: Size, view: Size, zoom: number): Viewport {
  const z = clampZoom(zoom)
  return {
    zoom: z,
    panX: (view.width - doc.width * z) / 2,
    panY: (view.height - doc.height * z) / 2,
  }
}

export interface FitOptions {
  /** 문서와 화면 가장자리 사이 여백 (CSS 픽셀) */
  padding?: number
  /** 이 배율보다 크게 확대하지 않는다. 이미지를 열 때는 1(100%)을 넘기지 않는다. */
  maxZoom?: number
}

/** 문서 전체가 화면에 들어오도록 맞춘다. */
export function fitToView(doc: Size, view: Size, options: FitOptions = {}): Viewport {
  const padding = options.padding ?? 24
  const maxZoom = options.maxZoom ?? MAX_ZOOM
  const availW = Math.max(1, view.width - padding * 2)
  const availH = Math.max(1, view.height - padding * 2)
  const zoom = Math.min(availW / doc.width, availH / doc.height, maxZoom)
  return centered(doc, view, zoom)
}

/**
 * 문서가 화면 밖으로 완전히 사라지지 않게 위치를 제한한다.
 * 문서의 최소 margin 픽셀(문서가 더 작으면 전체)은 늘 화면 안에 남는다.
 */
export function clampPan(v: Viewport, doc: Size, view: Size, margin = 64): Viewport {
  const clampAxis = (pan: number, docSize: number, viewSize: number): number => {
    const size = docSize * v.zoom
    const min = margin - size
    const max = viewSize - margin
    if (min > max) return (viewSize - size) / 2
    return Math.min(max, Math.max(min, pan))
  }
  const panX = clampAxis(v.panX, doc.width, view.width)
  const panY = clampAxis(v.panY, doc.height, view.height)
  if (panX === v.panX && panY === v.panY) return v
  return { zoom: v.zoom, panX, panY }
}

/** 상태 표시줄용 배율 문자열: 6.3%, 25%, 100%, 3200% */
export function formatZoom(zoom: number): string {
  const percent = zoom * 100
  if (percent < 10) return `${Math.round(percent * 10) / 10}%`
  return `${Math.round(percent)}%`
}
