import { useState, type FormEvent } from 'react'
import { failureText } from '../agents/useAgents'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useLinkRepository, useRecheckRepository, useRepository, useUnlinkRepository } from './useDelivery'

const fieldClass = 'w-full rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary'

export function RepositorySection({ orgId, projectId, canManage }: { orgId: string; projectId: string; canManage: boolean }) {
  const repository = useRepository(orgId, projectId)
  const link = useLinkRepository(orgId, projectId)
  const recheck = useRecheckRepository(orgId, projectId)
  const unlink = useUnlinkRepository(orgId, projectId)
  const [owner, setOwner] = useState('')
  const [name, setName] = useState('')
  const [installationId, setInstallationId] = useState('')
  const [error, setError] = useState<string | null>(null)

  async function act(work: () => Promise<unknown>, fallback: string) {
    setError(null)
    try {
      await work()
    } catch (failure) {
      setError(failureText(failure, fallback))
    }
  }

  function submit(event: FormEvent) {
    event.preventDefault()
    const id = Number(installationId)
    if (!owner.trim() || !name.trim() || !Number.isInteger(id) || id < 1) {
      setError('Enter the repository owner, its name and the app installation id.')
      return
    }
    void act(() => link.mutateAsync({ owner: owner.trim(), name: name.trim(), installationId: id }),
      'The repository wasn’t linked. Try again.')
  }

  const data = repository.data
  return (
    <section aria-labelledby="repository-heading" className="rounded-lg border border-border bg-surface p-4">
      <h3 id="repository-heading" className="text-base font-semibold text-text-primary">GitHub repository</h3>
      {repository.isPending && <p className="mt-2 text-sm text-text-meta">Loading…</p>}
      {data && !data.configured && <p className="mt-2 text-sm">GitHub is not set up on this server.</p>}
      {data?.linked && (
        <div className="mt-2 text-sm">
          <p className="font-medium text-text-primary">{`${data.owner}/${data.name}`}</p>
          <p className="text-text-meta">{`Default branch: ${data.defaultBranch}`}</p>
          <p className="mt-1">Coding agents open a pull request here for each task. A person merges it on GitHub.</p>
          {canManage && (
            <div className="mt-3 flex gap-3">
              <button type="button" className={quietButton} disabled={recheck.isPending}
                onClick={() => void act(() => recheck.mutateAsync(undefined), 'GitHub could not be checked. Try again.')}>
                Re-check
              </button>
              <button type="button" className={quietButton} disabled={unlink.isPending}
                onClick={() => {
                  if (window.confirm('Unlink this repository? Pull requests already opened stay on GitHub.')) {
                    void act(() => unlink.mutateAsync(undefined), 'The repository wasn’t unlinked. Try again.')
                  }
                }}>
                Unlink
              </button>
            </div>
          )}
        </div>
      )}
      {data && data.configured && !data.linked && (
        <div className="mt-2 text-sm">
          <p>No repository is linked. Coding agents need one to open pull requests.</p>
          {canManage && (
            <>
              {data.installUrl && (
                <p className="mt-2">
                  <a href={data.installUrl} target="_blank" rel="noreferrer" className="text-primary underline">
                    Install the Project Brain GitHub app
                  </a>{' '}
                  on the client’s private repository, then enter it here.
                </p>
              )}
              <form className="mt-3 grid gap-3 sm:grid-cols-3" noValidate onSubmit={submit}>
                <label className="flex flex-col gap-1">
                  <span>Repository owner</span>
                  <input className={fieldClass} value={owner} onChange={(e) => setOwner(e.target.value)} />
                </label>
                <label className="flex flex-col gap-1">
                  <span>Repository name</span>
                  <input className={fieldClass} value={name} onChange={(e) => setName(e.target.value)} />
                </label>
                <label className="flex flex-col gap-1">
                  <span>Installation id</span>
                  <input className={fieldClass} inputMode="numeric" value={installationId}
                    onChange={(e) => setInstallationId(e.target.value)} />
                </label>
                <div className="sm:col-span-3">
                  <button type="submit" className={primaryButton} disabled={link.isPending}>Link repository</button>
                </div>
              </form>
            </>
          )}
        </div>
      )}
      {error && <p role="alert" className="mt-2 text-sm text-error-text">{error}</p>}
    </section>
  )
}
