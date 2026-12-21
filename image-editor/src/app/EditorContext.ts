import { createContext } from 'react'
import type { Editor } from '../core/Editor'

export const EditorContext = createContext<Editor | null>(null)
