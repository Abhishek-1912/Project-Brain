import { useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { LineEditor } from '../commercial/LineEditor'
import { formatMoney, STATUS_LABELS, toLineInputs, type LineDraft } from '../commercial/moneyFormat'
import { fieldClass, formatDate, labelClass } from '../crm/crmFormat'
import { errorText } from '../crm/useCrm'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useInvoice, useInvoiceAction, useRecordPayment, useUpdateInvoice, useVoidPayment, type Invoice } from './useBilling'

const METHODS: Record<string, string> = {
  BANK_TRANSFER: 'Bank transfer', UPI: 'UPI', CASH: 'Cash', CHEQUE: 'Cheque', OTHER: 'Other', GATEWAY: 'Online',
}

/** One invoice: lines, payments, record a payment, send, cancel and void (Owner only for the last two). */
export function InvoiceDetailPage() {
  const { org, can } = useCurrentOrg()
  const { invoiceId = '' } = useParams()
  const invoice = useInvoice(org.id, invoiceId)
  if (invoice.isPending) return <LoadingState label="Loading invoice" />
  if (!invoice.data) return <InlineAlert title="The invoice didn’t load" description="Check your connection, then try again." />
  const i = invoice.data
  const owner = can('APPROVE_COMMERCIAL')
  const open = i.status === 'SENT' || i.status === 'PARTLY_PAID'

  return (
    <section className="text-sm">
      <Link to={`/orgs/${org.id}/billing/invoices`}>Back to invoices</Link>
      <div className="mt-2 flex flex-wrap items-center gap-2">
        <h2 className="text-xl font-semibold text-text-primary">{i.number ?? 'Draft invoice'}</h2>
        <span className="rounded bg-surface px-1.5 text-xs">{STATUS_LABELS[i.status]}</span>
        {i.overdue && <span className="rounded bg-warning-tint px-1.5 text-xs">Overdue</span>}
        {i.overpaid && <span className="rounded bg-warning-tint px-1.5 text-xs">Overpaid: refund the extra by hand</span>}
        <Link className={quietButton} to={`/orgs/${org.id}/print/invoices/${i.id}`}>Print</Link>
      </div>
      <p className="mt-1 text-text-meta">
        Total {formatMoney(i.total, i.currency)}, paid {formatMoney(i.amountPaid, i.currency)}, due {formatMoney(i.amountDue, i.currency)}
        {i.dueDate && i.status !== 'DRAFT' && `, by ${formatDate(i.dueDate)}`}
      </p>
      {i.status === 'DRAFT' ? <DraftEditor key={i.version} orgId={org.id} invoice={i} /> : <Lines invoice={i} />}
      {i.cancelReason && <p className="mt-3">Cancelled: {i.cancelReason}</p>}
      <Payments orgId={org.id} invoice={i} owner={owner} />
      {open && <RecordPayment orgId={org.id} invoice={i} />}
      {owner && i.status !== 'DRAFT' && i.status !== 'CANCELLED' && <CancelInvoice orgId={org.id} invoice={i} />}
    </section>
  )
}

function Lines({ invoice }: { invoice: Invoice }) {
  return (
    <ul aria-label="Lines" className="mt-4 divide-y divide-border border-y border-border">
      {invoice.lines.map((l) => (
        <li key={l.position} className="flex justify-between py-1">
          <span>{l.description} × {l.quantity}</span>
          <span>{formatMoney(l.amount, invoice.currency)}</span>
        </li>
      ))}
    </ul>
  )
}

function DraftEditor({ orgId, invoice }: { orgId: string; invoice: Invoice }) {
  const update = useUpdateInvoice(orgId, invoice.id)
  const action = useInvoiceAction(orgId, invoice.id)
  const [taxLabel, setTaxLabel] = useState(invoice.taxLabel ?? '')
  const [taxPercent, setTaxPercent] = useState(invoice.taxPercent ?? '')
  const [dueDate, setDueDate] = useState(invoice.dueDate ?? '')
  const [lines, setLines] = useState<LineDraft[]>(
    invoice.lines.map((l) => ({ description: l.description, quantity: l.quantity, unitPrice: l.unitPrice })),
  )

  function save(event: FormEvent) {
    event.preventDefault()
    update.mutate({ currency: invoice.currency, dueDate: dueDate || null, notes: invoice.notes ?? null,
      taxLabel: taxLabel || null, taxPercent: taxPercent || null, lines: toLineInputs(lines), version: invoice.version })
  }

  return (
    <form aria-label="Edit invoice" className="mt-4 flex flex-col gap-3" onSubmit={save}>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Due date</span>
        <input type="date" className={fieldClass} value={dueDate} onChange={(e) => setDueDate(e.target.value)} />
      </label>
      <LineEditor lines={lines} onLines={setLines} taxLabel={taxLabel} taxPercent={taxPercent}
        onTax={(l, p) => { setTaxLabel(l); setTaxPercent(p) }} currency={invoice.currency} />
      <div className="flex flex-wrap gap-2">
        <button type="submit" className={quietButton} disabled={update.isPending}>Save draft</button>
        <button type="button" className={primaryButton} onClick={() => action.mutate({ action: 'send' })}>Send to client</button>
        <button type="button" className={quietButton} onClick={() => action.mutate({ action: 'delete' })}>Delete draft</button>
      </div>
      {(update.error || action.error) && (
        <p role="alert" className="text-error-text">{errorText(update.error ?? action.error, 'That didn’t work. Try again.')}</p>
      )}
    </form>
  )
}

function Payments({ orgId, invoice, owner }: { orgId: string; invoice: Invoice; owner: boolean }) {
  const voidPayment = useVoidPayment(orgId)
  const [voiding, setVoiding] = useState<string | null>(null)
  const [reason, setReason] = useState('')
  if (invoice.payments.length === 0) return null
  return (
    <section aria-label="Payments" className="mt-6">
      <h3 className="mb-2 font-semibold text-text-primary">Payments</h3>
      <ul className="divide-y divide-border border-y border-border">
        {invoice.payments.map((p) => (
          <li key={p.id} className="flex flex-wrap items-center justify-between gap-2 py-2">
            <span className={p.voided ? 'line-through text-text-meta' : ''}>
              {formatMoney(p.amount, invoice.currency)} <span>{METHODS[p.method]}</span>, {formatDate(p.receivedOn)}
              {p.reference && `, ref ${p.reference}`}
              {p.voided && p.voidReason && ` (voided: ${p.voidReason})`}
            </span>
            {owner && !p.voided && p.method !== 'GATEWAY' && voiding !== p.id && (
              <button type="button" className={quietButton} onClick={() => { setVoiding(p.id); setReason('') }}>Void</button>
            )}
            {voiding === p.id && (
              <span className="flex gap-2">
                <input aria-label="Why void this payment" className={fieldClass} value={reason} onChange={(e) => setReason(e.target.value)} />
                <button type="button" className={primaryButton} disabled={!reason.trim() || voidPayment.isPending}
                  onClick={() => voidPayment.mutate({ paymentId: p.id, reason: reason.trim() }, { onSuccess: () => setVoiding(null) })}>
                  Confirm void
                </button>
              </span>
            )}
          </li>
        ))}
      </ul>
      {voidPayment.error && <p role="alert" className="mt-2 text-error-text">{errorText(voidPayment.error, 'The payment wasn’t voided.')}</p>}
    </section>
  )
}

function RecordPayment({ orgId, invoice }: { orgId: string; invoice: Invoice }) {
  const record = useRecordPayment(orgId, invoice.id)
  const [amount, setAmount] = useState('')
  const [method, setMethod] = useState('BANK_TRANSFER')
  const [receivedOn, setReceivedOn] = useState(new Date().toISOString().slice(0, 10))
  const [reference, setReference] = useState('')

  function submit(event: FormEvent) {
    event.preventDefault()
    record.mutate({ amount, method: method as 'UPI', receivedOn, reference: reference || null },
      { onSuccess: () => { setAmount(''); setReference('') } })
  }

  return (
    <form aria-label="Record payment" className="mt-6 flex flex-wrap items-end gap-2" onSubmit={submit}>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Amount</span>
        <input className={fieldClass} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Method</span>
        <select className={fieldClass} value={method} onChange={(e) => setMethod(e.target.value)}>
          {Object.entries(METHODS).filter(([k]) => k !== 'GATEWAY').map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </select>
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Received on</span>
        <input type="date" className={fieldClass} value={receivedOn} onChange={(e) => setReceivedOn(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Reference</span>
        <input className={fieldClass} maxLength={100} value={reference} onChange={(e) => setReference(e.target.value)} />
      </label>
      <button type="submit" className={primaryButton} disabled={record.isPending || !amount}>Record payment</button>
      {record.error && <p role="alert" className="w-full text-error-text">{errorText(record.error, 'The payment wasn’t recorded.')}</p>}
    </form>
  )
}

function CancelInvoice({ orgId, invoice }: { orgId: string; invoice: Invoice }) {
  const action = useInvoiceAction(orgId, invoice.id)
  const [asking, setAsking] = useState(false)
  const [reason, setReason] = useState('')
  if (!asking) {
    return <button type="button" className={`${quietButton} mt-6`} onClick={() => setAsking(true)}>Cancel invoice</button>
  }
  return (
    <div className="mt-6 flex flex-col gap-2">
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Reason</span>
        <textarea className={fieldClass} rows={2} maxLength={4000} value={reason} onChange={(e) => setReason(e.target.value)} />
      </label>
      <div className="flex gap-2">
        <button type="button" className={primaryButton} disabled={!reason.trim()}
          onClick={() => action.mutate({ action: 'cancel', reason: reason.trim() })}>Confirm cancel</button>
        <button type="button" className={quietButton} onClick={() => setAsking(false)}>Keep invoice</button>
      </div>
      {action.error && <p role="alert" className="text-error-text">{errorText(action.error, 'The invoice wasn’t cancelled.')}</p>}
    </div>
  )
}
