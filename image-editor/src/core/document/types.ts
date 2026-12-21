import type { Selection } from '../selection/Selection'
import type { PixelSurface } from '../surface/PixelSurface'

export type LayerId = string

/** 지금은 픽셀 레이어만. 이후 'text' | 'shape'를 더한다. */
export type LayerKind = 'raster'

/** 지금은 보통만. 이후 'multiply' | 'screen' | 'overlay' ... 를 더한다. */
export type BlendMode = 'normal'

export interface Layer {
  readonly id: LayerId
  name: string
  kind: LayerKind
  visible: boolean
  /** 0 ~ 1 */
  opacity: number
  blendMode: BlendMode
  /** 레이어 픽셀 영역의 왼쪽 위 위치 (문서 좌표). 이동 도구는 이 값만 바꾼다. */
  x: number
  y: number
  /** 레이어 픽셀. 칠하는 범위에 맞춰 커질 수 있다. */
  surface: PixelSurface
}

export interface EditorDocument {
  /** 캔버스 크기 = 내보낼 이미지 크기 */
  width: number
  height: number
  /** 0번이 맨 아래 */
  layers: Layer[]
  activeLayerId: LayerId | null
  selection: Selection | null
}
