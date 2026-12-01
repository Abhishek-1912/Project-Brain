import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { fieldClass, formatDate, labelClass } from '../crm/crmFormat'
import { errorText } from '../crm/useCrm'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { LineEditor } from './LineEditor'
import { emptyLine, formatMoney, STATUS_LABELS, toLineInputs, type LineDraft } from './moneyFormat'
import { useQuotationAction, useQuotations, useSaveQuotation, type Quotation } from './useCommercial'

/** An opportunity's quotations: create and edit drafts, send, revise, record the outcome and print. */
export function QuotationSection({ orgId, opportunityId }: { orgId: string; opportunityId: string }) {
  const quotations = useQuotations(orgId, opportunityId)
  const action = useQuotationAction(orgId)
  const [editing, setEditing] = useState<Quotation | 'new' | null>(null)

  return (
    <section aria-label="Quotations" className="mt-6">
      <div className="mb-2 flex items-center justify-between">
        <h3 className="font-semibold text-text-primary">Quotations</h3>
        {editing === null && (
          <button type="button" className={quietButton} onClick={() => setEditing('new')}>New quotation</button>
        )}
      </div>
      {editing !== null && (
        <QuotationForm orgId={orgId} opportunityId={opportunityId} quotation={editing === 'new' ? null : editing}
          onDone={() => setEditing(null)} />
      )}
      {(quotations.data ?? []).length === 0 ? (
        <p className="text-sm text-text-meta">No quotations yet.</p>
      ) : (
        <ul className="divide-y divide-border border-y border-border">
          {quotations.data!.map((q) => (
            <li key={q.id} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm">
              <span>
                <span className="font-medium text-text-primary">{q.number ?? 'Draft'}</span> {q.title}
                <span className="ml-2 text-text-meta">{formatMoney(q.total, q.currency)}</span>
                <span className="ml-2 rounded bg-surface px-1.5 text-xs">{STATUS_LABELS[q.status]}</span>
                {q.expired && <span className="ml-2 rounded bg-warning-tint px-1.5 text-xs">Expired</span>}
                {q.validUntil && <span className="ml-2 text-text-meta">valid until {formatDate(q.validUntil)}</span>}
              </span>
              <span className="flex flex-wrap gap-1">
                {q.status === 'DRAFT' && (
                  <>
                    <button type="button" className={quietButton} onClick={() => setEditing(q)}>Edit</button>
                    <button type="button" className={primaryButton} onClick={() => action.mutate({ id: q.id, action: 'send' })}>Send</button>
                    <button type="button" className={quietButton} onClick={() => action.mutate({ id: q.id, action: 'delete' })}>Delete</button>
                  </>
                )}
                {q.status === 'SENT' && (
                  <>
                    <button type="button" className={quietButton} onClick={() => action.mutate({ id: q.id, action: 'revise' })}>Revise</button>
                    <button type="button" className={quietButton}
                      onClick={() => action.mutate({ id: q.id, action: 'record-outcome', outcome: 'ACCEPTED' })}>Mark accepted</button>
                    <button type="button" className={quietButton}
                      onClick={() => action.mutate({ id: q.id, action: 'record-outcome', outcome: 'REJECTED' })}>Mark rejected</button>
                  </>
                )}
                <Link className={quietButton} to={`/orgs/${orgId}/print/quotations/${q.id}`}>Print</Link>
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

function QuotationForm({ orgId, opportunityId, quotation, onDone }: {
  orgId: string
  opportunityId: string
  quotation: Quotation | null
  onDone: () => void
}) {
  const save = useSaveQuotation(orgId)
  const [title, setTitle] = useState(quotation?.title ?? '')
  const [validUntil, setValidUntil] = useState(quotation?.validUntil ?? '')
  const [notes, setNotes] = useState(quotation?.notes ?? '')
  const [taxLabel, setTaxLabel] = useState(quotation?.taxLabel ?? '')
  const [taxPercent, setTaxPercent] = useState(quotation?.taxPercent ?? '')
  const [lines, setLines] = useState<LineDraft[]>(
    quotation ? quotation.lines.map((l) => ({ description: l.description, quantity: l.quantity, unitPrice: l.unitPrice })) : [{ ...emptyLine }],
  )
  const currency = quotation?.currency ?? 'INR'

  function submit(event: FormEvent) {
    event.preventDefault()
    const fields = {
      title: title.trim(),
      currency,
      validUntil: validUntil || null,
      notes: notes || null,
      taxLabel: taxLabel || null,
      taxPercent: taxPercent || null,
      lines: toLineInputs(lines),
    }
    const input = quotation
      ? { id: quotation.id, edit: { ...fields, version: quotation.version } }
      : { create: { ...fields, opportunityId } }
    save.mutate(input, { onSuccess: onDone })
  }

  return (
    <form aria-label={quotation ? 'Edit quotation' : 'New quotation'} className="mb-4 flex flex-col gap-3 rounded-md border border-border p-3" onSubmit={submit}>
      <label className="flex flex-col gap-1 text-sm">
        <span className={labelClass}>Title</span>
        <input className={fieldClass} maxLength={200} value={title} onChange={(e) => setTitle(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1 text-sm">
        <span className={labelClass}>Valid until</span>
        <input type="date" className={fieldClass} value={validUntil} onChange={(e) => setValidUntil(e.target.value)} />
      </label>
      <LineEditor lines={lines} onLines={setLines} taxLabel={taxLabel} taxPercent={taxPercent}
        onTax={(label, percent) => { setTaxLabel(label); setTaxPercent(percent) }} currency={currency} />
      <label className="flex flex-col gap-1 text-sm">
        <span className={labelClass}>Notes</span>
        <textarea className={fieldClass} rows={2} maxLength={10000} value={notes} onChange={(e) => setNotes(e.target.value)} />
      </label>
      {!quotation && !taxLabel && !taxPercent && (
        <p className="text-xs text-text-meta">With no tax given, the default tax from billing settings is used.</p>
      )}
      <div className="flex gap-2">
        <button type="submit" className={primaryButton} disabled={save.isPending || !title.trim() || toLineInputs(lines).length === 0}>
          Save draft
        </button>
        <button type="button" className={quietButton} onClick={onDone}>Cancel</button>
      </div>
      {save.error && <p role="alert" className="text-sm text-error-text">{errorText(save.error, 'The quotation wasn’t saved. Try again.')}</p>}
    </form>
  )
}
