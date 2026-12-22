import type { BlendMode, EditorDocument } from '../document/types'
import { CanvasSurface } from '../surface/CanvasSurface'

/** 레이어 블렌드 모드 → Canvas 2D 합성 모드 */
export function compositeOperation(mode: BlendMode): GlobalCompositeOperation {
  switch (mode) {
    case 'normal':
      return 'source-over'
  }
}

/**
 * 보이는 레이어를 문서 크기 버퍼 하나로 합친다.
 * 문서 내용(contentVersion)이 바뀔 때만 다시 합치고, 확대·이동 때는 이 버퍼를 그대로 그린다.
 * 블렌드 모드가 체크무늬가 아니라 아래 레이어와 섞이도록 화면과 따로 합성한다.
 */
export class Compositor {
  private buffer: CanvasSurface | null = null
  private builtVersion = -1
  private builtDoc: EditorDocument | null = null

  composite(doc: EditorDocument, version: number): CanvasImageSource {
    if (!this.buffer || this.buffer.width !== doc.width || this.buffer.height !== doc.height) {
      this.buffer = new CanvasSurface(doc.width, doc.height)
      this.builtVersion = -1
    }
    if (version !== this.builtVersion || doc !== this.builtDoc) {
      const ctx = this.buffer.ctx
      ctx.setTransform(1, 0, 0, 1, 0, 0)
      ctx.globalAlpha = 1
      ctx.globalCompositeOperation = 'source-over'
      ctx.clearRect(0, 0, doc.width, doc.height)
      for (const layer of doc.layers) {
        const source = layer.surface.drawable
        if (!layer.visible || layer.opacity <= 0 || !source) continue
        ctx.globalAlpha = layer.opacity
        ctx.globalCompositeOperation = compositeOperation(layer.blendMode)
        ctx.drawImage(source, layer.x, layer.y)
      }
      ctx.globalAlpha = 1
      ctx.globalCompositeOperation = 'source-over'
      this.builtVersion = version
      this.builtDoc = doc
    }
    return this.buffer.canvas
  }

  dispose(): void {
    this.buffer = null
    this.builtDoc = null
    this.builtVersion = -1
  }
}
