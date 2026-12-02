import { ApiError } from '../../api/client'
import { quietButton } from './TestModeBanner'
import { useRepairRequirement, type RequirementRepair } from './useInventory'

const ACTIONS: Record<RequirementRepair['kind'], string> = {
  USE_LINE: 'Use the suggested line',
  RESTORE_WORDING: 'Restore the earlier wording',
  SUPERSEDE: 'Mark as superseded',
  CONFIRM_SOURCE: 'The source is right',
}

export function SourceRepairs({
  orgId,
  documentId,
  repairs,
  canEdit,
  busy,
}: {
  orgId: string
  documentId: string
  repairs: RequirementRepair[]
  canEdit: boolean
  busy: boolean
}) {
  const repair = useRepairRequirement(orgId, documentId)

  function apply({ itemId, version }: RequirementRepair, kind: RequirementRepair['kind']) {
    repair.mutate({ itemId, version, kind })
  }

  function button(proposal: RequirementRepair, kind: RequirementRepair['kind']) {
    return (
      <button
        type="button"
        className={quietButton}
        disabled={busy || repair.isPending}
        aria-label={`${ACTIONS[kind]}: ${proposal.code}`}
        onClick={() => apply(proposal, kind)}
      >
        {ACTIONS[kind]}
      </button>
    )
  }

  return (
    <details open className="mb-3 rounded-lg border border-border bg-surface px-4 py-3">
      <summary className="cursor-pointer text-sm font-medium text-text-primary">
        Repairs to confirm ({repairs.length})
      </summary>
      <p className="mt-2 text-sm text-text-meta">
        Nothing changes until you confirm. Every requirement is kept and its earlier wording is saved.
      </p>
      {repair.error && (
        <p role="alert" className="mt-2 text-sm text-error-text">
          {repair.error instanceof ApiError ? repair.error.message : 'The repair wasn’t saved. Try again.'}
        </p>
      )}
      <ul className="mt-2 divide-y divide-hairline text-sm">
        {repairs.map((proposal) => (
          <li key={`${proposal.itemId}-${proposal.kind}`} className="flex flex-wrap items-center justify-between gap-2 py-2">
            <span className="max-w-prose break-words">{proposal.message}</span>
            {canEdit && (
              <span className="flex flex-wrap gap-2">
                {button(proposal, proposal.kind)}
                {(proposal.kind === 'USE_LINE' || proposal.kind === 'RESTORE_WORDING') &&
                  button(proposal, 'CONFIRM_SOURCE')}
              </span>
            )}
          </li>
        ))}
      </ul>
    </details>
  )
}
