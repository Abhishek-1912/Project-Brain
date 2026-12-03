import { useState } from 'react'
import { ApiError } from '../../api/client'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton, quietButton } from './TestModeBanner'
import { useRegenerateStory, useSetDependencies, useStories, type Story } from './useRequirements'

/** Where a story came from. */
function originLabel(story: Story) {
  if (story.origin === 'MANUAL') return 'Written by a person'
  const traced = (story.requirementCodes?.length ?? 0) > 0 || story.sourceQuotes.some((source) => source.verified)
  return traced ? 'AI draft, traced to the document' : 'AI suggestion with no source. Check it.'
}

export function StoryExtras({
  orgId,
  documentId,
  story,
  readOnly,
  onRegenerating,
}: {
  orgId: string
  documentId: string
  story: Story
  readOnly: boolean
  onRegenerating(): void
}) {
  const { can } = useCurrentOrg()
  const stories = useStories(orgId, documentId)
  const dependencies = useSetDependencies(orgId, documentId)
  const regenerate = useRegenerateStory(orgId, documentId)
  const [picked, setPicked] = useState<string[]>(story.dependsOn ?? [])
  const [confirming, setConfirming] = useState(false)
  const others = (stories.data?.items ?? []).filter((item) => item.id !== story.id && item.status !== 'REJECTED')
  // A rejected story is not listed, so its link could never be unticked. Leave it out instead.
  const rejected = new Set((stories.data?.items ?? []).filter((item) => item.status === 'REJECTED').map((item) => item.id))
  const waitsFor = picked.filter((id) => !rejected.has(id))
  const changed = [...waitsFor].sort().join() !== [...(story.dependsOn ?? [])].sort().join()
  const codes = story.requirementCodes ?? []
  const canRegenerate =
    !readOnly && can('MANAGE_PROJECTS') && codes.length > 0 && (story.status === 'DRAFT' || story.status === 'REJECTED')
  const failure = dependencies.error ?? regenerate.error

  return (
    <section className="mt-6 space-y-3 border-t border-border pt-4 text-sm">
      <p className="text-text-meta">
        {originLabel(story)}
        {codes.length > 0 && ` · ${codes.join(', ')}`}
      </p>
      {(story.reviewFindings?.length ?? 0) > 0 && (
        <ul className="space-y-1 text-warning">
          {story.reviewFindings!.map((finding) => (
            <li key={`${finding.kind}-${finding.detail}`}>AI check: {finding.detail}</li>
          ))}
        </ul>
      )}
      {others.length > 0 && (
        <details>
          <summary className="cursor-pointer font-medium text-text-primary">Waits for ({waitsFor.length})</summary>
          <div className="mt-2 max-h-48 space-y-1 overflow-y-auto">
            {others.map((item) => (
              <label key={item.id} className="flex items-start gap-2">
                <input
                  type="checkbox"
                  className="mt-1"
                  disabled={readOnly}
                  checked={picked.includes(item.id)}
                  onChange={(event) =>
                    setPicked(event.target.checked ? [...picked, item.id] : picked.filter((id) => id !== item.id))
                  }
                />
                <span className="break-words">{item.title}</span>
              </label>
            ))}
          </div>
          {!readOnly && (
            <button
              type="button"
              className={`${quietButton} mt-2`}
              disabled={!changed || dependencies.isPending}
              onClick={() => dependencies.mutate({ storyId: story.id, storyIds: waitsFor })}
            >
              Save order
            </button>
          )}
        </details>
      )}
      {canRegenerate &&
        (confirming ? (
          <div className="flex flex-wrap items-center gap-2">
            <span>This story is replaced. Others stay.</span>
            <button
              type="button"
              className={primaryButton}
              disabled={regenerate.isPending}
              onClick={() => regenerate.mutate(story.id, { onSuccess: onRegenerating })}
            >
              Replace it
            </button>
            <button type="button" className={quietButton} onClick={() => setConfirming(false)}>
              Cancel
            </button>
          </div>
        ) : (
          <button type="button" className={quietButton} onClick={() => setConfirming(true)}>
            Regenerate this story
          </button>
        ))}
      {failure && (
        <p role="alert" className="text-error-text">
          {failure instanceof ApiError ? failure.message : 'That didn’t finish. Try again.'}
        </p>
      )}
    </section>
  )
}
