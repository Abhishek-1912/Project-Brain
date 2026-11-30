import { strFromU8, unzipSync } from 'fflate'
import { describe, expect, it } from 'vitest'
import { buildZip, safeZipPath, zipName } from './zipFiles'

const file = (path: string, content = path) => ({ path, content })

const contents = (bytes: Uint8Array) =>
  Object.fromEntries(Object.entries(unzipSync(bytes)).map(([path, data]) => [path, strFromU8(data)]))

describe('zip paths', () => {
  it.each([
    ['src/main/Booking.java', 'src/main/Booking.java'],
    ['/etc/passwd', 'etc/passwd'],
    ['///a//b.txt', 'a/b.txt'],
    ['C:\\Users\\x\\a.txt', 'Users/x/a.txt'],
    ['c:/a.txt', 'a.txt'],
    ['C:D:/a.txt', 'a.txt'],
    ['/C:/a.txt', 'a.txt'],
    ['../../outside.txt', 'outside.txt'],
    ['a/../../b/./c.txt', 'a/b/c.txt'],
    [' ../ .. /d.txt', 'd.txt'],
    ['~/e.txt', 'e.txt'],
    ['a\u0000b\u0007.txt', 'ab.txt'],
    ['dir/trailing/', 'dir/trailing'],
    ['.env.example', '.env.example'],
  ])('makes %j safe', (path, safe) => {
    expect(safeZipPath(path)).toBe(safe)
  })

  it.each(['', '   ', '/', '..', '../..', './.', 'C:', '\u0000', '__proto__', '/__proto__'])('rejects %j', (path) => {
    expect(safeZipPath(path)).toBeNull()
  })
})

describe('zip contents', () => {
  it('keeps each file’s folders and text', () => {
    const { bytes, skipped } = buildZip([
      file('src/Booking.java', 'class Booking { /* ₤ é */ }'),
      file('test/BookingTest.java', ''),
    ])

    expect(contents(bytes!)).toEqual({
      'src/Booking.java': 'class Booking { /* ₤ é */ }',
      'test/BookingTest.java': '',
    })
    expect(skipped).toEqual([])
  })

  it('skips and reports files it cannot place safely', () => {
    const { bytes, skipped } = buildZip([
      file('..'),
      file('a.txt', 'first'),
      file('../a.txt', 'second'),
      file('A.TXT', 'third'),
      file('dir', 'a file'),
      file('dir/inside.txt'),
      file('deep/er/x.txt'),
      file('deep', 'a file over a folder'),
      // The zip library cannot hold a file with this one name.
      file('__proto__'),
      file('constructor', 'plain name'),
    ])

    expect(Object.keys(contents(bytes!)).sort()).toEqual(['a.txt', 'constructor', 'deep/er/x.txt', 'dir'])
    expect(contents(bytes!)['a.txt']).toBe('first')
    expect(skipped).toEqual(['..', '../a.txt', 'A.TXT', 'dir/inside.txt', 'deep', '__proto__'])
  })

  it('makes no zip when nothing can be placed', () => {
    expect(buildZip([file('..'), file('/')])).toEqual({ bytes: null, skipped: ['..', '/'] })
  })

  it('is named from the task and the run', () => {
    expect(zipName('cccccccc-cccc-4ccc-8ccc-cccccccccccc', '12345678-aaaa-4aaa-8aaa-aaaaaaaaaaaa')).toBe(
      'task-cccccccc-run-12345678.zip',
    )
  })
})
