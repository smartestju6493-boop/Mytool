import { createDocument, createLayer } from '../document/createDocument'
import type { EditorDocument } from '../document/types'
import { CanvasSurface } from '../surface/CanvasSurface'

/** 파일 선택 창에 보여 줄 형식 */
export const IMAGE_ACCEPT = 'image/png,image/jpeg,image/webp,image/gif,image/bmp,image/avif'

/** 이보다 픽셀이 많으면 열기 전에 확인한다 (메모리를 많이 씀) */
export const LARGE_IMAGE_PIXELS = 50_000_000

export function isImageFile(file: File): boolean {
  return file.type.startsWith('image/') && file.type !== 'image/svg+xml'
}

/** 파일을 이미지로 해독한다. 사진의 회전 정보(EXIF)도 반영된다. */
export async function decodeImageFile(file: File): Promise<ImageBitmap> {
  try {
    return await createImageBitmap(file)
  } catch {
    throw new Error(`"${file.name}" 파일을 이미지로 열 수 없습니다. PNG, JPG, WebP, GIF, BMP 파일인지 확인해 주세요.`)
  }
}

/** 해독한 이미지로 '배경' 레이어 하나짜리 문서를 만든다. bitmap은 닫지 않는다. */
export function documentFromBitmap(bitmap: ImageBitmap): EditorDocument {
  const surface = new CanvasSurface(bitmap.width, bitmap.height)
  surface.ctx.drawImage(bitmap, 0, 0)
  return createDocument(bitmap.width, bitmap.height, [createLayer(surface, { name: '배경' })])
}
