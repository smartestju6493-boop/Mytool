import type { Point } from '../geometry'
import type { Tool, ToolContext, ToolPointerEvent } from './Tool'

/** 손 도구: 끌어서 화면을 옮긴다. 스페이스를 누르고 있거나 가운데 버튼으로 끌 때도 이 도구가 쓰인다. */
export class HandTool implements Tool {
  readonly id = 'hand' as const
  private last: Point | null = null

  pointerDown(_ctx: ToolContext, e: ToolPointerEvent): void {
    this.last = e.screen
  }

  pointerMove(ctx: ToolContext, e: ToolPointerEvent): void {
    if (!this.last) return
    ctx.panBy(e.screen.x - this.last.x, e.screen.y - this.last.y)
    this.last = e.screen
  }

  pointerUp(ctx: ToolContext, e: ToolPointerEvent): void {
    this.pointerMove(ctx, e)
    this.last = null
  }

  cancel(): void {
    this.last = null
  }
}
