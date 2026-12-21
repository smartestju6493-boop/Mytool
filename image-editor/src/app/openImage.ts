import type { Editor } from '../core/Editor'
import { LARGE_IMAGE_PIXELS, decodeImageFile, documentFromBitmap, isImageFile } from '../core/io/importImage'

/** 이미지 파일을 새 문서로 연다. 실패하면 사용자에게 보여 줄 메시지를 담은 Error를 던진다. */
export async function openImageFile(editor: Editor, file: File): Promise<void> {
  if (!isImageFile(file)) {
    throw new Error(`"${file.name}"은(는) 열 수 있는 이미지 파일이 아닙니다.`)
  }
  const bitmap = await decodeImageFile(file)
  try {
    const pixels = bitmap.width * bitmap.height
    if (pixels > LARGE_IMAGE_PIXELS) {
      const mp = Math.round(pixels / 1_000_000)
      const ok = window.confirm(
        `이 이미지는 ${bitmap.width} × ${bitmap.height} (${mp}MP)로 매우 큽니다.\n메모리를 많이 써서 느려질 수 있어요. 계속 열까요?`,
      )
      if (!ok) return
    }
    editor.openDocument(documentFromBitmap(bitmap), file.name)
  } finally {
    bitmap.close()
  }
}
