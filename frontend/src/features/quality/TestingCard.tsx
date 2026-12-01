import { useId, useState } from 'react'
import { ApiError } from '../../api/client'
import { isActive, useTaskRuns } from '../agentRuns/useAgentRuns'
import { usePullRequest } from '../delivery/useDelivery'
import { useCurrentOrg } from '../organizations/useOrganizations'
import type { Task } from '../tasks/useTasks'
import { TestCaseList } from './TestCaseList'
import { useTestingActions, useTestRounds, type TestRound } from './useTesting'

const primaryButton =
  'rounded-md bg-primary px-3 py-2 text-sm font-medium text-on-primary hover:bg-primary-hover disabled:opacity-60'
const quietButton =
  'rounded-md border border-border px-3 py-2 text-sm text-text-secondary hover:text-text-primary disabled:opacity-60'
const failButton =
  'rounded-md border border-error px-3 py-2 text-sm text-error-text hover:bg-error-tint disabled:opacity-60'

const ROUND_STATUS: Record<TestRound['status'], string> = {
  OPEN: 'Open',
  PASSED: 'Passed',
  FAILED: 'Failed',
  CANCELLED: 'Cancelled',
}

/** Why Pass is not available yet, or null when it is. */
function passBlocker(round: TestRound, note: string) {
  if (round.cases.some((item) => item.result === 'PENDING')) return 'Mark every test case before passing.'
  if (round.cases.some((item) => item.result === 'FAIL')) {
    return 'A test case failed. Mark it again before passing.'
  }
  if ((round.testsFailed ?? 0) > 0 && !note) return 'Failing automated tests need a note.'
  return null
}

function RoundResults({ round, pullRequestUrl }: { round: TestRound; pullRequestUrl?: string }) {
  const sha = round.testedSha?.slice(0, 7)
  return (
    <>
      {sha && (
        <p className="mt-1">
          Commit{' '}
          {pullRequestUrl ? (
            <a className="font-mono underline" target="_blank" rel="noreferrer"
              href={pullRequestUrl.replace(/\/pull\/\d+$/, `/commit/${round.testedSha}`)}>
              {sha}
            </a>
          ) : (
            <span className="font-mono">{sha}</span>
          )}
        </p>
      )}
      {round.testsPassed != null && (
        <p className="mt-1">
          Automated tests: {round.testsPassed} passed, {round.testsFailed ?? 0} failed, {round.testsSkipped ?? 0}{' '}
          skipped
          {round.lintPassed != null && (round.lintPassed ? '. Lint passed.' : '. Lint failed.')}
        </p>
      )}
      {round.outputTail && (
        <details className="mt-1">
          <summary>Test output</summary>
          <pre className="mt-1 max-h-48 overflow-auto font-mono text-xs whitespace-pre-wrap">{round.outputTail}</pre>
        </details>
      )}
      {round.note && <p className="mt-1 break-words whitespace-pre-wrap">{round.note}</p>}
    </>
  )
}

interface TestingCardProps {
  orgId: string
  task: Task
  readOnly: boolean
  /** Called after a sign-off, because the task's status changed. */
  onTaskChanged?(): void
}

export function TestingCard({ orgId, task, readOnly, onTaskChanged }: TestingCardProps) {
  const { can } = useCurrentOrg()
  const noteId = useId()
  const runs = useTaskRuns(orgId, task.id)
  const working = isActive(runs.data?.[0])
  const query = useTestRounds(orgId, task.id, task.version, working)
  const pullRequest = usePullRequest(orgId, task.id, false)
  const actions = useTestingActions(orgId, task.id)
  const [note, setNote] = useState('')
  const [error, setError] = useState<string | null>(null)

  const inTesting = task.status === 'IN_TESTING'
  const all = query.data?.rounds ?? []
  if (query.isError && inTesting) {
    return <p className="mt-6 border-t border-border pt-5 text-sm text-text-meta">Testing didn’t load.</p>
  }
  if (all.length === 0) return null

  const current = inTesting ? all.find((round) => round.status === 'OPEN') : undefined
  const shown = current ?? all[0]
  const earlier = all.filter((round) => round.id !== shown.id)
  const editable = Boolean(current) && !readOnly && can('EDIT_TASKS')
  const signer = editable && Boolean(query.data?.canSignOff) && !working
  const blocker = passBlocker(shown, note.trim())
  const canFail = shown.cases.some((item) => item.result === 'FAIL') || Boolean(note.trim())
  const openPullRequest = pullRequest.data?.state === 'OPEN' ? pullRequest.data : undefined

  function failed(caught: unknown) {
    setError(
      caught instanceof ApiError && caught.problem.detail
        ? caught.problem.detail
        : 'That didn’t finish. Check your connection and try again.',
    )
  }

  async function signOff(outcome: 'PASSED' | 'FAILED') {
    setError(null)
    try {
      await actions.signOff.mutateAsync({
        outcome,
        note: note.trim() || null,
        // The commit the tester was shown; the server refuses it if the pull request has moved on.
        headSha: openPullRequest ? (shown.testedSha ?? openPullRequest.headSha) : undefined,
        version: shown.version,
      })
      setNote('')
      onTaskChanged?.()
    } catch (caught) {
      failed(caught)
    }
  }

  return (
    <section aria-label="Testing" className="mt-6 border-t border-border pt-5 text-sm">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-base font-semibold text-text-primary">Testing</h3>
        <span className="rounded bg-primary-dim px-2 py-0.5 text-xs text-text-primary">
          {ROUND_STATUS[shown.status]}
        </span>
      </div>
      <p className="mt-2 font-medium text-text-primary">Round {shown.number}</p>
      <RoundResults round={shown} pullRequestUrl={pullRequest.data?.url} />
      <TestCaseList
        key={shown.id}
        cases={shown.cases}
        actions={actions}
        editable={editable}
        signer={signer}
        onError={failed}
      />

      {editable && (
        <button
          type="button"
          className={`${quietButton} mt-3`}
          disabled={working || actions.runQaAgent.isPending}
          onClick={() => {
            setError(null)
            actions.runQaAgent.mutate(undefined, { onError: failed })
          }}
        >
          Run QA agent
        </button>
      )}
      {editable && working && <p className="mt-1 text-text-meta">An agent is working on this task.</p>}

      {signer && (
        <div className="mt-3 flex flex-col gap-2">
          <label className="font-medium text-text-primary" htmlFor={noteId}>Testing note</label>
          <textarea
            id={noteId}
            maxLength={4000}
            className="min-h-16 w-full resize-y rounded-md border border-border bg-surface-low px-3 py-2 text-text-primary"
            value={note}
            onChange={(event) => setNote(event.target.value)}
          />
          {blocker && <p className="text-text-meta">{blocker}</p>}
          <div className="flex justify-end gap-2">
            <button type="button" className={failButton} disabled={!canFail || actions.signOff.isPending}
              onClick={() => void signOff('FAILED')}>
              Fail testing
            </button>
            <button type="button" className={primaryButton} disabled={Boolean(blocker) || actions.signOff.isPending}
              onClick={() => void signOff('PASSED')}>
              Pass testing
            </button>
          </div>
        </div>
      )}
      {error && (
        <p role="alert" className="mt-3 rounded-md bg-error-tint p-3 text-error-text">{error}</p>
      )}

      {earlier.length > 0 && (
        <div className="mt-4 flex flex-col gap-1">
          {earlier.map((round) => (
            <details key={round.id}>
              <summary>
                Round {round.number}: {ROUND_STATUS[round.status]}
              </summary>
              <div className="mt-1 pl-3">
                <RoundResults round={round} pullRequestUrl={pullRequest.data?.url} />
                <TestCaseList cases={round.cases} editable={false} signer={false} onError={failed} />
              </div>
            </details>
          ))}
        </div>
      )}
    </section>
  )
}
