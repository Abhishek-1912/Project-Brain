import { useState, type FormEvent } from 'react'
import { useParams } from 'react-router-dom'
import { failureText } from '../agents/useAgents'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton } from '../requirements/TestModeBanner'
import { useConnectJira, useJiraConnection, useWorkerRunner } from './useDelivery'

const fieldClass = 'w-full rounded-md border border-border bg-surface-low px-3 py-2 text-sm text-text-primary'

const RUNNERS: Record<string, string> = {
  docker: 'Coding agents run in local Docker containers.',
  'github-actions': 'Coding agents run in GitHub Actions in your workers repository.',
}

/** Organization-wide connections: Jira, and where coding agents run. Owners and Admins only. */
export function IntegrationsPage() {
  const { orgId = '' } = useParams()
  const { can } = useCurrentOrg()
  const connection = useJiraConnection(orgId)
  const runner = useWorkerRunner(orgId)
  const connect = useConnectJira(orgId)
  const [siteUrl, setSiteUrl] = useState('')
  const [accountEmail, setAccountEmail] = useState('')
  const [apiToken, setApiToken] = useState('')
  const [error, setError] = useState<string | null>(null)

  async function submit(event: FormEvent) {
    event.preventDefault()
    setError(null)
    try {
      await connect.mutateAsync({ siteUrl: siteUrl.trim(), accountEmail: accountEmail.trim(), apiToken })
      setApiToken('')
    } catch (failure) {
      setError(failureText(failure, 'Jira wasn’t connected. Try again.'))
    }
  }

  const jira = connection.data
  return (
    <section className="flex flex-col gap-6">
      <h2 className="text-lg font-semibold text-text-primary">Integrations</h2>
      <section aria-labelledby="jira-connection" className="rounded-lg border border-border bg-surface p-4 text-sm">
        <h3 id="jira-connection" className="text-base font-semibold text-text-primary">Jira</h3>
        {jira?.connected ? (
          <p className="mt-2">{`Connected to ${jira.siteUrl} as ${jira.accountEmail}.`}</p>
        ) : (
          jira && <p className="mt-2">{jira.configured ? 'Jira is not connected.' : 'Jira is not set up on this server.'}</p>
        )}
        {can('EDIT_ORGANIZATION') && jira?.configured && (
          <form className="mt-3 grid max-w-md gap-3" noValidate onSubmit={submit}>
            <p className="text-text-meta">Use a Jira account made for Project Brain. The token is stored encrypted and never shown again.</p>
            <label className="flex flex-col gap-1">
              <span>Jira site</span>
              <input className={fieldClass} placeholder="https://yourcompany.atlassian.net" value={siteUrl}
                onChange={(e) => setSiteUrl(e.target.value)} />
            </label>
            <label className="flex flex-col gap-1">
              <span>Account email</span>
              <input className={fieldClass} type="email" value={accountEmail} onChange={(e) => setAccountEmail(e.target.value)} />
            </label>
            <label className="flex flex-col gap-1">
              <span>API token</span>
              <input className={fieldClass} type="password" autoComplete="off" value={apiToken}
                onChange={(e) => setApiToken(e.target.value)} />
            </label>
            <div>
              <button type="submit" className={primaryButton} disabled={connect.isPending}>Connect Jira</button>
            </div>
          </form>
        )}
        {error && <p role="alert" className="mt-2 text-error-text">{error}</p>}
      </section>
      <section aria-labelledby="worker-runner" className="rounded-lg border border-border bg-surface p-4 text-sm">
        <h3 id="worker-runner" className="text-base font-semibold text-text-primary">Coding workers</h3>
        {runner.data && (
          <>
            <p className="mt-2">{RUNNERS[runner.data.runner ?? 'docker']}</p>
            {!runner.data.configured && <p className="mt-1 text-error-text">The worker runner is not fully set up.</p>}
            {!runner.data.githubConfigured && <p className="mt-1 text-error-text">GitHub is not set up on this server.</p>}
          </>
        )}
      </section>
    </section>
  )
}
