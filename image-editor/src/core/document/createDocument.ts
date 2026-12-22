import type { PixelSurface } from '../surface/PixelSurface'
import type { EditorDocument, Layer, LayerId } from './types'

let fallbackCounter = 0

export function newLayerId(): LayerId {
  // randomUUID는 https나 localhost에서만 있으므로 없을 때를 대비한다
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  fallbackCounter += 1
  return `layer-${Date.now().toString(36)}-${fallbackCounter}-${Math.random().toString(36).slice(2, 8)}`
}

export interface NewLayerOptions {
  name?: string
  x?: number
  y?: number
  visible?: boolean
  opacity?: number
}

export function createLayer(surface: PixelSurface, options: NewLayerOptions = {}): Layer {
  return {
    id: newLayerId(),
    name: options.name ?? '레이어',
    kind: 'raster',
    visible: options.visible ?? true,
    opacity: options.opacity ?? 1,
    blendMode: 'normal',
    x: options.x ?? 0,
    y: options.y ?? 0,
    surface,
  }
}

/** 캔버스 크기와 레이어 목록으로 문서를 만든다. 맨 위 레이어가 선택된 상태로 시작한다. */
export function createDocument(width: number, height: number, layers: Layer[]): EditorDocument {
  return {
    width,
    height,
    layers,
    activeLayerId: layers.length > 0 ? layers[layers.length - 1].id : null,
    selection: null,
  }
}
