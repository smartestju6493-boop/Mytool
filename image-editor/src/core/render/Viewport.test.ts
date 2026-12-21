import { describe, expect, it } from 'vitest'
import {
  MAX_ZOOM,
  MIN_ZOOM,
  ZOOM_PRESETS,
  clampPan,
  docToScreen,
  fitToView,
  formatZoom,
  screenToDoc,
  stepZoom,
  wheelZoomFactor,
  zoomAt,
  type Viewport,
} from './Viewport'

const v: Viewport = { zoom: 2, panX: 100, panY: 50 }

describe('좌표 변환', () => {
  it('문서 → 화면 → 문서로 돌아오면 같은 점이다', () => {
    const p = { x: 123.5, y: -40 }
    const back = screenToDoc(v, docToScreen(v, p))
    expect(back.x).toBeCloseTo(p.x)
    expect(back.y).toBeCloseTo(p.y)
  })

  it('pan과 zoom을 반영한다', () => {
    expect(docToScreen(v, { x: 10, y: 10 })).toEqual({ x: 120, y: 70 })
    expect(screenToDoc(v, { x: 100, y: 50 })).toEqual({ x: 0, y: 0 })
  })
})

describe('zoomAt', () => {
  it('기준점 아래의 문서 지점은 확대 후에도 같은 화면 위치에 있다', () => {
    const anchor = { x: 300, y: 200 }
    const before = screenToDoc(v, anchor)
    const after = zoomAt(v, 5, anchor)
    const p = docToScreen(after, before)
    expect(after.zoom).toBe(5)
    expect(p.x).toBeCloseTo(anchor.x)
    expect(p.y).toBeCloseTo(anchor.y)
  })

  it('배율은 최소·최대값 안으로 제한된다', () => {
    expect(zoomAt(v, 1000, { x: 0, y: 0 }).zoom).toBe(MAX_ZOOM)
    expect(zoomAt(v, 0, { x: 0, y: 0 }).zoom).toBe(MIN_ZOOM)
  })
})

describe('wheelZoomFactor', () => {
  it('휠을 아래로(+) 돌리면 축소, 위로(-) 돌리면 확대된다', () => {
    expect(wheelZoomFactor(100, 0)).toBeLessThan(1)
    expect(wheelZoomFactor(-100, 0)).toBeGreaterThan(1)
  })

  it('같은 양을 반대로 돌리면 원래 배율로 돌아온다', () => {
    expect(wheelZoomFactor(100, 0) * wheelZoomFactor(-100, 0)).toBeCloseTo(1)
  })

  it('휠 한 칸은 약 1.2배다', () => {
    expect(wheelZoomFactor(-100, 0)).toBeCloseTo(1.197, 2)
  })

  it('줄 단위(deltaMode=1) 입력도 픽셀로 바꿔 계산하고, 한 번에 너무 크게 바뀌지 않는다', () => {
    expect(wheelZoomFactor(-3, 1)).toBeCloseTo(wheelZoomFactor(-48, 0))
    expect(wheelZoomFactor(-10000, 0)).toBeCloseTo(wheelZoomFactor(-200, 0))
  })
})

describe('stepZoom', () => {
  it('다음·이전 단계 배율로 이동한다', () => {
    expect(stepZoom(1, 1)).toBe(2)
    expect(stepZoom(1, -1)).toBe(0.6667)
  })

  it('단계 사이 배율에서는 가장 가까운 다음 단계로 간다', () => {
    expect(stepZoom(1.4, 1)).toBe(2)
    expect(stepZoom(1.4, -1)).toBe(1)
  })

  it('끝에서는 최소·최대값에 머문다', () => {
    expect(stepZoom(ZOOM_PRESETS[ZOOM_PRESETS.length - 1], 1)).toBe(MAX_ZOOM)
    expect(stepZoom(ZOOM_PRESETS[0], -1)).toBe(MIN_ZOOM)
  })
})

describe('fitToView', () => {
  it('큰 이미지는 여백을 두고 화면 안에 들어오게 줄이고 가운데에 놓는다', () => {
    const fit = fitToView({ width: 4000, height: 3000 }, { width: 848, height: 648 }, { padding: 24 })
    expect(fit.zoom).toBeCloseTo(0.2)
    expect(fit.panX).toBeCloseTo((848 - 800) / 2)
    expect(fit.panY).toBeCloseTo((648 - 600) / 2)
  })

  it('maxZoom을 주면 작은 이미지를 키우지 않는다', () => {
    const fit = fitToView({ width: 100, height: 100 }, { width: 800, height: 600 }, { maxZoom: 1 })
    expect(fit.zoom).toBe(1)
    expect(fit.panX).toBe(350)
    expect(fit.panY).toBe(250)
  })
})

describe('clampPan', () => {
  const doc = { width: 1000, height: 1000 }
  const view = { width: 800, height: 600 }

  it('문서가 화면 밖으로 완전히 나가지 않게 막는다', () => {
    const far = clampPan({ zoom: 1, panX: 5000, panY: -5000 }, doc, view, 64)
    expect(far.panX).toBe(800 - 64)
    expect(far.panY).toBe(64 - 1000)
  })

  it('범위 안이면 같은 객체를 돌려준다', () => {
    const ok: Viewport = { zoom: 1, panX: 0, panY: 0 }
    expect(clampPan(ok, doc, view)).toBe(ok)
  })
})

describe('formatZoom', () => {
  it('10% 미만은 소수 한 자리, 나머지는 정수로 보여 준다', () => {
    expect(formatZoom(0.0625)).toBe('6.3%')
    expect(formatZoom(0.25)).toBe('25%')
    expect(formatZoom(1)).toBe('100%')
    expect(formatZoom(32)).toBe('3200%')
  })
})
