import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ApiError } from '../../api/client'
import { EmptyState } from '../../components/EmptyState'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useProject } from '../projects/useProjects'
import { useCreateRelease, useReleases } from './useReleases'

const primaryButton =
  'rounded-md bg-primary px-3 py-2 text-sm font-medium text-on-primary hover:bg-primary-hover disabled:opacity-60'
const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' })

export function ReleasesPage() {
  const { org, can } = useCurrentOrg()
  const { projectId = '' } = useParams()
  const navigate = useNavigate()
  const project = useProject(org.id, projectId)
  const releases = useReleases(org.id, projectId)
  const create = useCreateRelease(org.id, projectId)
  const [name, setName] = useState('')
  const [error, setError] = useState<string | null>(null)
  const manager = can('MANAGE_PROJECTS') && project.data?.status === 'ACTIVE'
  const base = `/orgs/${org.id}/projects/${projectId}`

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!name.trim()) {
      setError('Enter a release name.')
      return
    }
    setError(null)
    try {
      const release = await create.mutateAsync(name.trim())
      navigate(`${base}/releases/${release.id}`)
    } catch (caught) {
      setError(
        caught instanceof ApiError && caught.problem.detail
          ? caught.problem.detail
          : 'The release wasn’t created. Check your connection and try again.',
      )
    }
  }

  let content
  if (releases.isPending) {
    content = <LoadingState label="Loading releases" />
  } else if (!releases.data) {
    content = (
      <InlineAlert title="Releases didn’t load" description="Check your connection, then try again.">
        <button type="button" className={primaryButton} onClick={() => void releases.refetch()}>Try again</button>
      </InlineAlert>
    )
  } else if (releases.data.length === 0) {
    content = <EmptyState title="No releases yet" description="A release groups finished work for sign-off." />
  } else {
    content = (
      <div className="overflow-x-auto rounded-lg border border-border bg-surface">
        <table className="w-full text-left text-sm">
          <thead className="border-b border-border text-xs text-text-meta">
            <tr>
              <th scope="col" className="px-4 py-2.5 font-medium">Release</th>
              <th scope="col" className="px-4 py-2.5 font-medium">Status</th>
              <th scope="col" className="px-4 py-2.5 font-medium">Items</th>
              <th scope="col" className="hidden px-4 py-2.5 font-medium sm:table-cell">Signed off</th>
            </tr>
          </thead>
          <tbody>
            {releases.data.map((release) => (
              <tr key={release.id} className="border-b border-hairline last:border-b-0">
                <td className="max-w-md px-4 py-3 break-words">
                  <Link to={`${base}/releases/${release.id}`}>{release.name}</Link>
                </td>
                <td className="px-4 py-3 whitespace-nowrap">
                  {release.status === 'SIGNED_OFF' ? 'Signed off' : 'Draft'}
                  {release.githubError && <span className="block text-xs text-warning">GitHub needs a retry</span>}
                </td>
                <td className="px-4 py-3">{release.itemCount}</td>
                <td className="hidden px-4 py-3 font-mono text-xs whitespace-nowrap text-text-meta sm:table-cell">
                  {release.signedOffAt ? dateFormat.format(new Date(release.signedOffAt)) : '—'}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    )
  }

  return (
    <section>
      <Link to={base} className="text-sm">Back to tasks</Link>
      <h2 className="mt-3 mb-4 text-lg font-semibold text-text-primary">Releases</h2>
      {manager && (
        <form className="mb-4 flex flex-wrap items-end gap-3" onSubmit={submit}>
          <label className="flex flex-col gap-1.5 text-sm font-medium text-text-primary">
            New release name
            <input
              className="rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary"
              maxLength={80}
              placeholder="v1.0"
              value={name}
              onChange={(event) => setName(event.target.value)}
            />
          </label>
          <button type="submit" className={primaryButton} disabled={create.isPending}>Create release</button>
          {error && <p role="alert" className="w-full text-sm text-error-text">{error}</p>}
        </form>
      )}
      {content}
    </section>
  )
}
