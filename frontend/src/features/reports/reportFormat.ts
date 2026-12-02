/** The text for each reason a margin cannot be shown. */
export function unavailableText(code: string | null | undefined, currency?: string) {
  if (code === 'NO_RATE') return 'Set the exchange rate to include AI cost.'
  if (code === 'NOT_INR') return `Revenue is in ${currency ?? 'another currency'}. Margin needs rupees.`
  if (code === 'MIXED_CURRENCY') return 'Invoices in more than one currency. Margin needs one.'
  return ''
}

/** A margin with its percent, for example "₹800.00 (80.00%)", or a dash. */
export function marginText(amount: string | null | undefined, percent: string | null | undefined, format: (v: string) => string) {
  if (amount == null) return '—'
  return percent == null ? format(amount) : `${format(amount)} (${percent}%)`
}
