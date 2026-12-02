/** The text for each reason a margin cannot be shown. */
export function unavailableText(code: string | null | undefined, currency?: string) {
  if (code === 'NO_RATE') return 'Set the exchange rate to include AI cost.'
  if (code === 'NOT_INR') return `Revenue is in ${currency ?? 'another currency'}. Margin needs rupees.`
  if (code === 'MIXED_CURRENCY') return 'Invoices in more than one currency. Margin needs one.'
  if (code === 'OTHER_CURRENCY') return 'Invoices in another currency this month. Result needs rupees.'
  return ''
}

/** A margin with its percent, for example "₹800.00 (80.00%)", or a dash. */
export function marginText(amount: string | null | undefined, percent: string | null | undefined, format: (v: string) => string) {
  if (amount == null) return '—'
  return percent == null ? format(amount) : `${format(amount)} (${percent}%)`
}

/**
 * Hours times an hourly rate in rupees, rounded half up to 2 places, as the server does. Done with whole numbers so
 * the display never disagrees with the saved amount. Returns null while either input is not a valid number.
 */
export function hoursTimesRate(hours: string, rate: string): string | null {
  const h = Math.round(Number(hours) * 100)
  const r = Math.round(Number(rate) * 100)
  if (!hours.trim() || !rate.trim() || !Number.isFinite(h) || !Number.isFinite(r) || h <= 0 || r < 0) return null
  const cents = Math.floor((h * r + 50) / 100)
  return (cents / 100).toFixed(2)
}
