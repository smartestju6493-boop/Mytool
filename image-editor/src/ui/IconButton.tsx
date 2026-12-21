import type { LucideIcon } from 'lucide-react'
import type { ReactNode } from 'react'

interface IconButtonProps {
  icon?: LucideIcon
  label: string
  /** 버튼에 글자도 보여 줄 때 */
  text?: ReactNode
  shortcut?: string
  onClick?: () => void
  disabled?: boolean
  active?: boolean
  className?: string
}

/** 툴팁(title)에 이름과 단축키를 보여 주는 버튼. 마우스로 눌러도 포커스를 가져가지 않아 스페이스 단축키와 부딪히지 않는다. */
export function IconButton({ icon: Icon, label, text, shortcut, onClick, disabled, active, className }: IconButtonProps) {
  const title = shortcut ? `${label} (${shortcut})` : label
  return (
    <button
      type="button"
      className={['btn', active ? 'active' : '', className ?? ''].filter(Boolean).join(' ')}
      title={title}
      aria-label={label}
      aria-pressed={active}
      disabled={disabled}
      onMouseDown={(e) => e.preventDefault()}
      onClick={onClick}
    >
      {Icon && <Icon size={16} strokeWidth={1.75} aria-hidden />}
      {text !== undefined && <span>{text}</span>}
    </button>
  )
}
