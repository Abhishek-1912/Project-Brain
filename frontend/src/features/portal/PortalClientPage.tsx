import { Link, useParams } from 'react-router-dom'
import { EmptyState } from '../../components/EmptyState'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { usePortalClients, usePortalProjects, type PortalProject } from './usePortal'

export function PortalClientPage() {
  const { clientId = '' } = useParams()
  const clients = usePortalClients()
  const projects = usePortalProjects(clientId)
  const client = clients.data?.find((c) => c.clientId === clientId)

  return (
    <section>
      <h1 className="text-2xl font-semibold text-text-primary">{client?.clientName ?? 'Your projects'}</h1>
      {client && <p className="mt-1 text-sm text-text-meta">With {client.organizationName}</p>}
      <p className="mt-2 text-sm"><Link to={`/portal/clients/${clientId}/invoices`}>All invoices</Link></p>
      <div className="mt-6">
        {projects.isPending ? (
          <LoadingState label="Loading projects" />
        ) : !projects.data ? (
          <InlineAlert title="Projects didn’t load" description="You may not have access to this client any more." />
        ) : projects.data.length === 0 ? (
          <EmptyState title="No projects yet" description="Projects the team links to you will appear here." />
        ) : (
          <ul className="flex flex-col gap-3">
            {projects.data.map((p) => (
              <li key={p.projectId} className="rounded-lg border border-border bg-surface p-4">
                <Link to={`/portal/clients/${clientId}/projects/${p.projectId}`} className="font-medium">
                  {p.name}
                </Link>
                <Progress project={p} />
              </li>
            ))}
          </ul>
        )}
      </div>
    </section>
  )
}

/** Stories done out of stories in scope. */
export function Progress({ project }: { project: PortalProject }) {
  const percent = project.storiesTotal === 0 ? 0 : Math.round((project.storiesDone / project.storiesTotal) * 100)
  return (
    <div className="mt-2">
      <div role="progressbar" aria-label={`${project.name} progress`} aria-valuemin={0} aria-valuemax={project.storiesTotal}
        aria-valuenow={project.storiesDone} className="h-2 w-full overflow-hidden rounded-full bg-surface-high">
        <div className="h-full bg-primary" style={{ width: `${percent}%` }} />
      </div>
      <p className="mt-1 text-xs text-text-meta">
        {project.storiesTotal === 0
          ? 'No stories in scope yet.'
          : `${project.storiesDone} of ${project.storiesTotal} stories done`}
      </p>
    </div>
  )
}
