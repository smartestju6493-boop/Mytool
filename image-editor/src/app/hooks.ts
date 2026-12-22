import { useContext, useSyncExternalStore } from 'react'
import type { Editor, EditorSnapshot } from '../core/Editor'
import { EditorContext } from './EditorContext'

export function useEditorInstance(): Editor {
  const editor = useContext(EditorContext)
  if (!editor) throw new Error('EditorContext가 없습니다')
  return editor
}

/**
 * 편집기 상태에서 필요한 부분만 골라 구독한다. 고른 값이 바뀔 때만 컴포넌트가 다시 그려진다.
 * selector는 새 객체를 만들지 말고 스냅샷 안의 값이나 원시값을 돌려줘야 한다.
 */
export function useEditor<T>(selector: (s: EditorSnapshot) => T): T {
  const editor = useEditorInstance()
  return useSyncExternalStore(editor.subscribe, () => selector(editor.getSnapshot()))
}
