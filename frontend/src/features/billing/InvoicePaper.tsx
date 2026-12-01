type Party = { name?: string | null; address?: string | null; taxId?: string | null; paymentInstructions?: string | null } | null | undefined

type PaperInvoice = {
  number?: string | null
  currency: string
  issueDate?: string | null
  dueDate?: string | null
  notes?: string | null
  taxLabel?: string | null
  taxPercent?: string | null
  subtotal: string
  taxAmount: string
  total: string
  amountPaid: string
  amountDue: string
  seller?: Party
  buyer?: Party
  lines: { position: number; description: string; quantity: string; unitPrice: string; amount: string }[]
}

/** The invoice as printed: shared by the team's print page and the client portal. Shows only the copied details. */
export function InvoicePaper({ invoice: i, formatMoney, formatDate }: {
  invoice: PaperInvoice
  formatMoney: (value: string, currency: string) => string
  formatDate: (value: string) => string
}) {
  return (
    <div className="text-sm">
      <h1 className="text-2xl font-semibold">Invoice {i.number ?? '(draft)'}</h1>
      <p className="text-text-meta">
        {i.issueDate && `Issued ${formatDate(i.issueDate)}`}{i.dueDate && `, due ${formatDate(i.dueDate)}`}
      </p>
      <div className="mt-4 grid grid-cols-2 gap-4">
        <PartyBlock label="From" party={i.seller} />
        <PartyBlock label="To" party={i.buyer} />
      </div>
      <table className="mt-4 w-full">
        <thead>
          <tr className="border-b border-border text-left">
            <th className="py-1">Item</th>
            <th className="py-1 text-right">Qty</th>
            <th className="py-1 text-right">Price</th>
            <th className="py-1 text-right">Amount</th>
          </tr>
        </thead>
        <tbody>
          {i.lines.map((l) => (
            <tr key={l.position} className="border-b border-border">
              <td className="py-1">{l.description}</td>
              <td className="py-1 text-right">{l.quantity}</td>
              <td className="py-1 text-right">{formatMoney(l.unitPrice, i.currency)}</td>
              <td className="py-1 text-right">{formatMoney(l.amount, i.currency)}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <dl className="mt-3 grid grid-cols-[auto_auto] justify-end gap-x-4">
        <dt>Subtotal</dt>
        <dd>{formatMoney(i.subtotal, i.currency)}</dd>
        {i.taxLabel && (
          <>
            <dt>{i.taxLabel} ({i.taxPercent}%)</dt>
            <dd>{formatMoney(i.taxAmount, i.currency)}</dd>
          </>
        )}
        <dt className="font-semibold">Total</dt>
        <dd className="font-semibold">{formatMoney(i.total, i.currency)}</dd>
        <dt>Paid</dt>
        <dd>{formatMoney(i.amountPaid, i.currency)}</dd>
        <dt className="font-semibold">Amount due</dt>
        <dd className="font-semibold">{formatMoney(i.amountDue, i.currency)}</dd>
      </dl>
      {i.notes && <p className="mt-3 whitespace-pre-wrap">{i.notes}</p>}
      {i.seller?.paymentInstructions && (
        <section className="mt-4">
          <h2 className="font-semibold">How to pay</h2>
          <p className="whitespace-pre-wrap">{i.seller.paymentInstructions}</p>
        </section>
      )}
    </div>
  )
}

function PartyBlock({ label, party }: { label: string; party: Party }) {
  return (
    <div>
      <p className="text-xs text-text-meta">{label}</p>
      <p className="font-medium">{party?.name}</p>
      {party?.address && <p className="whitespace-pre-wrap">{party.address}</p>}
      {party?.taxId && <p>Tax id: {party.taxId}</p>}
    </div>
  )
}
