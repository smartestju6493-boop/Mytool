import type { Rect } from '../geometry'

/** 사각형 선택 영역 (문서 좌표). 나중에 원형·올가미 선택이 생기면 마스크 방식으로 넓힌다. */
export interface RectSelection {
  readonly type: 'rect'
  readonly rect: Rect
}

export type Selection = RectSelection
