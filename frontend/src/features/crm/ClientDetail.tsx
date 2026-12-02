import { useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useProjects } from '../projects/useProjects'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { FollowUpLog, OpportunityList } from './CrmParts'
import { fieldClass, labelClass } from './crmFormat'
import { PortalAccessPanel } from './PortalAccessPanel'
import { ClientInvoices } from '../billing/ClientInvoices'
import {
  errorText,
  useAddContact,
  useClient,
  useDeleteContact,
  useLinkProject,
  useUnlinkProject,
  useUpdateClient,
  type ClientDetail,
} from './useCrm'

export function ClientDetailPage() {
  const { org, can } = useCurrentOrg()
  const { clientId = '' } = useParams()
  const client = useClient(org.id, clientId)

  if (client.isPending) return <LoadingState label="Loading client" />
  if (!client.data) return <InlineAlert title="The client didn’t load" description="Check your connection, then try again." />
  const detail = client.data

  return (
    <section>
      <Link to={`/orgs/${org.id}/crm/clients`} className="text-sm">Back to clients</Link>
      <ClientHeader key={detail.client.version} orgId={org.id} detail={detail} />
      <Contacts orgId={org.id} detail={detail} />
      <PortalAccessPanel orgId={org.id} clientId={clientId} contacts={detail.contacts} />
      <Projects orgId={org.id} detail={detail} />
      <OpportunityList orgId={org.id} owner={{ clientId }} opportunities={detail.opportunities} />
      <FollowUpLog orgId={org.id} owner={{ clientId }} followUps={detail.followUps} />
      {can('MANAGE_COMMERCIAL') && <ClientInvoices orgId={org.id} clientId={clientId} />}
    </section>
  )
}

function ClientHeader({ orgId, detail }: { orgId: string; detail: ClientDetail }) {
  const { client } = detail
  const update = useUpdateClient(orgId, client.id)
  const [name, setName] = useState(client.name)
  const [notes, setNotes] = useState(client.notes ?? '')
  const [billingAddress, setBillingAddress] = useState(client.billingAddress ?? '')
  const [taxId, setTaxId] = useState(client.taxId ?? '')
  const archived = client.status === 'ARCHIVED'
  const save = (status: typeof client.status) =>
    update.mutate({ name: name.trim(), notes, status, billingAddress: billingAddress || null, taxId: taxId || null, version: client.version })

  return (
    <div className="mt-3">
      <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold text-text-primary">
          {client.name}
          {archived && <span className="ml-2 rounded bg-surface-high px-1.5 py-0.5 text-xs font-normal">Archived</span>}
        </h2>
        <button type="button" className={quietButton} disabled={update.isPending}
          onClick={() => save(archived ? 'ACTIVE' : 'ARCHIVED')}>
          {archived ? 'Restore client' : 'Archive client'}
        </button>
      </div>
      {archived && <p className="mb-3 text-sm text-text-meta">While archived, its contacts cannot open the portal.</p>}
      <div className="grid gap-3 sm:grid-cols-2">
        <label className="flex flex-col gap-1">
          <span className={labelClass}>Name</span>
          <input className={fieldClass} maxLength={200} value={name} onChange={(e) => setName(e.target.value)} />
        </label>
        <label className="flex flex-col gap-1">
          <span className={labelClass}>Tax id (for invoices)</span>
          <input className={fieldClass} maxLength={50} value={taxId} onChange={(e) => setTaxId(e.target.value)} />
        </label>
        <label className="flex flex-col gap-1 sm:col-span-2">
          <span className={labelClass}>Billing address (for invoices)</span>
          <textarea className={fieldClass} rows={2} maxLength={1000} value={billingAddress} onChange={(e) => setBillingAddress(e.target.value)} />
        </label>
        <label className="flex flex-col gap-1 sm:col-span-2">
          <span className={labelClass}>Notes</span>
          <textarea className={fieldClass} rows={2} maxLength={10000} value={notes} onChange={(e) => setNotes(e.target.value)} />
        </label>
      </div>
      <button type="button" className={`${primaryButton} mt-3`} disabled={update.isPending || !name.trim()}
        onClick={() => save(client.status)}>
        Save client
      </button>
      {update.error && <p role="alert" className="mt-2 text-sm text-error-text">{errorText(update.error, 'The client wasn’t saved.')}</p>}
    </div>
  )
}

function Contacts({ orgId, detail }: { orgId: string; detail: ClientDetail }) {
  const add = useAddContact(orgId, detail.client.id)
  const remove = useDeleteContact(orgId)
  const [form, setForm] = useState({ name: '', email: '', phone: '', jobTitle: '' })

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!form.name.trim()) return
    add.mutate(form, { onSuccess: () => setForm({ name: '', email: '', phone: '', jobTitle: '' }) })
  }

  return (
    <section className="mt-6">
      <h3 className="mb-2 font-semibold text-text-primary">Contacts</h3>
      {detail.contacts.length > 0 && (
        <ul className="divide-y divide-border border-y border-border">
          {detail.contacts.map((c) => (
            <li key={c.id} className="flex flex-wrap items-center justify-between gap-3 py-2 text-sm">
              <span>
                <span className="text-text-primary">{c.name}</span>
                <span className="ml-2 text-text-meta">{[c.jobTitle, c.email, c.phone].filter(Boolean).join(', ')}</span>
              </span>
              <button type="button" className={quietButton} onClick={() => remove.mutate(c.id)}>Remove {c.name}</button>
            </li>
          ))}
        </ul>
      )}
      <form className="mt-3 grid gap-2 sm:grid-cols-4" onSubmit={submit}>
        {(['name', 'email', 'phone', 'jobTitle'] as const).map((field) => (
          <input key={field} className={fieldClass} aria-label={`Contact ${field === 'jobTitle' ? 'job title' : field}`}
            placeholder={{ name: 'Name', email: 'Email', phone: 'Phone', jobTitle: 'Job title' }[field]}
            value={form[field]} onChange={(e) => setForm((current) => ({ ...current, [field]: e.target.value }))} />
        ))}
        <div className="sm:col-span-4">
          <button type="submit" className={quietButton} disabled={add.isPending || !form.name.trim()}>Add contact</button>
        </div>
      </form>
      {(add.error || remove.error) && (
        <p role="alert" className="text-sm text-error-text">{errorText(add.error ?? remove.error, 'The contact wasn’t saved.')}</p>
      )}
    </section>
  )
}

function Projects({ orgId, detail }: { orgId: string; detail: ClientDetail }) {
  const projects = useProjects(orgId, 0)
  const link = useLinkProject(orgId, detail.client.id)
  const unlink = useUnlinkProject(orgId, detail.client.id)
  const [choice, setChoice] = useState('')
  const linked = new Set(detail.projects.map((p) => p.id))
  const choices = (projects.data?.items ?? []).filter((p) => !linked.has(p.id))

  return (
    <section className="mt-6">
      <h3 className="mb-2 font-semibold text-text-primary">Projects</h3>
      {detail.projects.length === 0 ? (
        <p className="text-sm text-text-meta">No projects linked yet.</p>
      ) : (
        <ul className="divide-y divide-border border-y border-border">
          {detail.projects.map((p) => (
            <li key={p.id} className="flex items-center justify-between gap-3 py-2 text-sm">
              <Link to={`/orgs/${orgId}/projects/${p.id}`}>{p.name}</Link>
              <button type="button" className={quietButton} onClick={() => unlink.mutate(p.id)}>Unlink {p.name}</button>
            </li>
          ))}
        </ul>
      )}
      <div className="mt-3 flex flex-wrap gap-2">
        <select aria-label="Project to link" className="rounded-md border border-border bg-surface-low px-2 py-1 text-sm"
          value={choice} onChange={(e) => setChoice(e.target.value)}>
          <option value="">Choose a project</option>
          {choices.map((p) => (
            <option key={p.id} value={p.id}>{p.name}</option>
          ))}
        </select>
        <button type="button" className={quietButton} disabled={!choice || link.isPending}
          onClick={() => link.mutate(choice, { onSuccess: () => setChoice('') })}>
          Link project
        </button>
      </div>
      {(link.error || unlink.error) && (
        <p role="alert" className="mt-2 text-sm text-error-text">{errorText(link.error ?? unlink.error, 'The link wasn’t saved.')}</p>
      )}
    </section>
  )
}
