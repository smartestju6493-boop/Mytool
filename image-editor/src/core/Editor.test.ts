import { describe, expect, it, vi } from 'vitest'
import { Editor, type PointerInput } from './Editor'
import { createDocument, createLayer } from './document/createDocument'
import { docToScreen, screenToDoc } from './render/Viewport'
import { MemorySurface } from './surface/MemorySurface'

function makeDoc(width: number, height: number) {
  return createDocument(width, height, [createLayer(new MemorySurface(width, height), { name: '배경' })])
}

function pointer(x: number, y: number, button = 0): PointerInput {
  return { x, y, button, shiftKey: false, altKey: false, ctrlKey: false }
}

function drag(editor: Editor, from: [number, number], to: [number, number], button = 0) {
  editor.pointerDown(pointer(from[0], from[1], button))
  editor.pointerMove(pointer((from[0] + to[0]) / 2, (from[1] + to[1]) / 2, button))
  editor.pointerUp(pointer(to[0], to[1], button))
}

function openedEditor(docW = 4000, docH = 3000) {
  const editor = new Editor()
  editor.setViewSize({ width: 1000, height: 800 })
  editor.openDocument(makeDoc(docW, docH), 'photo.jpg')
  return editor
}

describe('문서 열기', () => {
  it('큰 이미지는 화면에 맞춰 줄어든다', () => {
    const editor = openedEditor()
    const s = editor.getSnapshot()
    expect(s.document?.name).toBe('photo.jpg')
    expect(s.document?.width).toBe(4000)
    expect(s.viewport.zoom).toBeLessThan(1)
    expect(4000 * s.viewport.zoom).toBeLessThanOrEqual(1000)
  })

  it('작은 이미지는 100%로 가운데에 열린다', () => {
    const editor = openedEditor(200, 100)
    const v = editor.getSnapshot().viewport
    expect(v).toEqual({ zoom: 1, panX: 400, panY: 350 })
  })

  it('화면 크기를 모를 때 열면, 크기를 알게 되는 순간 화면에 맞춘다', () => {
    const editor = new Editor()
    editor.openDocument(makeDoc(200, 100), 'a.png')
    editor.setViewSize({ width: 1000, height: 800 })
    expect(editor.getSnapshot().viewport).toEqual({ zoom: 1, panX: 400, panY: 350 })
  })

  it('레이어 요약을 만든다', () => {
    const editor = openedEditor()
    const doc = editor.getSnapshot().document
    expect(doc?.layers).toHaveLength(1)
    expect(doc?.layers[0].name).toBe('배경')
    expect(doc?.activeLayerId).toBe(doc?.layers[0].id)
  })
})

describe('확대/축소', () => {
  it('휠은 커서 아래 지점을 고정한 채 확대한다', () => {
    const editor = openedEditor()
    const anchor = { x: 300, y: 250 }
    const before = editor.getSnapshot().viewport
    const docPoint = screenToDoc(before, anchor)
    editor.wheel(-100, 0, anchor)
    const after = editor.getSnapshot().viewport
    expect(after.zoom).toBeGreaterThan(before.zoom)
    const p = docToScreen(after, docPoint)
    expect(p.x).toBeCloseTo(anchor.x)
    expect(p.y).toBeCloseTo(anchor.y)
  })

  it('화면 맞춤은 작은 이미지도 키우고, 100%는 원래 크기로 돌린다', () => {
    const editor = openedEditor(200, 100)
    editor.fitToScreen()
    expect(editor.getSnapshot().viewport.zoom).toBeGreaterThan(1)
    editor.actualPixels()
    expect(editor.getSnapshot().viewport.zoom).toBe(1)
  })

  it('확대·축소 버튼은 정해진 단계로 움직인다', () => {
    const editor = openedEditor(200, 100)
    editor.zoomIn()
    expect(editor.getSnapshot().viewport.zoom).toBe(2)
    editor.zoomOut()
    editor.zoomOut()
    expect(editor.getSnapshot().viewport.zoom).toBe(0.6667)
  })

  it('문서가 없으면 아무 일도 하지 않는다', () => {
    const editor = new Editor()
    editor.setViewSize({ width: 1000, height: 800 })
    editor.wheel(-100, 0, { x: 10, y: 10 })
    expect(editor.getSnapshot().viewport.zoom).toBe(1)
  })
})

describe('화면 이동', () => {
  it('손 도구로 끌면 끈 만큼 움직인다', () => {
    const editor = openedEditor()
    const before = editor.getSnapshot().viewport
    drag(editor, [500, 400], [440, 430])
    const after = editor.getSnapshot().viewport
    expect(after.panX - before.panX).toBeCloseTo(-60)
    expect(after.panY - before.panY).toBeCloseTo(30)
    expect(editor.getSnapshot().dragging).toBe(false)
  })

  it('스페이스를 누르고 있으면 다른 도구여도 손 도구로 동작한다', () => {
    const editor = openedEditor()
    // 손 외의 도구는 아직 없으므로 스냅샷의 effectiveTool만 확인한다
    editor.setSpaceHeld(true)
    expect(editor.getSnapshot().effectiveTool).toBe('hand')
    const before = editor.getSnapshot().viewport
    drag(editor, [500, 400], [520, 400])
    expect(editor.getSnapshot().viewport.panX - before.panX).toBeCloseTo(20)
  })

  it('가운데 버튼으로 끌어도 움직인다', () => {
    const editor = openedEditor()
    const before = editor.getSnapshot().viewport
    drag(editor, [500, 400], [500, 450], 1)
    expect(editor.getSnapshot().viewport.panY - before.panY).toBeCloseTo(50)
  })

  it('오른쪽 버튼으로는 움직이지 않는다', () => {
    const editor = openedEditor()
    const before = editor.getSnapshot().viewport
    drag(editor, [500, 400], [600, 450], 2)
    expect(editor.getSnapshot().viewport).toBe(before)
  })

  it('끄는 도중 취소하면 드래그가 끝난다', () => {
    const editor = openedEditor()
    editor.pointerDown(pointer(500, 400))
    expect(editor.getSnapshot().dragging).toBe(true)
    editor.cancelDrag()
    expect(editor.getSnapshot().dragging).toBe(false)
  })
})

describe('커서 좌표와 알림', () => {
  it('마우스 아래 문서 픽셀 좌표를 정수로 알려 준다', () => {
    const editor = openedEditor(200, 100) // 100%, pan (400, 350)
    editor.pointerMove(pointer(410.7, 355.2))
    expect(editor.getSnapshot().cursor).toEqual({ x: 10, y: 5 })
    editor.pointerLeave()
    expect(editor.getSnapshot().cursor).toBeNull()
  })

  it('커서만 움직이면 다시 그리기를 요청하지 않고, 뷰포트 객체도 그대로다', () => {
    const editor = openedEditor()
    const render = vi.fn()
    const notify = vi.fn()
    editor.onRenderRequest(render)
    editor.subscribe(notify)
    const v = editor.getSnapshot().viewport
    editor.pointerMove(pointer(10, 10))
    expect(notify).toHaveBeenCalledTimes(1)
    expect(render).not.toHaveBeenCalled()
    expect(editor.getSnapshot().viewport).toBe(v)
  })

  it('드래그로 화면을 옮기면 한 번의 움직임에 알림과 다시 그리기를 한 번씩만 보낸다', () => {
    const editor = openedEditor()
    editor.pointerDown(pointer(500, 400))
    const render = vi.fn()
    const notify = vi.fn()
    editor.onRenderRequest(render)
    editor.subscribe(notify)
    editor.pointerMove(pointer(510, 400))
    expect(notify).toHaveBeenCalledTimes(1)
    expect(render).toHaveBeenCalledTimes(1)
  })

  it('구독을 해제하면 더 이상 알리지 않는다', () => {
    const editor = openedEditor()
    const notify = vi.fn()
    const off = editor.subscribe(notify)
    off()
    editor.zoomIn()
    expect(notify).not.toHaveBeenCalled()
  })

  it('준비되지 않은 도구는 고를 수 없다', () => {
    const editor = openedEditor()
    editor.setActiveTool('brush')
    expect(editor.getSnapshot().activeTool).toBe('hand')
    expect(editor.isToolReady('hand')).toBe(true)
  })
})
