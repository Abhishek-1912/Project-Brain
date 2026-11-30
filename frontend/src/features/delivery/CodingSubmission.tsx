import type { AgentSubmission } from '../agentRuns/useAgentRuns'

interface Check {
  name: string
  command?: string
  passed?: number | null
  total?: number | null
  failed?: number | null
  outputTail?: string
}

interface ChangedFile {
  path: string
  status: string
  additions: number
  deletions: number
}

interface Answer {
  criterion: string
  met: boolean
  reason?: string
}

interface Content {
  pullRequest: { number: number; url: string }
  headSha: string
  changedFiles: ChangedFile[]
  checks: Check[]
  summary: string
}

function checkLine(check: Check) {
  if (check.passed != null && check.failed != null) return `${check.name}: ${check.passed} passed, ${check.failed} failed`
  return `${check.name}: ${check.failed ? 'failed' : 'passed'}`
}

/** A pull request handed in by a coding agent. The code itself is reviewed on GitHub or in an editor. */
export function CodingSubmission({ submission }: { submission: AgentSubmission }) {
  const content = submission.content as unknown as Content
  const answers = submission.criteriaReport as unknown as Answer[]
  const failed = content.checks.filter((check) => (check.failed ?? 0) > 0)
  const passed = content.checks.filter((check) => !((check.failed ?? 0) > 0))
  return (
    <section aria-label="Submitted work" className="mt-4 flex flex-col gap-4 text-sm">
      {failed.length > 0 && (
        <div className="rounded-md bg-warning-tint p-3">
          <h4 className="font-semibold text-text-primary">Failed checks</h4>
          <ul className="mt-1 list-disc pl-5">
            {failed.map((check) => (
              <li key={check.name}>{checkLine(check)}</li>
            ))}
          </ul>
        </div>
      )}
      {passed.length > 0 && (
        <ul className="text-success">
          {passed.map((check) => (
            <li key={check.name}>{checkLine(check)}</li>
          ))}
        </ul>
      )}
      {content.checks.length === 0 && <p className="text-text-meta">The repository had no test or lint command to run.</p>}
      {answers.length > 0 && (
        <div>
          <h4 className="font-semibold text-text-primary">Acceptance criteria</h4>
          <ul className="mt-1 flex flex-col gap-2">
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
        </div>
      )}
      <div>
        <h4 className="font-semibold text-text-primary">Summary</h4>
        <p className="mt-1 whitespace-pre-wrap">{content.summary}</p>
      </div>
      <div>
        <h4 className="font-semibold text-text-primary">Changed files</h4>
        <ul className="mt-1 font-mono text-xs">
          {content.changedFiles.map((file) => (
            <li key={file.path} className="flex justify-between gap-3">
              <span className="break-all">{file.path}</span>
              <span className="text-text-meta">{`+${file.additions} −${file.deletions}`}</span>
            </li>
          ))}
        </ul>
      </div>
      <p>
        <a href={content.pullRequest.url} target="_blank" rel="noreferrer" className="text-primary underline">
          Review on GitHub
        </a>{' '}
        <span className="font-mono text-xs text-text-meta">{`at ${content.headSha.slice(0, 7)}`}</span>
      </p>
    </section>
  )
}
