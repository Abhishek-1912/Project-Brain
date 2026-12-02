import { useState } from 'react'
import { LoadingState } from '../../components/LoadingState'
import { useMembers } from '../tasks/useTasks'
import { formatSize } from './formatSize'
import { quietButton } from './TestModeBanner'
import { downloadRequirementFile, useRequirementText, type RequirementDocument } from './useRequirements'

export function DocumentFile({ document }: { document: RequirementDocument }) {
  const { organizationId: orgId, id } = document
  const [showText, setShowText] = useState(false)
  const [downloadFailed, setDownloadFailed] = useState(false)
  const members = useMembers(orgId)
  const text = useRequirementText(orgId, id, showText)
  const uploader = members.data?.find((member) => member.userId === document.uploadedBy)

  async function download() {
    setDownloadFailed(false)
    try {
      await downloadRequirementFile(orgId, id, document.name)
    } catch {
      setDownloadFailed(true)
    }
  }

  return (
    <div className="mb-4">
      <p className="text-sm text-text-meta">
        Uploaded {new Date(document.createdAt).toLocaleDateString()}
        {uploader && ` by ${uploader.displayName || uploader.email}`} · {formatSize(document.sizeBytes)} ·{' '}
        {document.characters.toLocaleString()} characters read
      </p>
      <div className="mt-2 flex flex-wrap gap-2">
        <button type="button" className={quietButton} aria-expanded={showText} onClick={() => setShowText(!showText)}>
          {showText ? 'Hide text' : 'Show text'}
        </button>
        <button type="button" className={quietButton} onClick={() => void download()}>
          Download original
        </button>
      </div>
      {downloadFailed && (
        <p role="alert" className="mt-2 text-sm text-error-text">
          The file didn’t download. Check your connection, then try again.
        </p>
      )}
      {showText &&
        (text.data ? (
          <pre
            tabIndex={0}
            aria-label="Document text"
            className="mt-3 max-h-96 overflow-auto rounded-lg border border-border bg-surface p-4 font-sans text-sm leading-6 break-words whitespace-pre-wrap text-text-primary"
          >
            {text.data.text}
          </pre>
        ) : text.isError ? (
          <p role="alert" className="mt-2 text-sm text-error-text">
            The text didn’t load. Hide it, then try again.
          </p>
        ) : (
          <LoadingState label="Loading text" />
        ))}
    </div>
  )
}
