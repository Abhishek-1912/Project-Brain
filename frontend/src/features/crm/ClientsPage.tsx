import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { EmptyState } from '../../components/EmptyState'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton } from '../requirements/TestModeBanner'
import { fieldClass, labelClass } from './crmFormat'
import { errorText, useClients, useCreateClient } from './useCrm'

/** Switches between the Leads and Clients pages of the CRM. */
export function CrmTabs({ orgId, current }: { orgId: string; current: 'leads' | 'clients' }) {
  const tab = (name: 'leads' | 'clients', label: string) => (
    <Link
      to={`/orgs/${orgId}/crm/${name}`}
      aria-current={current === name ? 'page' : undefined}
      className={`rounded-md px-3 py-1.5 text-sm ${current === name ? 'bg-primary-dim font-medium text-text-primary' : 'text-text-secondary'}`}
    >
      {label}
    </Link>
  )
  return (
    <div className="mb-4 flex flex-wrap items-center gap-3">
      <h2 className="mr-2 text-lg font-semibold text-text-primary">CRM</h2>
      <nav aria-label="CRM" className="flex gap-1">
        {tab('leads', 'Leads')}
        {tab('clients', 'Clients')}
      </nav>
    </div>
  )
}

export function ClientsPage() {
  const { org } = useCurrentOrg()
  const clients = useClients(org.id)
  const create = useCreateClient(org.id)
  const [name, setName] = useState('')

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!name.trim()) return
    create.mutate({ name: name.trim() }, { onSuccess: () => setName('') })
  }

  return (
    <section>
      <CrmTabs orgId={org.id} current="clients" />
      <form className="mb-4 flex flex-wrap items-end gap-2" onSubmit={submit}>
        <label className="flex flex-col gap-1">
          <span className={labelClass}>New client</span>
          <input className={fieldClass} maxLength={200} value={name} onChange={(e) => setName(e.target.value)} />
        </label>
        <button type="submit" className={primaryButton} disabled={create.isPending || !name.trim()}>
          Add client
        </button>
      </form>
      {create.error && <p role="alert" className="mb-3 text-sm text-error-text">{errorText(create.error, 'The client wasn’t added.')}</p>}
      {clients.isPending ? (
        <LoadingState label="Loading clients" />
      ) : !clients.data ? (
        <InlineAlert title="Clients didn’t load" description="Check your connection, then try again." />
      ) : clients.data.length === 0 ? (
        <EmptyState title="No clients yet" description="Add a client, or convert a lead you have won." />
      ) : (
        <ul className="divide-y divide-border border-y border-border">
          {clients.data.map((c) => (
            <li key={c.id} className="flex flex-wrap items-center justify-between gap-3 py-3 text-sm">
              <Link to={`/orgs/${org.id}/crm/clients/${c.id}`} className="font-medium">{c.name}</Link>
              <span className="text-text-meta">
                {c.projectCount} {c.projectCount === 1 ? 'project' : 'projects'}, {c.contactCount}{' '}
                {c.contactCount === 1 ? 'contact' : 'contacts'}
                {c.status === 'ARCHIVED' && <span className="ml-2 rounded bg-surface-high px-1.5 py-0.5 text-xs">Archived</span>}
              </span>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
