/** Money arrives from the API as strings with 2 decimals. Display only: the server's numbers are the saved ones. */
export function formatMoney(value: string | number | null | undefined, currency: string) {
  if (value === null || value === undefined || value === '') return '—'
  return new Intl.NumberFormat('en-IN', { style: 'currency', currency, minimumFractionDigits: 2 }).format(Number(value))
}

/** Rounds half up to 2 places, the same rule the server uses. */
export function round2(value: number) {
  return Math.sign(value) * Math.round((Math.abs(value) + Number.EPSILON) * 100) / 100
}

export type LineDraft = { description: string; quantity: string; unitPrice: string }

/** Live totals for a form, using the server's rule: each line and the tax round half up to 2 places. */
export function draftTotals(lines: LineDraft[], taxPercent: string) {
  const amounts = lines.map((l) => round2((Number(l.quantity) || 0) * (Number(l.unitPrice) || 0)))
  const subtotal = round2(amounts.reduce((sum, a) => sum + a, 0))
  const tax = taxPercent ? round2((subtotal * Number(taxPercent)) / 100) : 0
  return { amounts, subtotal, tax, total: round2(subtotal + tax) }
}

export const emptyLine: LineDraft = { description: '', quantity: '1', unitPrice: '' }

/** Turns form lines into the API shape, dropping empty rows. */
export function toLineInputs(lines: LineDraft[]) {
  return lines
    .filter((l) => l.description.trim())
    .map((l) => ({ description: l.description.trim(), quantity: l.quantity || '0', unitPrice: l.unitPrice || '0' }))
}

export const STATUS_LABELS: Record<string, string> = {
  DRAFT: 'Draft',
  SENT: 'Sent',
  ACCEPTED: 'Accepted',
  REJECTED: 'Rejected',
  SUPERSEDED: 'Replaced',
  WITHDRAWN: 'Withdrawn',
  CHANGES_REQUESTED: 'Changes asked for',
  PARTLY_PAID: 'Partly paid',
  PAID: 'Paid',
  CANCELLED: 'Cancelled',
}
