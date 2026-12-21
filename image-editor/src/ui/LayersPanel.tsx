import { Eye, EyeOff, Layers, Plus, Trash2 } from 'lucide-react'
import { useEffect, useRef } from 'react'
import { useEditor, useEditorInstance } from '../app/hooks'
import type { LayerId } from '../core/document/types'
import { IconButton } from './IconButton'

const THUMB = 40

function LayerThumb({ layerId, version }: { layerId: LayerId; version: number }) {
  const editor = useEditorInstance()
  const ref = useRef<HTMLCanvasElement>(null)

  useEffect(() => {
    const canvas = ref.current
    const doc = editor.document
    const layer = doc?.layers.find((l) => l.id === layerId)
    const ctx = canvas?.getContext('2d')
    if (!canvas || !doc || !layer || !ctx) return
    const dpr = window.devicePixelRatio || 1
    const size = Math.round(THUMB * dpr)
    canvas.width = size
    canvas.height = size
    ctx.clearRect(0, 0, size, size)
    const source = layer.surface.drawable
    if (!source) return
    // 캔버스(문서) 영역을 기준으로 레이어가 어디에 있는지 보이게 줄여 그린다
    const scale = Math.min(size / doc.width, size / doc.height)
    const ox = (size - doc.width * scale) / 2
    const oy = (size - doc.height * scale) / 2
    const dw = doc.width * scale
    const dh = doc.height * scale
    ctx.save()
    ctx.beginPath()
    ctx.rect(ox, oy, dw, dh)
    ctx.clip()
    // 투명 체크무늬는 캔버스 영역 안에만
    const cell = Math.max(2, Math.round(4 * dpr))
    ctx.fillStyle = '#ffffff'
    ctx.fillRect(ox, oy, dw, dh)
    ctx.fillStyle = '#d6d6d6'
    for (let y = 0; y * cell < dh; y++) {
      for (let x = y % 2; x * cell < dw; x += 2) {
        ctx.fillRect(ox + x * cell, oy + y * cell, cell, cell)
      }
    }
    ctx.imageSmoothingQuality = 'high'
    ctx.drawImage(
      source,
      ox + layer.x * scale,
      oy + layer.y * scale,
      layer.surface.width * scale,
      layer.surface.height * scale,
    )
    ctx.restore()
  }, [editor, layerId, version])

  return <canvas ref={ref} className="layer-thumb" style={{ width: THUMB, height: THUMB }} aria-hidden />
}

export function LayersPanel() {
  const doc = useEditor((s) => s.document)
  const version = useEditor((s) => s.contentVersion)

  return (
    <aside className="panel" aria-label="레이어">
      <div className="panel-header">
        <Layers size={14} strokeWidth={1.75} aria-hidden />
        <span>레이어</span>
      </div>
      {doc ? (
        <ul className="layer-list">
          {/* 화면에는 맨 위 레이어가 위에 오도록 거꾸로 보여 준다 */}
          {[...doc.layers].reverse().map((layer) => (
            <li key={layer.id} className={layer.id === doc.activeLayerId ? 'layer-row active' : 'layer-row'}>
              <span className="layer-eye" title={layer.visible ? '보임' : '숨김'}>
                {layer.visible ? <Eye size={14} aria-hidden /> : <EyeOff size={14} aria-hidden />}
              </span>
              <LayerThumb layerId={layer.id} version={version} />
              <span className="layer-name">{layer.name}</span>
              <span className="layer-opacity">{Math.round(layer.opacity * 100)}%</span>
            </li>
          ))}
        </ul>
      ) : (
        <p className="panel-empty">열린 이미지가 없습니다</p>
      )}
      <div className="panel-footer">
        <IconButton icon={Plus} label="새 레이어 · 준비 중" disabled />
        <IconButton icon={Trash2} label="레이어 삭제 · 준비 중" disabled />
      </div>
    </aside>
  )
}
