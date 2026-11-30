import { strToU8, zipSync } from 'fflate'

/**
 * A submitted path made relative and unable to leave the folder it is unzipped into: no leading slash or drive
 * letter, no "." or ".." parts, no control characters. null when nothing usable is left.
 */
export function safeZipPath(path: string): string | null {
  const parts = path
    .replace(/\p{Cc}/gu, '')
    .replace(/\\/g, '/')
    .trim()
    .replace(/^(\/|[A-Za-z]:)+/, '')
    .split('/')
    .map((part) => part.trim())
    .filter((part) => !['', '.', '..', '~'].includes(part))
  const safe = parts.join('/')
  // The zip library cannot hold a file with this one name.
  return safe && safe !== '__proto__' ? safe : null
}

/** The folders a path sits in: "a/b/c" is in "a" and "a/b". */
const folders = (path: string) =>
  path
    .split('/')
    .slice(0, -1)
    .map((_, index, parts) => parts.slice(0, index + 1).join('/'))

/**
 * Zips draft files in the browser. A file is left out, and reported, when its path cannot be made safe or clashes with
 * an earlier file. Names differing only in capitals clash, because many computers treat them as the same.
 */
export function buildZip(files: { path: string; content: string }[]) {
  const entries: Record<string, Uint8Array> = {}
  const taken = new Set<string>()
  const used = new Set<string>()
  const skipped: string[] = []
  for (const file of files) {
    const path = safeZipPath(file.path)
    const key = path?.toLowerCase()
    if (!path || !key || taken.has(key) || used.has(key) || folders(key).some((folder) => taken.has(folder))) {
      skipped.push(file.path)
      continue
    }
    taken.add(key)
    folders(key).forEach((folder) => used.add(folder))
    entries[path] = strToU8(file.content)
  }
  return { bytes: taken.size > 0 ? zipSync(entries) : null, skipped }
}

export const zipName = (taskId: string, runId: string) => `task-${taskId.slice(0, 8)}-run-${runId.slice(0, 8)}.zip`
