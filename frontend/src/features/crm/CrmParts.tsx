import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import {
  errorText,
  FOLLOW_UP_KINDS,
  useCreateOpportunity,
  useLogFollowUp,
  useUpdateOpportunity,
  type FollowUp,
  type Opportunity,
} from './useCrm'
import { fieldClass, formatDate, labelClass, money } from './crmFormat'

/** A lead's or a client's opportunities, with a small form to add one and a stage picker per row. */
export function OpportunityList({
  orgId,
  owner,
  opportunities,
}: {
  orgId: string
  owner: { leadId: string } | { clientId: string }
  opportunities: Opportunity[]
}) {
  const { can } = useCurrentOrg()
  const create = useCreateOpportunity(orgId)
  const update = useUpdateOpportunity(orgId)
  const [title, setTitle] = useState('')
  const [value, setValue] = useState('')

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!title.trim()) return
    create.mutate(
      { ...owner, title: title.trim(), estimatedValue: value ? Number(value) : undefined, currency: 'INR', stage: 'OPEN' },
      { onSuccess: () => { setTitle(''); setValue('') } },
    )
  }

  return (
    <section aria-label="Opportunities" className="mt-6">
      <h3 className="mb-2 font-semibold text-text-primary">Opportunities</h3>
      {opportunities.length === 0 ? (
        <p className="text-sm text-text-meta">No opportunities yet.</p>
      ) : (
        <ul className="divide-y divide-border border-y border-border">
          {opportunities.map((o) => (
            <li key={o.id} className="flex flex-wrap items-center justify-between gap-3 py-2 text-sm">
              <span className="text-text-primary">
                {o.title}
                {o.estimatedValue != null && <span className="ml-2 text-text-meta">{money(o.estimatedValue, o.currency)}</span>}
                {o.expectedCloseDate && <span className="ml-2 text-text-meta">close {formatDate(o.expectedCloseDate)}</span>}
              </span>
              {can('MANAGE_COMMERCIAL') && (
                <Link className="text-sm" to={`/orgs/${orgId}/crm/opportunities/${o.id}/commercial`}>
                  Quotes and proposals
                </Link>
              )}
              <select
                aria-label={`Stage of ${o.title}`}
                className="rounded-md border border-border bg-surface-low px-2 py-1"
                value={o.stage}
                onChange={(e) =>
                  update.mutate({
                    opportunityId: o.id,
                    title: o.title,
                    estimatedValue: o.estimatedValue ?? undefined,
                    currency: o.currency,
                    stage: e.target.value as Opportunity['stage'],
                    expectedCloseDate: o.expectedCloseDate ?? undefined,
                    projectId: o.projectId ?? undefined,
                    version: o.version,
                  })
                }
              >
                <option value="OPEN">Open</option>
                <option value="WON">Won</option>
                <option value="LOST">Lost</option>
              </select>
            </li>
          ))}
        </ul>
      )}
      <form className="mt-3 flex flex-wrap items-end gap-2" onSubmit={submit}>
        <label className="flex flex-col gap-1 text-sm">
          <span className={labelClass}>New opportunity</span>
          <input className={fieldClass} value={title} maxLength={200} onChange={(e) => setTitle(e.target.value)} />
        </label>
        <label className="flex flex-col gap-1 text-sm">
          <span className={labelClass}>Estimated value (INR)</span>
          <input className={fieldClass} type="number" min={0} value={value} onChange={(e) => setValue(e.target.value)} />
        </label>
        <button type="submit" className={quietButton} disabled={create.isPending || !title.trim()}>
          Add opportunity
        </button>
      </form>
      {(create.error || update.error) && (
        <p role="alert" className="mt-2 text-sm text-error-text">
          {errorText(create.error ?? update.error, 'The opportunity wasn’t saved. Try again.')}
        </p>
      )}
    </section>
  )
}

/** The append-only follow-up log. Entries cannot be edited or deleted; a correction is a new entry. */
export function FollowUpLog({
  orgId,
  owner,
  followUps,
}: {
  orgId: string
  owner: { leadId: string } | { clientId: string }
  followUps: FollowUp[]
}) {
  const log = useLogFollowUp(orgId)
  const [kind, setKind] = useState<FollowUp['kind']>('CALL')
  const [summary, setSummary] = useState('')
  const [next, setNext] = useState('')

  function submit(event: FormEvent) {
    event.preventDefault()
    if (!summary.trim()) return
    log.mutate(
      { ...owner, kind, summary: summary.trim(), nextFollowUpOn: next || undefined },
      { onSuccess: () => { setSummary(''); setNext('') } },
    )
  }

  return (
    <section className="mt-6">
      <h3 className="mb-2 font-semibold text-text-primary">Follow-ups</h3>
      <form className="mb-3 flex flex-col gap-2" onSubmit={submit}>
        <div className="flex flex-wrap gap-2">
          <select aria-label="Kind" className="rounded-md border border-border bg-surface-low px-2 py-1" value={kind}
            onChange={(e) => setKind(e.target.value as FollowUp['kind'])}>
            {Object.entries(FOLLOW_UP_KINDS).map(([value, label]) => (
              <option key={value} value={value}>{label}</option>
            ))}
          </select>
          <label className="flex items-center gap-2 text-sm">
            Next follow-up
            <input type="date" className="rounded-md border border-border bg-surface-low px-2 py-1" value={next}
              onChange={(e) => setNext(e.target.value)} />
          </label>
        </div>
        <textarea aria-label="What happened" className={fieldClass} rows={2} maxLength={4000} value={summary}
          onChange={(e) => setSummary(e.target.value)} />
        <div>
          <button type="submit" className={primaryButton} disabled={log.isPending || !summary.trim()}>
            Log follow-up
          </button>
        </div>
        {log.error && (
          <p role="alert" className="text-sm text-error-text">{errorText(log.error, 'The follow-up wasn’t saved. Try again.')}</p>
        )}
      </form>
      {followUps.length === 0 ? (
        <p className="text-sm text-text-meta">No follow-ups yet.</p>
      ) : (
        <ul aria-label="Follow-ups" className="divide-y divide-border border-y border-border">
          {followUps.map((f) => (
            <li key={f.id} className="py-2 text-sm">
              <p className="text-xs text-text-meta">
                {FOLLOW_UP_KINDS[f.kind]}, {formatDate(f.happenedAt)}
                {f.nextFollowUpOn && `, next ${formatDate(f.nextFollowUpOn)}`}
              </p>
              <p className="mt-0.5 whitespace-pre-wrap text-text-primary">{f.summary}</p>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
