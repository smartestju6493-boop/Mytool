import type { ToolId } from './Tool'

export interface ToolInfo {
  readonly id: ToolId
  readonly label: string
  /** KeyboardEvent.code. 한글 입력 상태에서도 같은 키로 동작하도록 물리 키로 정한다. */
  readonly code: string
  readonly key: string
}

/** 왼쪽 도구 모음에 위에서부터 놓이는 순서 */
export const TOOL_CATALOG: readonly ToolInfo[] = [
  { id: 'move', label: '이동', code: 'KeyV', key: 'V' },
  { id: 'marquee', label: '사각형 선택', code: 'KeyM', key: 'M' },
  { id: 'brush', label: '브러시', code: 'KeyB', key: 'B' },
  { id: 'eraser', label: '지우개', code: 'KeyE', key: 'E' },
  { id: 'hand', label: '손', code: 'KeyH', key: 'H' },
]

/** 도구별 마우스 커서 (CSS cursor 값) */
export function toolCursor(tool: ToolId, dragging: boolean): string {
  switch (tool) {
    case 'hand':
      return dragging ? 'grabbing' : 'grab'
    default:
      return 'default'
  }
}
