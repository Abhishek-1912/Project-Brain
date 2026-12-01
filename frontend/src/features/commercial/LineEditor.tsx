import { fieldClass, labelClass } from '../crm/crmFormat'
import { quietButton } from '../requirements/TestModeBanner'
import { draftTotals, emptyLine, formatMoney, type LineDraft } from './moneyFormat'

/** Priced lines with a tax line and live totals. Shared by quotations and invoices. */
export function LineEditor({
  lines,
  onLines,
  taxLabel,
  taxPercent,
  onTax,
  currency,
}: {
  lines: LineDraft[]
  onLines: (lines: LineDraft[]) => void
  taxLabel: string
  taxPercent: string
  onTax: (label: string, percent: string) => void
  currency: string
}) {
  const totals = draftTotals(lines, taxPercent)
  const set = (index: number, patch: Partial<LineDraft>) =>
    onLines(lines.map((line, i) => (i === index ? { ...line, ...patch } : line)))

  return (
    <fieldset className="flex flex-col gap-2">
      <legend className={labelClass}>Lines</legend>
      {lines.map((line, i) => (
        <div key={i} className="grid grid-cols-[1fr_5rem_7rem_auto] items-end gap-2">
          <input aria-label={`Line ${i + 1} description`} className={fieldClass} maxLength={500} value={line.description}
            onChange={(e) => set(i, { description: e.target.value })} />
          <input aria-label={`Line ${i + 1} quantity`} className={fieldClass} inputMode="decimal" value={line.quantity}
            onChange={(e) => set(i, { quantity: e.target.value })} />
          <input aria-label={`Line ${i + 1} unit price`} className={fieldClass} inputMode="decimal" value={line.unitPrice}
            onChange={(e) => set(i, { unitPrice: e.target.value })} />
          <button type="button" className={quietButton} disabled={lines.length === 1}
            onClick={() => onLines(lines.filter((_, j) => j !== i))}>
            Remove
          </button>
        </div>
      ))}
      <div>
        <button type="button" className={quietButton} disabled={lines.length >= 100} onClick={() => onLines([...lines, { ...emptyLine }])}>
          Add line
        </button>
      </div>
      <div className="flex flex-wrap gap-2">
        <label className="flex flex-col gap-1 text-sm">
          <span className={labelClass}>Tax label</span>
          <input className={fieldClass} maxLength={40} value={taxLabel} onChange={(e) => onTax(e.target.value, taxPercent)} />
        </label>
        <label className="flex flex-col gap-1 text-sm">
          <span className={labelClass}>Tax percent</span>
          <input className={fieldClass} inputMode="decimal" value={taxPercent} onChange={(e) => onTax(taxLabel, e.target.value)} />
        </label>
      </div>
      <dl aria-label="Totals" className="grid grid-cols-[auto_auto] justify-end gap-x-4 text-sm">
        <dt>Subtotal</dt>
        <dd>{formatMoney(totals.subtotal, currency)}</dd>
        <dt>Tax</dt>
        <dd>{formatMoney(totals.tax, currency)}</dd>
        <dt className="font-semibold">Total</dt>
        <dd className="font-semibold">{formatMoney(totals.total, currency)}</dd>
      </dl>
    </fieldset>
  )
}
