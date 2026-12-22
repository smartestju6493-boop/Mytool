import type { Rect } from '../geometry'

/** 픽셀 덩어리. ImageData와 모양이 같아서 그대로 주고받을 수 있다. RGBA 순서, 한 픽셀에 4바이트. */
export interface Pixels {
  readonly width: number
  readonly height: number
  readonly data: Uint8ClampedArray<ArrayBuffer>
}

/**
 * 레이어 하나의 픽셀 저장소.
 * 편집 엔진은 이 인터페이스만 알고, 실제 저장 방식(브라우저 캔버스 / 테스트용 메모리 배열)은 모른다.
 * 좌표는 모두 정수 픽셀이다.
 */
export interface PixelSurface {
  readonly width: number
  readonly height: number
  /** rect 영역의 픽셀 사본. 표면 밖 부분은 투명(0)으로 채운다. */
  getPixels(rect: Rect): Pixels
  /** (x, y)에 픽셀을 덮어쓴다. 표면 밖으로 나간 부분은 버린다. */
  putPixels(pixels: Pixels, x: number, y: number): void
  /** 화면 합성에 쓸 그림 원본. 브라우저 구현에만 있다. */
  readonly drawable?: CanvasImageSource
}

export type SurfaceFactory = (width: number, height: number) => PixelSurface

export function createPixels(width: number, height: number): Pixels {
  assertSurfaceSize(width, height)
  return { width, height, data: new Uint8ClampedArray(width * height * 4) }
}

export function assertSurfaceSize(width: number, height: number): void {
  if (!Number.isInteger(width) || !Number.isInteger(height) || width <= 0 || height <= 0) {
    throw new Error(`잘못된 크기입니다: ${width} × ${height}`)
  }
}

/**
 * src의 (sx, sy)에서 w × h 영역을 dst의 (dx, dy)로 복사한다.
 * 어느 한쪽 범위를 벗어나는 부분은 건너뛴다.
 */
export function copyRect(
  src: Pixels,
  sx: number,
  sy: number,
  dst: Pixels,
  dx: number,
  dy: number,
  w: number,
  h: number,
): void {
  const x0 = Math.max(0, -sx, -dx)
  const y0 = Math.max(0, -sy, -dy)
  const x1 = Math.min(w, src.width - sx, dst.width - dx)
  const y1 = Math.min(h, src.height - sy, dst.height - dy)
  if (x1 <= x0 || y1 <= y0) return
  const rowBytes = (x1 - x0) * 4
  for (let j = y0; j < y1; j++) {
    const s = ((sy + j) * src.width + (sx + x0)) * 4
    const d = ((dy + j) * dst.width + (dx + x0)) * 4
    dst.data.set(src.data.subarray(s, s + rowBytes), d)
  }
}
