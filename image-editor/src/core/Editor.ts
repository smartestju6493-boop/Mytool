import type { BlendMode, EditorDocument, LayerId, LayerKind } from './document/types'
import type { Point, Size } from './geometry'
import {
  INITIAL_VIEWPORT,
  clampPan,
  fitToView,
  panBy,
  screenToDoc,
  stepZoom,
  wheelZoomFactor,
  zoomAt,
  type Viewport,
} from './render/Viewport'
import { HandTool } from './tools/HandTool'
import type { Tool, ToolContext, ToolId, ToolPointerEvent } from './tools/Tool'

/** 캔버스에서 들어온 포인터 입력 */
export interface PointerInput {
  /** 캔버스 요소 기준 CSS 픽셀 */
  readonly x: number
  readonly y: number
  /** 0 왼쪽, 1 가운데(휠), 2 오른쪽 */
  readonly button: number
  readonly shiftKey: boolean
  readonly altKey: boolean
  readonly ctrlKey: boolean
}

export interface LayerSummary {
  readonly id: LayerId
  readonly name: string
  readonly kind: LayerKind
  readonly visible: boolean
  readonly opacity: number
  readonly blendMode: BlendMode
}

export interface DocumentSummary {
  readonly name: string
  readonly width: number
  readonly height: number
  /** 0번이 맨 아래 */
  readonly layers: readonly LayerSummary[]
  readonly activeLayerId: LayerId | null
}

/**
 * React가 구독하는 편집기 상태. 바뀔 때마다 새 객체가 만들어지고,
 * 바뀌지 않은 부분(document, viewport 등)은 같은 객체를 그대로 재사용한다.
 */
export interface EditorSnapshot {
  readonly document: DocumentSummary | null
  readonly viewport: Viewport
  readonly viewSize: Size
  /** 마우스 아래 문서 픽셀 좌표 (정수). 캔버스 밖이면 null */
  readonly cursor: Point | null
  /** 도구 모음에서 고른 도구 */
  readonly activeTool: ToolId
  /** 지금 실제로 동작할 도구 (스페이스를 누르고 있으면 손) */
  readonly effectiveTool: ToolId
  readonly dragging: boolean
  /** 문서 픽셀이나 레이어 속성이 바뀔 때마다 1씩 늘어난다 (합성·섬네일 갱신용) */
  readonly contentVersion: number
}

interface DragState {
  readonly tool: Tool
  readonly button: number
}

/**
 * 편집 엔진의 진입점. 문서, 화면(뷰포트), 도구를 묶고 바뀐 것을 알린다.
 * React와 DOM을 모르므로 브라우저 없이 테스트할 수 있다.
 */
export class Editor {
  private doc: EditorDocument | null = null
  private documentSummary: DocumentSummary | null = null
  private viewport: Viewport = INITIAL_VIEWPORT
  private viewSize: Size = { width: 0, height: 0 }
  private fitPending = false
  private pointerScreen: Point | null = null
  private activeTool: ToolId = 'hand'
  private spaceHeld = false
  private drag: DragState | null = null
  private contentVersion = 0

  private snapshot: EditorSnapshot
  private readonly listeners = new Set<() => void>()
  private readonly renderListeners = new Set<() => void>()
  private batchDepth = 0
  private pendingNotify = false
  private pendingRender = false

  private readonly tools: Partial<Record<ToolId, Tool>>
  private readonly toolContext: ToolContext

  constructor() {
    this.tools = { hand: new HandTool() }
    this.toolContext = {
      panBy: (dx, dy) => this.panBy(dx, dy),
    }
    this.snapshot = this.buildSnapshot()
  }

  // ───────── 구독 ─────────

  /** 상태가 바뀌면 listener를 부른다. React의 useSyncExternalStore에 그대로 넘길 수 있다. */
  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener)
    return () => this.listeners.delete(listener)
  }

  readonly getSnapshot = (): EditorSnapshot => this.snapshot

  /** 화면을 다시 그려야 할 때 listener를 부른다. */
  onRenderRequest(listener: () => void): () => void {
    this.renderListeners.add(listener)
    return () => this.renderListeners.delete(listener)
  }

  // ───────── 읽기 ─────────

  get document(): EditorDocument | null {
    return this.doc
  }

  get currentViewport(): Viewport {
    return this.viewport
  }

  get version(): number {
    return this.contentVersion
  }

  isToolReady(id: ToolId): boolean {
    return this.tools[id] !== undefined
  }

  // ───────── 문서 ─────────

  /** 새 문서를 연다. 화면 크기를 알면 바로 화면에 맞추고(100%를 넘기지 않음), 모르면 크기를 알게 될 때 맞춘다. */
  openDocument(doc: EditorDocument, name: string): void {
    this.batch(() => {
      this.cancelDrag()
      this.doc = doc
      this.contentVersion += 1
      this.documentSummary = summarize(doc, name)
      if (hasArea(this.viewSize)) {
        this.viewport = fitToView(doc, this.viewSize, { maxZoom: 1 })
        this.fitPending = false
      } else {
        this.fitPending = true
      }
      this.changed(true)
    })
  }

  // ───────── 화면 ─────────

  setViewSize(size: Size): void {
    if (size.width === this.viewSize.width && size.height === this.viewSize.height) return
    this.viewSize = { width: size.width, height: size.height }
    if (this.doc && hasArea(this.viewSize)) {
      if (this.fitPending) {
        this.viewport = fitToView(this.doc, this.viewSize, { maxZoom: 1 })
        this.fitPending = false
      } else {
        this.viewport = clampPan(this.viewport, this.doc, this.viewSize)
      }
    }
    this.changed(true)
  }

  /** anchor(화면 좌표, 기본값은 화면 가운데) 아래 지점을 고정한 채 배율을 바꾼다. */
  setZoom(zoom: number, anchor: Point = this.viewCenter()): void {
    this.setViewport(zoomAt(this.viewport, zoom, anchor))
  }

  zoomBy(factor: number, anchor: Point = this.viewCenter()): void {
    this.setZoom(this.viewport.zoom * factor, anchor)
  }

  /** 마우스 휠: 커서 위치를 기준으로 확대/축소 */
  wheel(deltaY: number, deltaMode: number, anchor: Point): void {
    if (deltaY === 0) return
    this.zoomBy(wheelZoomFactor(deltaY, deltaMode), anchor)
  }

  zoomIn(anchor?: Point): void {
    this.setZoom(stepZoom(this.viewport.zoom, 1), anchor)
  }

  zoomOut(anchor?: Point): void {
    this.setZoom(stepZoom(this.viewport.zoom, -1), anchor)
  }

  /** 화면 맞춤 (Ctrl+0): 작은 이미지도 화면에 꽉 차게 키운다 */
  fitToScreen(): void {
    if (!this.doc || !hasArea(this.viewSize)) return
    this.setViewport(fitToView(this.doc, this.viewSize))
  }

  /** 100% (Ctrl+1): 화면 가운데를 기준으로 */
  actualPixels(): void {
    this.setZoom(1)
  }

  panBy(dx: number, dy: number): void {
    this.setViewport(panBy(this.viewport, dx, dy))
  }

  // ───────── 도구 ─────────

  setActiveTool(id: ToolId): void {
    if (!this.isToolReady(id) || this.activeTool === id) return
    this.batch(() => {
      this.cancelDrag()
      this.activeTool = id
      this.changed(false)
    })
  }

  /** 스페이스를 누르고 있는 동안은 손 도구로 동작한다 */
  setSpaceHeld(held: boolean): void {
    if (this.spaceHeld === held) return
    this.spaceHeld = held
    this.changed(false)
  }

  pointerDown(input: PointerInput): void {
    this.batch(() => {
      this.pointerScreen = { x: input.x, y: input.y }
      this.changed(false)
      if (!this.doc || this.drag) return
      let tool: Tool | undefined
      if (input.button === 1) tool = this.tools.hand // 가운데 버튼은 언제나 화면 이동
      else if (input.button === 0) tool = this.tools[this.effectiveToolId()]
      if (!tool) return
      this.drag = { tool, button: input.button }
      tool.pointerDown(this.toolContext, this.toToolEvent(input))
    })
  }

  pointerMove(input: PointerInput): void {
    this.batch(() => {
      this.pointerScreen = { x: input.x, y: input.y }
      this.changed(false)
      this.drag?.tool.pointerMove(this.toolContext, this.toToolEvent(input))
    })
  }

  pointerUp(input: PointerInput): void {
    this.batch(() => {
      this.pointerScreen = { x: input.x, y: input.y }
      this.changed(false)
      if (!this.drag || this.drag.button !== input.button) return
      const { tool } = this.drag
      this.drag = null
      tool.pointerUp(this.toolContext, this.toToolEvent(input))
    })
  }

  /** 마우스가 캔버스 밖으로 나감 */
  pointerLeave(): void {
    if (this.drag || this.pointerScreen === null) return
    this.pointerScreen = null
    this.changed(false)
  }

  /** 진행 중인 드래그를 멈춘다 (창이 포커스를 잃었을 때 등) */
  cancelDrag(): void {
    if (!this.drag) return
    const { tool } = this.drag
    this.drag = null
    tool.cancel(this.toolContext)
    this.changed(false)
  }

  // ───────── 내부 ─────────

  private effectiveToolId(): ToolId {
    return this.spaceHeld ? 'hand' : this.activeTool
  }

  private viewCenter(): Point {
    return { x: this.viewSize.width / 2, y: this.viewSize.height / 2 }
  }

  private setViewport(next: Viewport): void {
    if (!this.doc) return
    const v = hasArea(this.viewSize) ? clampPan(next, this.doc, this.viewSize) : next
    const cur = this.viewport
    if (v.zoom === cur.zoom && v.panX === cur.panX && v.panY === cur.panY) return
    this.viewport = v
    this.changed(true)
  }

  private toToolEvent(input: PointerInput): ToolPointerEvent {
    const screen = { x: input.x, y: input.y }
    return {
      screen,
      doc: screenToDoc(this.viewport, screen),
      button: input.button,
      shiftKey: input.shiftKey,
      altKey: input.altKey,
      ctrlKey: input.ctrlKey,
    }
  }

  /** 여러 변경을 묶어서 알림을 한 번만 보낸다 */
  private batch(fn: () => void): void {
    this.batchDepth += 1
    try {
      fn()
    } finally {
      this.batchDepth -= 1
      if (this.batchDepth === 0) this.flush()
    }
  }

  private changed(render: boolean): void {
    this.pendingNotify = true
    if (render) this.pendingRender = true
    if (this.batchDepth === 0) this.flush()
  }

  private flush(): void {
    if (this.pendingNotify) {
      this.pendingNotify = false
      this.snapshot = this.buildSnapshot()
      for (const l of [...this.listeners]) l()
    }
    if (this.pendingRender) {
      this.pendingRender = false
      for (const l of [...this.renderListeners]) l()
    }
  }

  private buildSnapshot(): EditorSnapshot {
    let cursor: Point | null = null
    if (this.doc && this.pointerScreen) {
      const p = screenToDoc(this.viewport, this.pointerScreen)
      cursor = { x: Math.floor(p.x), y: Math.floor(p.y) }
    }
    return {
      document: this.documentSummary,
      viewport: this.viewport,
      viewSize: this.viewSize,
      cursor,
      activeTool: this.activeTool,
      effectiveTool: this.drag ? this.drag.tool.id : this.effectiveToolId(),
      dragging: this.drag !== null,
      contentVersion: this.contentVersion,
    }
  }
}

function hasArea(size: Size): boolean {
  return size.width > 0 && size.height > 0
}

function summarize(doc: EditorDocument, name: string): DocumentSummary {
  return {
    name,
    width: doc.width,
    height: doc.height,
    layers: doc.layers.map((l) => ({
      id: l.id,
      name: l.name,
      kind: l.kind,
      visible: l.visible,
      opacity: l.opacity,
      blendMode: l.blendMode,
    })),
    activeLayerId: doc.activeLayerId,
  }
}
