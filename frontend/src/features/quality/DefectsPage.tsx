import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { EmptyState } from '../../components/EmptyState'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useProject } from '../projects/useProjects'
import { TaskPanel } from '../tasks/TaskPanel'
import { STATUS_LABELS, useMembers, type Task } from '../tasks/useTasks'
import { SEVERITIES, SEVERITY_LABELS, useDefects, type Severity } from './useDefects'
import { useReleases } from './useReleases'

const primaryButton =
  'rounded-md bg-primary px-3 py-2 text-sm font-medium text-on-primary hover:bg-primary-hover disabled:cursor-not-allowed disabled:bg-surface-bright disabled:text-text-disabled'
const quietButton =
  'rounded px-2 py-1 text-sm text-text-secondary hover:bg-surface-bright hover:text-text-primary disabled:text-text-disabled'
const selectClass = 'rounded-md border border-border bg-surface-low px-2 py-1.5 text-sm text-text-primary'

type State = 'open' | 'closed' | 'all'
const OPEN_VALUE: Record<State, boolean | undefined> = { open: true, closed: false, all: undefined }

export function DefectsPage() {
  const { org } = useCurrentOrg()
  const { projectId = '' } = useParams()
  return <ProjectDefects key={`${org.id}:${projectId}`} projectId={projectId} />
}

function ProjectDefects({ projectId }: { projectId: string }) {
  const { org, can } = useCurrentOrg()
  const [state, setState] = useState<State>('open')
  const [severity, setSeverity] = useState<Severity | ''>('')
  const [page, setPage] = useState(0)
  const [panel, setPanel] = useState<{ task?: Task } | null>(null)
  const project = useProject(org.id, projectId)
  const members = useMembers(org.id)
  const releases = useReleases(org.id, projectId)
  const defects = useDefects(org.id, projectId, {
    open: OPEN_VALUE[state],
    severity: severity || undefined,
    page,
  })
  const writable = can('EDIT_TASKS') && project.data?.status === 'ACTIVE'
  const releaseName = new Map(releases.data?.map((release) => [release.id, release.name]))
  const data = defects.data

  let content
  if (defects.isPending) {
    content = <LoadingState label="Loading defects" />
  } else if (!data) {
    content = (
      <InlineAlert title="Defects didn’t load" description="Check your connection, then try again.">
        <button type="button" className={primaryButton} onClick={() => void defects.refetch()}>Try again</button>
      </InlineAlert>
    )
  } else if (data.items.length === 0) {
    content = (
      <EmptyState
        title={state === 'open' && !severity ? 'No open defects' : 'No matching defects'}
        description="Defects reported on this project appear here."
      />
    )
  } else {
    content = (
      <>
        <div className="overflow-x-auto rounded-lg border border-border bg-surface">
          <table className="w-full text-left text-sm">
            <thead className="border-b border-border text-xs text-text-meta">
              <tr>
                <th scope="col" className="px-4 py-2.5 font-medium">Defect</th>
                <th scope="col" className="px-4 py-2.5 font-medium">Severity</th>
                <th scope="col" className="px-4 py-2.5 font-medium">Status</th>
                <th scope="col" className="hidden px-4 py-2.5 font-medium sm:table-cell">Found in</th>
              </tr>
            </thead>
            <tbody>
              {data.items.map((task) => (
                <tr key={task.id} className="border-b border-hairline last:border-b-0">
                  <td className="max-w-md px-4 py-3">
                    <button type="button"
                      className="text-left font-medium break-words text-text-primary hover:underline"
                      onClick={() => setPanel({ task })}>
                      {task.title}
                    </button>
                  </td>
                  <td className="px-4 py-3 whitespace-nowrap">{task.severity && SEVERITY_LABELS[task.severity]}</td>
                  <td className="px-4 py-3 whitespace-nowrap">{STATUS_LABELS[task.status]}</td>
                  <td className="hidden px-4 py-3 sm:table-cell">
                    {task.foundInReleaseId ? (releaseName.get(task.foundInReleaseId) ?? 'A release') : '—'}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {data.totalItems > data.size && (
          <nav aria-label="Defect pages" className="mt-4 flex items-center justify-between text-sm">
            <button type="button" className={quietButton} disabled={page === 0}
              onClick={() => setPage((current) => current - 1)}>Previous page</button>
            <span className="font-mono text-xs text-text-meta">
              Page {data.page + 1} of {Math.ceil(data.totalItems / data.size)}
            </span>
            <button type="button" className={quietButton} disabled={(data.page + 1) * data.size >= data.totalItems}
              onClick={() => setPage((current) => current + 1)}>Next page</button>
          </nav>
        )}
      </>
    )
  }

  return (
    <section>
      <Link to={`/orgs/${org.id}/projects/${projectId}`} className="text-sm">Back to tasks</Link>
      <div className="mt-3 mb-4 flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold text-text-primary">Defects</h2>
        {writable && (
          <button type="button" className={primaryButton} onClick={() => setPanel({})}>New defect</button>
        )}
      </div>
      <div className="mb-4 flex flex-wrap gap-4 text-sm">
        <label className="flex items-center gap-2">
          State
          <select className={selectClass} value={state}
            onChange={(event) => {
              setState(event.target.value as State)
              setPage(0)
            }}>
            <option value="open">Open</option>
            <option value="closed">Closed</option>
            <option value="all">All</option>
          </select>
        </label>
        <label className="flex items-center gap-2">
          Severity
          <select className={selectClass} value={severity}
            onChange={(event) => {
              setSeverity(event.target.value as Severity | '')
              setPage(0)
            }}>
            <option value="">Any</option>
            {SEVERITIES.map((item) => (
              <option key={item} value={item}>{SEVERITY_LABELS[item]}</option>
            ))}
          </select>
        </label>
      </div>
      {content}
      {panel && (
        <TaskPanel
          key={panel.task?.id ?? 'new'}
          orgId={org.id}
          projectId={projectId}
          task={panel.task}
          createType="DEFECT"
          members={members.data}
          readOnly={Boolean(panel.task) && !writable}
          onClose={() => setPanel(null)}
        />
      )}
    </section>
  )
}
