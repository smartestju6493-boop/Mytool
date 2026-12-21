import { ImagePlus } from 'lucide-react'
import { useEffect, useRef, type PointerEvent as ReactPointerEvent } from 'react'
import { useEditor, useEditorInstance } from '../app/hooks'
import type { PointerInput } from '../core/Editor'
import { Compositor } from '../core/render/Compositor'
import { renderView } from '../core/render/renderView'
import { toolCursor } from '../core/tools/catalog'

export function CanvasView({ onOpen }: { onOpen: () => void }) {
  const editor = useEditorInstance()
  const containerRef = useRef<HTMLDivElement>(null)
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const hasDocument = useEditor((s) => s.document !== null)
  const cursor = useEditor((s) => toolCursor(s.effectiveTool, s.dragging))

  // 그리기: 편집기가 요청할 때 다음 프레임에 한 번만 그린다
  useEffect(() => {
    const container = containerRef.current
    const canvas = canvasRef.current
    if (!container || !canvas) return
    const ctx = canvas.getContext('2d', { alpha: false })
    if (!ctx) return
    const compositor = new Compositor()
    let frame = 0

    const draw = () => {
      frame = 0
      const dpr = window.devicePixelRatio || 1
      const pixelWidth = Math.max(1, Math.round(container.clientWidth * dpr))
      const pixelHeight = Math.max(1, Math.round(container.clientHeight * dpr))
      if (canvas.width !== pixelWidth || canvas.height !== pixelHeight) {
        canvas.width = pixelWidth
        canvas.height = pixelHeight
      }
      renderView({ ctx, pixelWidth, pixelHeight, dpr }, editor.document, editor.version, editor.currentViewport, compositor)
    }
    const request = () => {
      if (!frame) frame = requestAnimationFrame(draw)
    }

    const offRender = editor.onRenderRequest(request)
    const resizeObserver = new ResizeObserver(() => {
      editor.setViewSize({ width: container.clientWidth, height: container.clientHeight })
      draw() // 캔버스 크기가 바뀌면 내용이 지워지므로 기다리지 않고 바로 그린다
    })
    resizeObserver.observe(container)
    // 창을 배율이 다른 모니터로 옮기면 선명도를 다시 맞춘다
    window.addEventListener('resize', request)
    request()

    return () => {
      offRender()
      resizeObserver.disconnect()
      window.removeEventListener('resize', request)
      cancelAnimationFrame(frame)
      compositor.dispose()
    }
  }, [editor])

  // 마우스 휠: 커서 위치 기준 확대/축소 (페이지 스크롤을 막으려면 passive: false가 필요)
  useEffect(() => {
    const el = containerRef.current
    if (!el) return
    const onWheel = (e: WheelEvent) => {
      e.preventDefault()
      const r = el.getBoundingClientRect()
      editor.wheel(e.deltaY, e.deltaMode, { x: e.clientX - r.left, y: e.clientY - r.top })
    }
    el.addEventListener('wheel', onWheel, { passive: false })
    return () => el.removeEventListener('wheel', onWheel)
  }, [editor])

  const toInput = (e: ReactPointerEvent<HTMLCanvasElement>): PointerInput => {
    const r = e.currentTarget.getBoundingClientRect()
    return {
      x: e.clientX - r.left,
      y: e.clientY - r.top,
      button: e.button,
      shiftKey: e.shiftKey,
      altKey: e.altKey,
      ctrlKey: e.ctrlKey || e.metaKey,
    }
  }

  return (
    <div className="canvas-area" ref={containerRef} style={{ cursor: hasDocument ? cursor : 'default' }}>
      <canvas
        ref={canvasRef}
        className="view-canvas"
        onPointerDown={(e) => {
          if (e.button === 1) e.preventDefault() // 가운데 버튼 자동 스크롤 막기
          e.currentTarget.setPointerCapture(e.pointerId)
          editor.pointerDown(toInput(e))
        }}
        onPointerMove={(e) => editor.pointerMove(toInput(e))}
        onPointerUp={(e) => editor.pointerUp(toInput(e))}
        onPointerCancel={() => editor.cancelDrag()}
        onPointerLeave={() => editor.pointerLeave()}
        onMouseDown={(e) => {
          if (e.button === 1) e.preventDefault()
        }}
        onContextMenu={(e) => e.preventDefault()}
      />
      {!hasDocument && (
        <div className="empty-state">
          <ImagePlus size={40} strokeWidth={1.25} aria-hidden />
          <p>이미지를 여기로 끌어다 놓거나</p>
          <button type="button" className="btn primary" onClick={onOpen}>
            이미지 열기
          </button>
          <p className="dim">Ctrl+O · PNG, JPG, WebP, GIF, BMP</p>
        </div>
      )}
    </div>
  )
}
