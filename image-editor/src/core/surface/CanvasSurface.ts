import type { Rect } from '../geometry'
import { assertSurfaceSize, type PixelSurface, type Pixels } from './PixelSurface'

export type Canvas2DContext = OffscreenCanvasRenderingContext2D | CanvasRenderingContext2D

/** 브라우저 캔버스(가능하면 OffscreenCanvas)에 픽셀을 담는 표면. */
export class CanvasSurface implements PixelSurface {
  readonly canvas: OffscreenCanvas | HTMLCanvasElement
  readonly ctx: Canvas2DContext

  constructor(width: number, height: number) {
    assertSurfaceSize(width, height)
    let ctx: Canvas2DContext | null
    if (typeof OffscreenCanvas !== 'undefined') {
      const canvas = new OffscreenCanvas(width, height)
      ctx = canvas.getContext('2d')
      this.canvas = canvas
    } else {
      const canvas = document.createElement('canvas')
      canvas.width = width
      canvas.height = height
      ctx = canvas.getContext('2d')
      this.canvas = canvas
    }
    if (!ctx) {
      throw new Error(`${width} × ${height} 크기의 캔버스를 만들 수 없습니다. 이미지가 너무 클 수 있습니다.`)
    }
    this.ctx = ctx
  }

  get width(): number {
    return this.canvas.width
  }

  get height(): number {
    return this.canvas.height
  }

  get drawable(): CanvasImageSource {
    return this.canvas
  }

  getPixels(rect: Rect): Pixels {
    return this.ctx.getImageData(rect.x, rect.y, rect.width, rect.height)
  }

  putPixels(pixels: Pixels, x: number, y: number): void {
    const image =
      pixels instanceof ImageData ? pixels : new ImageData(new Uint8ClampedArray(pixels.data), pixels.width, pixels.height)
    this.ctx.putImageData(image, x, y)
  }
}

export const createCanvasSurface = (width: number, height: number) => new CanvasSurface(width, height)
