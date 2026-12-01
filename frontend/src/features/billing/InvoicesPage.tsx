import { useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { LoadingState } from '../../components/LoadingState'
import { LineEditor } from '../commercial/LineEditor'
import { emptyLine, formatMoney, STATUS_LABELS, toLineInputs, type LineDraft } from '../commercial/moneyFormat'
import { fieldClass, formatDate, labelClass } from '../crm/crmFormat'
import { errorText, useClients } from '../crm/useCrm'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useProjects } from '../projects/useProjects'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useCreateInvoice, useInvoices, type InvoiceStatus } from './useBilling'

/** All invoices, with filters and Overdue and Overpaid badges. Owner and Admin. */
export function InvoicesPage() {
  const { org } = useCurrentOrg()
  const [status, setStatus] = useState<InvoiceStatus | ''>('')
  const [overdue, setOverdue] = useState(false)
  const [creating, setCreating] = useState(false)
  const invoices = useInvoices(org.id, { ...(status ? { status } : {}), ...(overdue ? { overdue: true } : {}) })
  const clients = useClients(org.id)
  const clientName = (id: string) => (clients.data ?? []).find((c) => c.id === id)?.name ?? ''

  return (
    <section className="text-sm">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-xl font-semibold text-text-primary">Invoices</h2>
        <span className="flex gap-2">
          <Link className={quietButton} to={`/orgs/${org.id}/billing/settings`}>Billing settings</Link>
          {!creating && <button type="button" className={primaryButton} onClick={() => setCreating(true)}>New invoice</button>}
        </span>
      </div>
      {creating && <NewInvoiceForm orgId={org.id} onCancel={() => setCreating(false)} />}
      <div className="mt-4 flex flex-wrap items-center gap-4">
        <label className="flex items-center gap-2">
          Status
          <select className="rounded-md border border-border bg-surface-low px-2 py-1" value={status}
            onChange={(e) => setStatus(e.target.value as InvoiceStatus | '')}>
            <option value="">All</option>
            {(['DRAFT', 'SENT', 'PARTLY_PAID', 'PAID', 'CANCELLED'] as const).map((s) => (
              <option key={s} value={s}>{STATUS_LABELS[s]}</option>
            ))}
          </select>
        </label>
        <label className="flex items-center gap-2">
          <input type="checkbox" checked={overdue} onChange={(e) => setOverdue(e.target.checked)} />
          Overdue only
        </label>
      </div>
      {invoices.isPending ? (
        <LoadingState label="Loading invoices" />
      ) : (invoices.data ?? []).length === 0 ? (
        <p className="mt-4 text-text-meta">No invoices yet.</p>
      ) : (
        <ul aria-label="Invoices" className="mt-4 divide-y divide-border border-y border-border">
          {invoices.data!.map((i) => (
            <li key={i.id} className="flex flex-wrap items-center justify-between gap-2 py-2">
              <span>
                <Link to={`/orgs/${org.id}/billing/invoices/${i.id}`} className="font-medium">{i.number ?? 'Draft'}</Link>
                <span className="ml-2">{clientName(i.clientId)}</span>
                <span className="ml-2 rounded bg-surface px-1.5 text-xs">{STATUS_LABELS[i.status]}</span>
                {i.overdue && <span className="ml-2 rounded bg-warning-tint px-1.5 text-xs">Overdue</span>}
                {i.overpaid && <span className="ml-2 rounded bg-warning-tint px-1.5 text-xs">Overpaid</span>}
              </span>
              <span className="text-text-meta">
                {formatMoney(i.total, i.currency)}
                {i.dueDate && i.status !== 'DRAFT' && `, due ${formatDate(i.dueDate)}`}
              </span>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}

function NewInvoiceForm({ orgId, onCancel }: { orgId: string; onCancel: () => void }) {
  const create = useCreateInvoice(orgId)
  const projects = useProjects(orgId, 0)
  const navigate = useNavigate()
  const [projectId, setProjectId] = useState('')
  const [dueDate, setDueDate] = useState('')
  const [taxLabel, setTaxLabel] = useState('')
  const [taxPercent, setTaxPercent] = useState('')
  const [lines, setLines] = useState<LineDraft[]>([{ ...emptyLine }])
  const projectList = projects.data?.items ?? []

  function submit(event: FormEvent) {
    event.preventDefault()
    create.mutate(
      { projectId, currency: 'INR', dueDate: dueDate || null, taxLabel: taxLabel || null, taxPercent: taxPercent || null, lines: toLineInputs(lines) },
      { onSuccess: (invoice) => navigate(`/orgs/${orgId}/billing/invoices/${invoice.id}`) },
    )
  }

  return (
    <form aria-label="New invoice" className="mt-4 flex flex-col gap-3 rounded-md border border-border p-3" onSubmit={submit}>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Project</span>
        <select className={fieldClass} value={projectId} onChange={(e) => setProjectId(e.target.value)}>
          <option value="">Choose a project</option>
          {projectList.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
        </select>
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Due date (leave empty for the usual payment terms)</span>
        <input type="date" className={fieldClass} value={dueDate} onChange={(e) => setDueDate(e.target.value)} />
      </label>
      <LineEditor lines={lines} onLines={setLines} taxLabel={taxLabel} taxPercent={taxPercent}
        onTax={(l, p) => { setTaxLabel(l); setTaxPercent(p) }} currency="INR" />
      <div className="flex gap-2">
        <button type="submit" className={primaryButton} disabled={create.isPending || !projectId || toLineInputs(lines).length === 0}>
          Save draft
        </button>
        <button type="button" className={quietButton} onClick={onCancel}>Cancel</button>
      </div>
      {create.error && <p role="alert" className="text-error-text">{errorText(create.error, 'The invoice wasn’t saved. Try again.')}</p>}
    </form>
  )
}
