import { useCallback, useEffect, useMemo, useRef, useState, type DragEvent } from 'react'
import { Editor } from '../core/Editor'
import { IMAGE_ACCEPT } from '../core/io/importImage'
import { CanvasView } from '../ui/CanvasView'
import { LayersPanel } from '../ui/LayersPanel'
import { StatusBar } from '../ui/StatusBar'
import { Toolbar } from '../ui/Toolbar'
import { TopBar } from '../ui/TopBar'
import { EditorContext } from './EditorContext'
import { openImageFile } from './openImage'
import { useShortcuts } from './useShortcuts'

function hasFiles(e: DragEvent): boolean {
  return Array.from(e.dataTransfer.types).includes('Files')
}

export default function App() {
  const [editor] = useState(() => new Editor())
  const fileInputRef = useRef<HTMLInputElement>(null)
  const dragDepth = useRef(0)
  const [dragging, setDragging] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const openFile = useCallback(
    async (file: File) => {
      setError(null)
      setBusy(true)
      try {
        await openImageFile(editor, file)
      } catch (e) {
        setError(e instanceof Error ? e.message : String(e))
      } finally {
        setBusy(false)
      }
    },
    [editor],
  )

  const showFilePicker = useCallback(() => fileInputRef.current?.click(), [])
  const actions = useMemo(() => ({ openFile: showFilePicker }), [showFilePicker])
  useShortcuts(editor, actions)

  // 오류 메시지는 잠시 뒤 사라진다
  useEffect(() => {
    if (!error) return
    const t = window.setTimeout(() => setError(null), 6000)
    return () => window.clearTimeout(t)
  }, [error])

  return (
    <EditorContext.Provider value={editor}>
      <div
        className="app"
        onDragEnter={(e) => {
          if (!hasFiles(e)) return
          e.preventDefault()
          dragDepth.current += 1
          setDragging(true)
        }}
        onDragOver={(e) => {
          if (!hasFiles(e)) return
          e.preventDefault()
          e.dataTransfer.dropEffect = 'copy'
        }}
        onDragLeave={(e) => {
          if (!hasFiles(e)) return
          dragDepth.current = Math.max(0, dragDepth.current - 1)
          if (dragDepth.current === 0) setDragging(false)
        }}
        onDrop={(e) => {
          if (!hasFiles(e)) return
          e.preventDefault()
          dragDepth.current = 0
          setDragging(false)
          const file = Array.from(e.dataTransfer.files)[0]
          if (file) void openFile(file)
        }}
      >
        <TopBar onOpen={showFilePicker} />
        <Toolbar />
        <CanvasView onOpen={showFilePicker} />
        <LayersPanel />
        <StatusBar />

        <input
          ref={fileInputRef}
          type="file"
          accept={IMAGE_ACCEPT}
          hidden
          onChange={(e) => {
            const file = e.target.files?.[0]
            e.target.value = '' // 같은 파일을 다시 골라도 열리게
            if (file) void openFile(file)
          }}
        />

        {dragging && (
          <div className="drop-overlay">
            <div>여기에 놓으면 이미지를 엽니다</div>
          </div>
        )}
        {busy && <div className="toast">이미지를 여는 중…</div>}
        {error && (
          <div className="toast error" role="alert" onClick={() => setError(null)}>
            {error}
          </div>
        )}
      </div>
    </EditorContext.Provider>
  )
}
