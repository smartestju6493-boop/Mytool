import { useEditor } from '../app/hooks'
import { formatZoom } from '../core/render/Viewport'

export function StatusBar() {
  const doc = useEditor((s) => s.document)
  const zoom = useEditor((s) => s.viewport.zoom)
  const cursor = useEditor((s) => s.cursor)

  return (
    <footer className="statusbar">
      {doc ? (
        <>
          <span className="status-item">{formatZoom(zoom)}</span>
          <span className="status-item">
            {doc.width} × {doc.height} px
          </span>
          <span className="status-item mono" aria-label="커서 위치">
            {cursor ? `X ${cursor.x}  Y ${cursor.y}` : ''}
          </span>
          <span className="grow" />
          <span className="hint">휠 확대/축소 · 스페이스+드래그 이동 · Ctrl+0 화면 맞춤 · Ctrl+1 100%</span>
          <span className="status-item filename" title={doc.name}>
            {doc.name}
          </span>
        </>
      ) : (
        <span className="hint">Ctrl+O로 이미지를 열거나 창에 끌어다 놓으세요</span>
      )}
    </footer>
  )
}
