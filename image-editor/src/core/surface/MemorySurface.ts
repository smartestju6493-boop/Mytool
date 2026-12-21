import type { Rect } from '../geometry'
import { assertSurfaceSize, copyRect, createPixels, type PixelSurface, type Pixels } from './PixelSurface'

/** 메모리 배열에 픽셀을 담는 표면. 브라우저 없이 테스트할 때 쓴다. */
export class MemorySurface implements PixelSurface, Pixels {
  readonly width: number
  readonly height: number
  readonly data: Uint8ClampedArray<ArrayBuffer>

  constructor(width: number, height: number) {
    assertSurfaceSize(width, height)
    this.width = width
    this.height = height
    this.data = new Uint8ClampedArray(width * height * 4)
  }

  getPixels(rect: Rect): Pixels {
    const out = createPixels(rect.width, rect.height)
    copyRect(this, rect.x, rect.y, out, 0, 0, rect.width, rect.height)
    return out
  }

  putPixels(pixels: Pixels, x: number, y: number): void {
    copyRect(pixels, 0, 0, this, x, y, pixels.width, pixels.height)
  }
}

export const createMemorySurface = (width: number, height: number) => new MemorySurface(width, height)
