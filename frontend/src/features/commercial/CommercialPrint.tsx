import { useParams } from 'react-router-dom'
import { LoadingState } from '../../components/LoadingState'
import { formatDate } from '../crm/crmFormat'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { formatMoney } from './moneyFormat'
import { useProposal, useQuotation, type Quotation } from './useCommercial'

export function PrintButton() {
  return (
    <button type="button" className="no-print mb-4 rounded-md border border-border px-3 py-1.5 text-sm" onClick={() => window.print()}>
      Print or save as PDF
    </button>
  )
}

/** A quotation's lines and totals, laid out for printing. */
export function QuotationBody({ quotation }: { quotation: Quotation }) {
  const q = quotation
  return (
    <div>
      <p className="text-sm text-text-meta">
        {q.number ?? 'Draft'}{q.validUntil && `, valid until ${formatDate(q.validUntil)}`}
      </p>
      <table className="mt-3 w-full text-sm">
        <thead>
          <tr className="border-b border-border text-left">
            <th className="py-1">Item</th>
            <th className="py-1 text-right">Qty</th>
            <th className="py-1 text-right">Price</th>
            <th className="py-1 text-right">Amount</th>
          </tr>
        </thead>
        <tbody>
          {q.lines.map((l) => (
            <tr key={l.position} className="border-b border-border">
              <td className="py-1">{l.description}</td>
              <td className="py-1 text-right">{l.quantity}</td>
              <td className="py-1 text-right">{formatMoney(l.unitPrice, q.currency)}</td>
              <td className="py-1 text-right">{formatMoney(l.amount, q.currency)}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <dl className="mt-3 grid grid-cols-[auto_auto] justify-end gap-x-4 text-sm">
        <dt>Subtotal</dt>
        <dd>{formatMoney(q.subtotal, q.currency)}</dd>
        {q.taxLabel && (
          <>
            <dt>{q.taxLabel} ({q.taxPercent}%)</dt>
            <dd>{formatMoney(q.taxAmount, q.currency)}</dd>
          </>
        )}
        <dt className="font-semibold">Total</dt>
        <dd className="font-semibold">{formatMoney(q.total, q.currency)}</dd>
      </dl>
      {q.notes && <p className="mt-3 whitespace-pre-wrap text-sm">{q.notes}</p>}
    </div>
  )
}

export function QuotationPrint() {
  const { org } = useCurrentOrg()
  const { id = '' } = useParams()
  const quotation = useQuotation(org.id, id)
  if (!quotation.data) return <LoadingState label="Loading quotation" />
  return (
    <article className="max-w-3xl">
      <PrintButton />
      <h1 className="text-2xl font-semibold">Quotation: {quotation.data.title}</h1>
      <QuotationBody quotation={quotation.data} />
    </article>
  )
}

export function ProposalPrint() {
  const { org } = useCurrentOrg()
  const { id = '' } = useParams()
  const proposal = useProposal(org.id, id)
  if (!proposal.data) return <LoadingState label="Loading proposal" />
  const p = proposal.data
  return (
    <article className="max-w-3xl">
      <PrintButton />
      <h1 className="text-2xl font-semibold">{p.title}</h1>
      {p.scopeSummary && (
        <section className="mt-4"><h2 className="font-semibold">Scope</h2><p className="whitespace-pre-wrap text-sm">{p.scopeSummary}</p></section>
      )}
      {p.deliverables.length > 0 && (
        <section className="mt-4">
          <h2 className="font-semibold">Deliverables</h2>
          <ul className="list-disc pl-5 text-sm">{p.deliverables.map((d) => <li key={d}>{d}</li>)}</ul>
        </section>
      )}
      {p.timeline.length > 0 && (
        <section className="mt-4">
          <h2 className="font-semibold">Timeline</h2>
          <ul className="text-sm">
            {p.timeline.map((t) => (
              <li key={t.name}>
                {t.name}{t.startsOn && `: ${formatDate(t.startsOn)}`}{t.endsOn && ` to ${formatDate(t.endsOn)}`}
              </li>
            ))}
          </ul>
        </section>
      )}
      {p.technicalApproach && (
        <section className="mt-4"><h2 className="font-semibold">Technical approach</h2><p className="whitespace-pre-wrap text-sm">{p.technicalApproach}</p></section>
      )}
      {p.quotation && (
        <section className="mt-4"><h2 className="font-semibold">Pricing</h2><QuotationBody quotation={p.quotation} /></section>
      )}
    </article>
  )
}
