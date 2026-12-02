import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { fieldClass, labelClass } from '../crm/crmFormat'
import { errorText } from '../crm/useCrm'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { formatMoney, STATUS_LABELS } from './moneyFormat'
import { useProposalAction, useProposals, useQuotations, useSaveProposal, type Proposal } from './useCommercial'

/** An opportunity's proposals: scope, deliverables, timeline, approach and a quotation for pricing. */
export function ProposalSection({ orgId, opportunityId }: { orgId: string; opportunityId: string }) {
  const proposals = useProposals(orgId, opportunityId)
  const action = useProposalAction(orgId)
  const [editing, setEditing] = useState<Proposal | 'new' | null>(null)

  return (
    <section aria-label="Proposals" className="mt-6">
      <div className="mb-2 flex items-center justify-between">
        <h3 className="font-semibold text-text-primary">Proposals</h3>
        {editing === null && (
          <button type="button" className={quietButton} onClick={() => setEditing('new')}>New proposal</button>
        )}
      </div>
      {editing !== null && (
        <ProposalForm orgId={orgId} opportunityId={opportunityId} proposal={editing === 'new' ? null : editing}
          onDone={() => setEditing(null)} />
      )}
      {(proposals.data ?? []).length === 0 ? (
        <p className="text-sm text-text-meta">No proposals yet.</p>
      ) : (
        <ul className="divide-y divide-border border-y border-border">
          {proposals.data!.map((p) => (
            <li key={p.id} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm">
              <span>
                <span className="font-medium text-text-primary">{p.title}</span>
                {p.quotation && <span className="ml-2 text-text-meta">{formatMoney(p.quotation.total, p.quotation.currency)}</span>}
                <span className="ml-2 rounded bg-surface px-1.5 text-xs">{STATUS_LABELS[p.status]}</span>
              </span>
              <span className="flex flex-wrap gap-1">
                {p.status === 'DRAFT' && (
                  <>
                    <button type="button" className={quietButton} onClick={() => setEditing(p)}>Edit</button>
                    <button type="button" className={primaryButton} onClick={() => action.mutate({ id: p.id, action: 'send' })}>Send</button>
                    <button type="button" className={quietButton} onClick={() => action.mutate({ id: p.id, action: 'delete' })}>Delete</button>
                  </>
                )}
                {p.status === 'SENT' && (
                  <>
                    <button type="button" className={quietButton} onClick={() => action.mutate({ id: p.id, action: 'revise' })}>Revise</button>
                    <button type="button" className={quietButton} onClick={() => action.mutate({ id: p.id, action: 'withdraw' })}>Withdraw</button>
                    <button type="button" className={quietButton}
                      onClick={() => action.mutate({ id: p.id, action: 'record-outcome', outcome: 'ACCEPTED' })}>Mark accepted</button>
                    <button type="button" className={quietButton}
                      onClick={() => action.mutate({ id: p.id, action: 'record-outcome', outcome: 'REJECTED' })}>Mark rejected</button>
                  </>
                )}
                <Link className={quietButton} to={`/orgs/${orgId}/print/proposals/${p.id}`}>Print</Link>
              </span>
            </li>
          ))}
        </ul>
      )}
      {action.error && (
        <p role="alert" className="mt-2 text-sm text-error-text">{errorText(action.error, 'That didn’t work. Try again.')}</p>
      )}
    </section>
  )
}

type PhaseDraft = { name: string; startsOn: string; endsOn: string }

function ProposalForm({ orgId, opportunityId, proposal, onDone }: {
  orgId: string
  opportunityId: string
  proposal: Proposal | null
  onDone: () => void
}) {
  const save = useSaveProposal(orgId)
  const quotations = useQuotations(orgId, opportunityId)
  const [title, setTitle] = useState(proposal?.title ?? '')
  const [quotationId, setQuotationId] = useState(proposal?.quotationId ?? '')
  const [scopeSummary, setScopeSummary] = useState(proposal?.scopeSummary ?? '')
  const [deliverables, setDeliverables] = useState((proposal?.deliverables ?? []).join('\n'))
  const [approach, setApproach] = useState(proposal?.technicalApproach ?? '')
  const [phases, setPhases] = useState<PhaseDraft[]>(
    (proposal?.timeline ?? []).map((t) => ({ name: t.name, startsOn: t.startsOn ?? '', endsOn: t.endsOn ?? '' })),
  )
  const choices = (quotations.data ?? []).filter((q) => q.status === 'DRAFT' || q.status === 'SENT')

  function submit(event: FormEvent) {
    event.preventDefault()
    const fields = {
      title: title.trim(),
      quotationId: quotationId || null,
      scopeSummary: scopeSummary || null,
      deliverables: deliverables.split('\n').map((d) => d.trim()).filter(Boolean),
      timeline: phases.filter((p) => p.name.trim()).map((p) => ({
        name: p.name.trim(), startsOn: p.startsOn || null, endsOn: p.endsOn || null,
      })),
      technicalApproach: approach || null,
    }
    save.mutate(proposal ? { id: proposal.id, edit: { ...fields, version: proposal.version } } : { create: { ...fields, opportunityId } },
      { onSuccess: onDone })
  }

  return (
    <form aria-label={proposal ? 'Edit proposal' : 'New proposal'} className="mb-4 flex flex-col gap-3 rounded-md border border-border p-3" onSubmit={submit}>
      <label className="flex flex-col gap-1 text-sm">
        <span className={labelClass}>Title</span>
        <input className={fieldClass} maxLength={200} value={title} onChange={(e) => setTitle(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1 text-sm">
        <span className={labelClass}>Pricing</span>
        <select className={fieldClass} value={quotationId} onChange={(e) => setQuotationId(e.target.value)}>
          <option value="">No quotation yet</option>
          {choices.map((q) => (
            <option key={q.id} value={q.id}>{q.number ?? 'Draft'} {q.title} ({formatMoney(q.total, q.currency)})</option>
          ))}
        </select>
      </label>
      <label className="flex flex-col gap-1 text-sm">
        <span className={labelClass}>Scope summary</span>
        <textarea className={fieldClass} rows={3} maxLength={10000} value={scopeSummary} onChange={(e) => setScopeSummary(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1 text-sm">
        <span className={labelClass}>Deliverables (one per line)</span>
        <textarea className={fieldClass} rows={3} value={deliverables} onChange={(e) => setDeliverables(e.target.value)} />
      </label>
      <fieldset className="flex flex-col gap-2">
        <legend className={labelClass}>Timeline</legend>
        {phases.map((p, i) => (
          <div key={i} className="grid grid-cols-[1fr_9rem_9rem_auto] gap-2">
            <input aria-label={`Phase ${i + 1} name`} className={fieldClass} maxLength={200} value={p.name}
              onChange={(e) => setPhases(phases.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)))} />
            <input aria-label={`Phase ${i + 1} start`} type="date" className={fieldClass} value={p.startsOn}
              onChange={(e) => setPhases(phases.map((x, j) => (j === i ? { ...x, startsOn: e.target.value } : x)))} />
            <input aria-label={`Phase ${i + 1} end`} type="date" className={fieldClass} value={p.endsOn}
              onChange={(e) => setPhases(phases.map((x, j) => (j === i ? { ...x, endsOn: e.target.value } : x)))} />
            <button type="button" className={quietButton} onClick={() => setPhases(phases.filter((_, j) => j !== i))}>Remove</button>
          </div>
        ))}
        <div>
          <button type="button" className={quietButton} disabled={phases.length >= 30}
            onClick={() => setPhases([...phases, { name: '', startsOn: '', endsOn: '' }])}>Add phase</button>
        </div>
      </fieldset>
      <label className="flex flex-col gap-1 text-sm">
        <span className={labelClass}>Technical approach</span>
        <textarea className={fieldClass} rows={4} maxLength={20000} value={approach} onChange={(e) => setApproach(e.target.value)} />
      </label>
      <div className="flex gap-2">
        <button type="submit" className={primaryButton} disabled={save.isPending || !title.trim()}>Save draft</button>
        <button type="button" className={quietButton} onClick={onDone}>Cancel</button>
      </div>
      {save.error && <p role="alert" className="text-sm text-error-text">{errorText(save.error, 'The proposal wasn’t saved. Try again.')}</p>}
    </form>
  )
}
