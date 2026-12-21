import { useEffect } from 'react'
import type { Editor } from '../core/Editor'
import { TOOL_CATALOG } from '../core/tools/catalog'

interface ShortcutActions {
  openFile: () => void
}

function isTyping(target: EventTarget | null): boolean {
  return (
    target instanceof HTMLElement &&
    (target.isContentEditable || target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.tagName === 'SELECT')
  )
}

/**
 * 전역 단축키. 한글 입력 상태에서도 동작하도록 e.key가 아니라 물리 키(e.code)로 판단한다.
 */
export function useShortcuts(editor: Editor, actions: ShortcutActions): void {
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (isTyping(e.target)) return

      if (e.code === 'Space') {
        e.preventDefault() // 페이지 스크롤, 버튼 눌림 방지
        if (!e.repeat) editor.setSpaceHeld(true)
        return
      }

      if (e.ctrlKey || e.metaKey) {
        switch (e.code) {
          case 'KeyO':
            e.preventDefault()
            actions.openFile()
            return
          case 'Digit0':
          case 'Numpad0':
            e.preventDefault()
            editor.fitToScreen()
            return
          case 'Digit1':
          case 'Numpad1':
            e.preventDefault()
            editor.actualPixels()
            return
          case 'Equal':
          case 'NumpadAdd':
            e.preventDefault()
            editor.zoomIn()
            return
          case 'Minus':
          case 'NumpadSubtract':
            e.preventDefault()
            editor.zoomOut()
            return
        }
        return
      }

      if (e.altKey || e.shiftKey) return
      const tool = TOOL_CATALOG.find((t) => t.code === e.code)
      if (tool) {
        e.preventDefault()
        editor.setActiveTool(tool.id)
      }
    }

    const onKeyUp = (e: KeyboardEvent) => {
      if (e.code === 'Space') {
        e.preventDefault()
        editor.setSpaceHeld(false)
      }
    }

    // 다른 창으로 넘어가면 스페이스가 눌린 채로 남지 않게 한다
    const onBlur = () => {
      editor.setSpaceHeld(false)
      editor.cancelDrag()
    }

    // Ctrl+휠로 브라우저 화면 전체가 확대되는 것을 막는다
    const onWheel = (e: WheelEvent) => {
      if (e.ctrlKey) e.preventDefault()
    }

    window.addEventListener('keydown', onKeyDown)
    window.addEventListener('keyup', onKeyUp)
    window.addEventListener('blur', onBlur)
    window.addEventListener('wheel', onWheel, { passive: false })
    return () => {
      window.removeEventListener('keydown', onKeyDown)
      window.removeEventListener('keyup', onKeyUp)
      window.removeEventListener('blur', onBlur)
      window.removeEventListener('wheel', onWheel)
    }
  }, [editor, actions])
}
