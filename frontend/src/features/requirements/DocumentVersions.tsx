import { useId, useState, type FormEvent } from 'react'
import { ApiError } from '../../api/client'
import { Dialog } from '../../components/Dialog'
import { primaryButton, quietButton } from './TestModeBanner'
import { MAX_UPLOAD_BYTES, useDocumentVersions, useUploadVersion, type RequirementDocument } from './useRequirements'

export function DocumentVersions({ document, canUpload }: { document: RequirementDocument; canUpload: boolean }) {
  const version = document.versionNumber ?? 1
  const history = useDocumentVersions(document.organizationId, document.id, version > 1)
  const [uploading, setUploading] = useState(false)
  const latest = history.data?.[0]?.changes

  return (
    <div className="mb-4">
      <div className="flex flex-wrap items-center gap-3">
        {version > 1 && <p className="text-sm text-text-meta">Version {version}</p>}
        {canUpload && (
          <button type="button" className={quietButton} onClick={() => setUploading(true)}>
            Upload new version
          </button>
        )}
      </div>
      {latest && (
        <details className="mt-2 rounded-lg border border-border bg-surface px-4 py-3 text-sm">
          <summary className="cursor-pointer font-medium text-text-primary">
            Changes in version {version}: {latest.added.length} lines added, {latest.removed.length} removed
          </summary>
          {latest.affectedRequirements.length > 0 && (
            <p className="mt-2">Requirements affected: {latest.affectedRequirements.join(', ')}</p>
          )}
          {latest.decisionsToConfirm > 0 && <p className="mt-1">Decisions to confirm: {latest.decisionsToConfirm}</p>}
          <ul className="mt-2 space-y-1 break-words">
            {latest.added.map((line) => (
              <li key={`added-${line}`}>Added: {line}</li>
            ))}
            {latest.removed.map((line) => (
              <li key={`removed-${line}`} className="text-text-meta">
                Removed: {line}
              </li>
            ))}
          </ul>
        </details>
      )}
      {uploading && <NewVersion document={document} onClose={() => setUploading(false)} />}
    </div>
  )
}

function NewVersion({ document, onClose }: { document: RequirementDocument; onClose(): void }) {
  const fileId = useId()
  const upload = useUploadVersion(document.organizationId, document.id)
  const [file, setFile] = useState<File | null>(null)
  const [confirmed, setConfirmed] = useState(false)
  const tooLarge = Boolean(file && file.size > MAX_UPLOAD_BYTES)

  function submit(event: FormEvent) {
    event.preventDefault()
    if (file && confirmed && !tooLarge) upload.mutate(file)
  }

  const result = upload.data
  return (
    <Dialog title="Upload a new version" onClose={onClose}>
      {result ? (
        <>
          <p role="status" className="mt-3 text-sm leading-6">
            {result.changed
              ? `Version ${result.versionNumber} saved: ${result.added.length} lines added, ${result.removed.length} removed. Analyze the document again.`
              : 'This is the same text as the current version, so nothing changed.'}
          </p>
          <div className="mt-4 flex justify-end">
            <button type="button" className={primaryButton} onClick={onClose}>
              Close
            </button>
          </div>
        </>
      ) : (
        <form className="mt-3 space-y-4" onSubmit={submit}>
          <p className="text-sm leading-6">The current file is kept. Your answers and edits are not removed.</p>
          <div>
            <label htmlFor={fileId} className="text-sm font-medium text-text-primary">
              New file
            </label>
            <input
              id={fileId}
              type="file"
              accept=".pdf,.docx,.md,.markdown,.txt"
              className="mt-1 w-full rounded-md border border-border bg-surface px-3 py-2 text-sm text-text-primary"
              onChange={(event) => setFile(event.target.files?.[0] ?? null)}
            />
            {tooLarge && <p className="mt-1 text-sm text-error-text">The file must be 10 MB or smaller.</p>}
          </div>
          <label className="flex items-start gap-2 text-sm text-text-primary">
            <input type="checkbox" className="mt-1" checked={confirmed} onChange={(event) => setConfirmed(event.target.checked)} />
            <span>I have permission to upload this file and have it processed by AI.</span>
          </label>
          {upload.error && (
            <p role="alert" className="text-sm text-error-text">
              {upload.error instanceof ApiError ? upload.error.message : 'The upload didn’t finish. Try again.'}
            </p>
          )}
          <div className="flex justify-end gap-2">
            <button type="button" className={quietButton} onClick={onClose}>
              Cancel
            </button>
            <button type="submit" className={primaryButton} disabled={!file || !confirmed || tooLarge || upload.isPending}>
              {upload.isPending ? 'Uploading' : 'Upload version'}
            </button>
          </div>
        </form>
      )}
    </Dialog>
  )
}
