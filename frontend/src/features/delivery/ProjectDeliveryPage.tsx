import { Link, useParams } from 'react-router-dom'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { JiraProjectSection } from './JiraProjectSection'
import { RepositorySection } from './RepositorySection'

/** Where a project's code lives and which Jira project it follows. */
export function ProjectDeliveryPage() {
  const { orgId = '', projectId = '' } = useParams()
  const { can } = useCurrentOrg()
  return (
    <section>
      <Link to={`/orgs/${orgId}/projects/${projectId}`} className="text-sm">Back to tasks</Link>
      <h2 className="mt-3 mb-4 text-lg font-semibold text-text-primary">Code and Jira</h2>
      <div className="flex flex-col gap-4">
        <RepositorySection orgId={orgId} projectId={projectId} canManage={can('MANAGE_PROJECTS')} />
        <JiraProjectSection orgId={orgId} projectId={projectId} canManage={can('MANAGE_PROJECTS')}
          canEdit={can('EDIT_TASKS')} />
      </div>
    </section>
  )
}
