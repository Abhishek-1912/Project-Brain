import { useStoryHistory } from './useRequirements'

export function StoryHistory({ orgId, documentId }: { orgId: string; documentId: string }) {
  const history = useStoryHistory(orgId, documentId)
  const entries = Array.isArray(history.data) ? history.data : []
  if (entries.length === 0) return null
  return (
    <details className="mt-3 rounded-lg border border-border bg-surface px-4 py-3 text-sm">
      <summary className="cursor-pointer font-medium text-text-primary">Generation history ({entries.length})</summary>
      <ul className="mt-2 space-y-3">
        {entries.map((entry) => (
          <li key={entry.runId} className="break-words">
            <p>
              {new Date(entry.createdAt).toLocaleString()}: {entry.changes.added.length} added,{' '}
              {entry.changes.removed.length} replaced, {entry.changes.kept} kept
            </p>
            {entry.changes.removed.map((story) => (
              <p key={story.id} className="text-text-meta">
                Replaced: {story.title}. {story.iWant}
              </p>
            ))}
          </li>
        ))}
      </ul>
    </details>
  )
}
