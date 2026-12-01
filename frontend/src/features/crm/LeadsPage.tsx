import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { EmptyState } from '../../components/EmptyState'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton } from '../requirements/TestModeBanner'
import { CrmTabs } from './ClientsPage'
import { fieldClass, formatDate, labelClass } from './crmFormat'
import { errorText, LEAD_STATUS_LABELS, today, useCreateLead, useLeads, type LeadStatus } from './useCrm'

export function LeadsPage() {
  const { org } = useCurrentOrg()
  const [status, setStatus] = useState<LeadStatus | ''>('')
  const leads = useLeads(org.id, status || undefined)
  const create = useCreateLead(org.id)
  const [company, setCompany] = useState('')
  const now = today()

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!company.trim()) return
    create.mutate({ companyName: company.trim() }, { onSuccess: () => setCompany('') })
  }

  return (
    <section>
      <CrmTabs orgId={org.id} current="leads" />
      <div className="mb-4 flex flex-wrap items-end justify-between gap-3">
        <form className="flex flex-wrap items-end gap-2" onSubmit={submit}>
          <label className="flex flex-col gap-1">
            <span className={labelClass}>New lead</span>
            <input className={fieldClass} placeholder="Company name" maxLength={200} value={company}
              onChange={(e) => setCompany(e.target.value)} />
          </label>
          <button type="submit" className={primaryButton} disabled={create.isPending || !company.trim()}>
            Add lead
          </button>
        </form>
        <label className="flex items-center gap-2 text-sm">
          Status
          <select className="rounded-md border border-border bg-surface-low px-2 py-1" value={status}
            onChange={(e) => setStatus(e.target.value as LeadStatus | '')}>
            <option value="">All</option>
            {Object.entries(LEAD_STATUS_LABELS).map(([value, label]) => (
              <option key={value} value={value}>{label}</option>
            ))}
          </select>
        </label>
      </div>
      {create.error && <p role="alert" className="mb-3 text-sm text-error-text">{errorText(create.error, 'The lead wasn’t added.')}</p>}
      {leads.isPending ? (
        <LoadingState label="Loading leads" />
      ) : !leads.data ? (
        <InlineAlert title="Leads didn’t load" description="Check your connection, then try again." />
      ) : leads.data.length === 0 ? (
        <EmptyState title="No leads yet" description="Add a company you are talking to." />
      ) : (
        <ul className="divide-y divide-border border-y border-border">
          {leads.data.map((lead) => {
            const overdue = lead.nextFollowUpOn != null && lead.nextFollowUpOn < now
            return (
              <li key={lead.id} className="flex flex-wrap items-center justify-between gap-3 py-3 text-sm">
                <span className="min-w-0">
                  <Link to={`/orgs/${org.id}/crm/leads/${lead.id}`} className="font-medium">
                    {lead.companyName}
                  </Link>
                  {lead.contactName && <span className="ml-2 text-text-meta">{lead.contactName}</span>}
                </span>
                <span className="flex flex-wrap items-center gap-3">
                  {lead.nextFollowUpOn && (
                    <span className={overdue ? 'font-medium text-error-text' : 'text-text-meta'}>
                      {overdue ? 'Overdue: ' : 'Next: '}
                      {formatDate(lead.nextFollowUpOn)}
                    </span>
                  )}
                  <span className="rounded bg-surface-high px-1.5 py-0.5 text-xs">{LEAD_STATUS_LABELS[lead.status]}</span>
                </span>
              </li>
            )
          })}
        </ul>
      )}
    </section>
  )
}
