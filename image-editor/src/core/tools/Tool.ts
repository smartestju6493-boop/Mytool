import type { Point } from '../geometry'

export type ToolId = 'move' | 'marquee' | 'brush' | 'eraser' | 'hand'

export interface ToolPointerEvent {
  /** 캔버스 요소 기준 CSS 픽셀 */
  readonly screen: Point
  /** 문서 좌표 (소수 포함) */
  readonly doc: Point
  readonly button: number
  readonly shiftKey: boolean
  readonly altKey: boolean
  readonly ctrlKey: boolean
}

/** 도구가 편집기에 요청할 수 있는 일. 도구는 Editor 전체를 몰라도 된다. 단계마다 늘어난다. */
export interface ToolContext {
  panBy(dx: number, dy: number): void
}

export interface Tool {
  readonly id: ToolId
  pointerDown(ctx: ToolContext, e: ToolPointerEvent): void
  pointerMove(ctx: ToolContext, e: ToolPointerEvent): void
  pointerUp(ctx: ToolContext, e: ToolPointerEvent): void
  /** 드래그 도중 창이 포커스를 잃는 등으로 중단될 때 */
  cancel(ctx: ToolContext): void
}
