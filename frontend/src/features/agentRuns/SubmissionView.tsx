import { useState, type ReactNode } from 'react'
import { quietButton } from '../requirements/TestModeBanner'
import type { AgentSubmission, SubmissionContent } from './useAgentRuns'
import { buildZip } from './zipFiles'

interface Check {
  name: string
  passed: boolean
  message: string
}

interface Answer {
  criterion: string
  met: boolean
  reason?: string
}

function Part({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div>
      <h4 className="text-sm font-semibold text-text-primary">{title}</h4>
      <div className="mt-1 text-sm break-words">{children}</div>
    </div>
  )
}

function save(name: string, data: Blob) {
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = name
  link.click()
  URL.revokeObjectURL(url)
}

function DownloadZip({ name, files }: { name: string; files: NonNullable<SubmissionContent['files']> }) {
  const [skipped, setSkipped] = useState<string[]>([])

  function download() {
    const zip = buildZip(files)
    setSkipped(zip.skipped)
    if (zip.bytes) save(name, new Blob([new Uint8Array(zip.bytes)], { type: 'application/zip' }))
  }

  return (
    <div className="mt-2">
      <button type="button" className={quietButton} onClick={download}>
        Download as ZIP
      </button>
      {skipped.length > 0 && (
        <p role="status" className="mt-1 text-xs break-all text-warning">
          Left out of the zip, because the path can’t be used safely: {skipped.join(', ')}
        </p>
      )}
    </div>
  )
}

function DraftFile({ file }: { file: NonNullable<SubmissionContent['files']>[number] }) {
  const [copied, setCopied] = useState<string | null>(null)

  async function copy() {
    try {
      await navigator.clipboard.writeText(file.content)
      setCopied('Copied')
    } catch {
      setCopied('Copy failed')
    }
  }

  function download() {
    // Only the file name, so a submitted path can never choose a folder.
    const name = file.path.split(/[\\/]/).pop() || 'draft.txt'
    save(name, new Blob([file.content], { type: 'text/plain' }))
  }

  return (
    <li className="mt-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="font-mono text-xs break-all text-text-primary">{file.path}</span>
        <span className="flex items-center gap-2">
          {copied && <span className="text-xs text-text-meta">{copied}</span>}
          <button type="button" className={quietButton} aria-label={`Copy ${file.path}`} onClick={() => void copy()}>
            Copy
          </button>
          <button type="button" className={quietButton} aria-label={`Download ${file.path}`} onClick={download}>
            Download
          </button>
        </span>
      </div>
      <pre className="mt-1 max-h-64 overflow-auto rounded-md bg-surface-low p-3 font-mono text-xs">{file.content}</pre>
    </li>
  )
}

/** What the agent handed in. Everything is shown as plain text. */
export function SubmissionView({ submission, zip }: { submission: AgentSubmission; zip: string }) {
  const content = submission.content as unknown as SubmissionContent
  const failed = (submission.checkResults as Check[]).filter((check) => !check.passed)
  const answers = submission.criteriaReport as unknown as Answer[]

  return (
    <section aria-label="Submitted work" className="mt-4 flex flex-col gap-4">
      {failed.length > 0 ? (
        <div className="rounded-md bg-warning-tint p-3">
          <Part title="Failed checks">
            <ul className="list-disc pl-5 text-text-primary">
              {failed.map((check) => (
                <li key={check.name}>{check.message}</li>
              ))}
            </ul>
          </Part>
        </div>
      ) : (
        <p className="text-sm text-success">All checks passed.</p>
      )}
      {answers.length > 0 && (
        <Part title="Acceptance criteria">
          <ul className="flex flex-col gap-2">
            {answers.map((answer, index) => (
              <li key={index}>
                <span className={answer.met ? 'font-medium text-success' : 'font-medium text-warning'}>
                  {answer.met ? 'Met' : 'Not met'}
                </span>{' '}
                {answer.criterion}
                {answer.reason && <span className="block text-xs text-text-meta">{answer.reason}</span>}
              </li>
            ))}
          </ul>
          <p className="mt-1 text-xs text-text-meta">This is the agent’s own view. Check it yourself.</p>
        </Part>
      )}
      <Part title="Summary">
        <p className="whitespace-pre-wrap">{content.summary}</p>
      </Part>
      {!!content.plan?.length && (
        <Part title="Plan">
          <ol className="list-decimal pl-5">
            {content.plan.map((step, index) => (
              <li key={index}>{step}</li>
            ))}
          </ol>
        </Part>
      )}
      {content.sections?.map((section, index) => (
        <Part key={index} title={section.title}>
          <p className="whitespace-pre-wrap">{section.body}</p>
        </Part>
      ))}
      {!!content.testCases?.length && (
        <Part title="Test cases">
          <ol className="flex list-decimal flex-col gap-2 pl-5">
            {content.testCases.map((test, index) => (
              <li key={index}>
                <span className="font-medium text-text-primary">{test.title}</span>
                <ol className="list-[lower-alpha] pl-5">
                  {test.steps?.map((step, position) => (
                    <li key={position}>{step}</li>
                  ))}
                </ol>
                Expected: {test.expected}
              </li>
            ))}
          </ol>
        </Part>
      )}
      {!!content.tasks?.length && (
        <Part title="Task breakdown">
          <ul className="flex flex-col gap-2">
            {content.tasks.map((item, index) => (
              <li key={index}>
                <span className="font-medium text-text-primary">{item.title}</span>
                {item.jobRole && <span className="text-xs text-text-meta"> ({item.jobRole})</span>}
                {item.description && <p>{item.description}</p>}
                <ul className="list-disc pl-5">
                  {item.acceptanceCriteria?.map((criterion, position) => (
                    <li key={position}>{criterion}</li>
                  ))}
                </ul>
              </li>
            ))}
          </ul>
        </Part>
      )}
      {!!content.files?.length && (
        <Part title="Files">
          <p className="text-xs text-text-meta">Draft text only. Nothing has been run or tested.</p>
          <DownloadZip name={zip} files={content.files} />
          <ul>
            {content.files.map((file, index) => (
              <DraftFile key={index} file={file} />
            ))}
          </ul>
        </Part>
      )}
    </section>
  )
}
