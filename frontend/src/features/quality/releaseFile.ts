export function releaseFileName(name: string) {
  const cleaned = name
    .replace(/[^A-Za-z0-9._-]/g, '-')
    .replace(/-{2,}/g, '-')
    .replace(/^[-.]+|[-.]+$/g, '')
  return `release-${cleaned || 'notes'}.md`
}

export function downloadReleaseNotes(name: string, notes: string | null | undefined) {
  const url = URL.createObjectURL(new Blob([notes || `# ${name}\n`], { type: 'text/markdown' }))
  const link = document.createElement('a')
  link.href = url
  link.download = releaseFileName(name)
  link.click()
  URL.revokeObjectURL(url)
}
