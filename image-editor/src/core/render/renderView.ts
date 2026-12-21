import type { EditorDocument } from '../document/types'
import type { Compositor } from './Compositor'
import type { Viewport } from './Viewport'

export const VIEW_COLORS = {
  workspace: '#1b1d21',
  checkerLight: '#ffffff',
  checkerDark: '#d6d6d6',
  shadow: 'rgba(0, 0, 0, 0.55)',
}

/** 투명 체크무늬 한 칸 크기 (CSS 픽셀). 포토샵처럼 확대해도 칸 크기는 그대로다. */
const CHECKER_CELL = 8

let checkerCache: { dpr: number; pattern: CanvasPattern } | null = null

function checkerPattern(ctx: CanvasRenderingContext2D, dpr: number): CanvasPattern | string {
  if (checkerCache && checkerCache.dpr === dpr) return checkerCache.pattern
  const cell = Math.max(1, Math.round(CHECKER_CELL * dpr))
  const tile = document.createElement('canvas')
  tile.width = cell * 2
  tile.height = cell * 2
  const t = tile.getContext('2d')
  if (!t) return VIEW_COLORS.checkerLight
  t.fillStyle = VIEW_COLORS.checkerLight
  t.fillRect(0, 0, cell * 2, cell * 2)
  t.fillStyle = VIEW_COLORS.checkerDark
  t.fillRect(cell, 0, cell, cell)
  t.fillRect(0, cell, cell, cell)
  const pattern = ctx.createPattern(tile, 'repeat')
  if (!pattern) return VIEW_COLORS.checkerLight
  checkerCache = { dpr, pattern }
  return pattern
}

export interface ViewTarget {
  readonly ctx: CanvasRenderingContext2D
  /** 캔버스 실제 픽셀 크기 */
  readonly pixelWidth: number
  readonly pixelHeight: number
  /** 기기 픽셀 비율 (윈도우 배율 150%면 1.5) */
  readonly dpr: number
}

/**
 * 화면 캔버스 한 장을 그린다: 작업 영역 → 그림자 → 투명 체크무늬 → 합성된 문서.
 * 이후 단계에서 그리는 중인 획, 선택 점선, 브러시 커서가 위에 더해진다.
 */
export function renderView(
  target: ViewTarget,
  doc: EditorDocument | null,
  version: number,
  viewport: Viewport,
  compositor: Compositor,
): void {
  const { ctx, dpr } = target
  ctx.setTransform(1, 0, 0, 1, 0, 0)
  ctx.globalAlpha = 1
  ctx.globalCompositeOperation = 'source-over'
  ctx.fillStyle = VIEW_COLORS.workspace
  ctx.fillRect(0, 0, target.pixelWidth, target.pixelHeight)
  if (!doc) return

  // 문서가 놓일 사각형 (기기 픽셀). 경계를 정수 픽셀에 맞춰야 100%에서 흐려지지 않는다.
  const scale = viewport.zoom * dpr
  const x0 = Math.round(viewport.panX * dpr)
  const y0 = Math.round(viewport.panY * dpr)
  const x1 = Math.round(viewport.panX * dpr + doc.width * scale)
  const y1 = Math.round(viewport.panY * dpr + doc.height * scale)
  const w = Math.max(1, x1 - x0)
  const h = Math.max(1, y1 - y0)

  ctx.save()
  ctx.shadowColor = VIEW_COLORS.shadow
  ctx.shadowBlur = 14 * dpr
  ctx.shadowOffsetY = 2 * dpr
  ctx.fillStyle = checkerPattern(ctx, dpr)
  ctx.fillRect(x0, y0, w, h)
  ctx.restore()

  // 화면에 보이는 부분만 잘라서 그린다 (크게 확대했을 때 빠르게)
  const sx = w / doc.width
  const sy = h / doc.height
  const srcX0 = Math.max(0, Math.floor(-x0 / sx))
  const srcY0 = Math.max(0, Math.floor(-y0 / sy))
  const srcX1 = Math.min(doc.width, Math.ceil((target.pixelWidth - x0) / sx))
  const srcY1 = Math.min(doc.height, Math.ceil((target.pixelHeight - y0) / sy))
  if (srcX1 <= srcX0 || srcY1 <= srcY0) return

  const image = compositor.composite(doc, version)
  ctx.save()
  // 200% 이상에서는 픽셀이 또렷하게 보이도록 보간을 끈다
  ctx.imageSmoothingEnabled = viewport.zoom < 2
  ctx.imageSmoothingQuality = 'high'
  ctx.drawImage(
    image,
    srcX0,
    srcY0,
    srcX1 - srcX0,
    srcY1 - srcY0,
    x0 + srcX0 * sx,
    y0 + srcY0 * sy,
    (srcX1 - srcX0) * sx,
    (srcY1 - srcY0) * sy,
  )
  ctx.restore()
}
