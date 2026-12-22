import { describe, expect, it } from 'vitest'
import { MemorySurface } from './MemorySurface'
import { createPixels } from './PixelSurface'

function solid(width: number, height: number, value: number) {
  const p = createPixels(width, height)
  p.data.fill(value)
  return p
}

describe('MemorySurface', () => {
  it('처음에는 모두 투명하다', () => {
    const s = new MemorySurface(4, 4)
    expect(s.getPixels({ x: 0, y: 0, width: 4, height: 4 }).data.every((v) => v === 0)).toBe(true)
  })

  it('넣은 픽셀을 같은 위치에서 다시 읽는다', () => {
    const s = new MemorySurface(4, 4)
    s.putPixels(solid(2, 2, 200), 1, 1)
    const all = s.getPixels({ x: 0, y: 0, width: 4, height: 4 })
    const at = (x: number, y: number) => all.data[(y * 4 + x) * 4]
    expect(at(0, 0)).toBe(0)
    expect(at(1, 1)).toBe(200)
    expect(at(2, 2)).toBe(200)
    expect(at(3, 3)).toBe(0)
  })

  it('표면 밖으로 나간 부분은 버리고, 밖을 읽으면 투명이다', () => {
    const s = new MemorySurface(3, 3)
    s.putPixels(solid(3, 3, 255), 2, 2) // 오른쪽 아래 한 칸만 들어간다
    const p = s.getPixels({ x: 1, y: 1, width: 4, height: 4 })
    const at = (x: number, y: number) => p.data[(y * 4 + x) * 4 + 3]
    expect(at(1, 1)).toBe(255) // 표면 (2,2)
    expect(at(0, 0)).toBe(0) // 표면 (1,1)
    expect(at(3, 3)).toBe(0) // 표면 밖
  })

  it('잘못된 크기는 거부한다', () => {
    expect(() => new MemorySurface(0, 10)).toThrow()
    expect(() => new MemorySurface(1.5, 10)).toThrow()
  })
})
