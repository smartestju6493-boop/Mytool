import { FolderOpen, ZoomIn, ZoomOut } from 'lucide-react'
import { useEditor, useEditorInstance } from '../app/hooks'
import { formatZoom } from '../core/render/Viewport'
import { IconButton } from './IconButton'

export function TopBar({ onOpen }: { onOpen: () => void }) {
  const editor = useEditorInstance()
  const hasDocument = useEditor((s) => s.document !== null)
  const zoom = useEditor((s) => s.viewport.zoom)

  return (
    <header className="topbar">
      <div className="brand">
        <img src="./favicon.svg" alt="" width={18} height={18} />
        <span>이미지 편집기</span>
      </div>
      <IconButton icon={FolderOpen} label="이미지 열기" text="열기" shortcut="Ctrl+O" onClick={onOpen} />
      <div className="sep" />
      <IconButton
        icon={ZoomOut}
        label="축소"
        shortcut="Ctrl+-"
        disabled={!hasDocument}
        onClick={() => editor.zoomOut()}
      />
      <span className="zoom-readout" aria-label="현재 배율">
        {hasDocument ? formatZoom(zoom) : '—'}
      </span>
      <IconButton icon={ZoomIn} label="확대" shortcut="Ctrl++" disabled={!hasDocument} onClick={() => editor.zoomIn()} />
      <IconButton
        label="화면 맞춤"
        text="화면 맞춤"
        shortcut="Ctrl+0"
        disabled={!hasDocument}
        onClick={() => editor.fitToScreen()}
      />
      <IconButton
        label="실제 크기"
        text="100%"
        shortcut="Ctrl+1"
        disabled={!hasDocument}
        onClick={() => editor.actualPixels()}
      />
    </header>
  )
}
