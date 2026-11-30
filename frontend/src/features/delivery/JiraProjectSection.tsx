import { useState, type FormEvent } from 'react'
import { failureText } from '../agents/useAgents'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useImportJira, useLinkProjectJira, useProjectJira } from './useDelivery'

const fieldClass = 'rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary'

export function JiraProjectSection({ orgId, projectId, canManage, canEdit }: {
  orgId: string
  projectId: string
  canManage: boolean
  canEdit: boolean
}) {
  const link = useProjectJira(orgId, projectId)
  const save = useLinkProjectJira(orgId, projectId)
  const importer = useImportJira(orgId, projectId)
  const [key, setKey] = useState('')
  const [message, setMessage] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)

  async function submit(event: FormEvent) {
    event.preventDefault()
    setError(null)
    try {
      await save.mutateAsync(key.trim().toUpperCase())
    } catch (failure) {
      setError(failureText(failure, 'The Jira project wasn’t linked. Try again.'))
    }
  }

  async function runImport() {
    setError(null)
    setMessage(null)
    try {
      const result = await importer.mutateAsync()
      setMessage(`Imported ${result.created}, skipped ${result.skipped}.`)
    } catch (failure) {
      setError(failureText(failure, 'The import didn’t finish. Try again.'))
    }
  }

  const data = link.data
  return (
    <section aria-labelledby="jira-heading" className="rounded-lg border border-border bg-surface p-4">
      <h3 id="jira-heading" className="text-base font-semibold text-text-primary">Jira</h3>
      {data && !data.connected && <p className="mt-2 text-sm">Jira is not connected. The Owner connects it under Integrations.</p>}
      {data?.jiraProjectKey && (
        <div className="mt-2 text-sm">
          <p>{`Linked to Jira project ${data.jiraProjectKey}. Open tickets can come in as Backlog tasks.`}</p>
          {canEdit && (
            <button type="button" className={`${quietButton} mt-3`} disabled={importer.isPending} onClick={() => void runImport()}>
              Import from Jira
            </button>
          )}
        </div>
      )}
      {data?.connected && !data.jiraProjectKey && canManage && (
        <form className="mt-3 flex flex-wrap items-end gap-3 text-sm" noValidate onSubmit={submit}>
          <label className="flex flex-col gap-1">
            <span>Jira project key</span>
            <input className={fieldClass} value={key} onChange={(e) => setKey(e.target.value)} />
          </label>
          <button type="submit" className={primaryButton} disabled={save.isPending || !key.trim()}>Link Jira project</button>
        </form>
      )}
      {message && <p className="mt-2 text-sm">{message}</p>}
      {error && <p role="alert" className="mt-2 text-sm text-error-text">{error}</p>}
    </section>
  )
}
