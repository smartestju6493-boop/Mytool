import { Brush, Eraser, Hand, Move, SquareDashed, type LucideIcon } from 'lucide-react'
import { useEditor, useEditorInstance } from '../app/hooks'
import { TOOL_CATALOG } from '../core/tools/catalog'
import type { ToolId } from '../core/tools/Tool'

const ICONS: Record<ToolId, LucideIcon> = {
  move: Move,
  marquee: SquareDashed,
  brush: Brush,
  eraser: Eraser,
  hand: Hand,
}

export function Toolbar() {
  const editor = useEditorInstance()
  const activeTool = useEditor((s) => s.activeTool)
  const effectiveTool = useEditor((s) => s.effectiveTool)

  return (
    <nav className="toolbar" aria-label="도구">
      {TOOL_CATALOG.map((tool) => {
        const Icon = ICONS[tool.id]
        const ready = editor.isToolReady(tool.id)
        const active = activeTool === tool.id
        // 스페이스를 누르고 있어 잠깐 바뀐 도구
        const temporary = !active && effectiveTool === tool.id
        return (
          <button
            key={tool.id}
            type="button"
            className={['tool', active ? 'active' : '', temporary ? 'temporary' : ''].filter(Boolean).join(' ')}
            title={ready ? `${tool.label} (${tool.key})` : `${tool.label} (${tool.key}) · 준비 중`}
            aria-label={tool.label}
            aria-pressed={active}
            disabled={!ready}
            onMouseDown={(e) => e.preventDefault()}
            onClick={() => editor.setActiveTool(tool.id)}
          >
            <Icon size={18} strokeWidth={1.75} aria-hidden />
          </button>
        )
      })}
    </nav>
  )
}
