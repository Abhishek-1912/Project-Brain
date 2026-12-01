export const fieldClass =
  'w-full rounded-md border border-border bg-surface-low px-3 py-2 text-text-primary aria-invalid:border-error'
export const labelClass = 'text-sm font-medium text-text-primary'

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' })

/** Formats a date (YYYY-MM-DD, read as local) or a timestamp. */
export function formatDate(value: string) {
  return dateFormat.format(new Date(value.length === 10 ? `${value}T00:00:00` : value))
}

export const money = (value: number, currency: string) =>
  new Intl.NumberFormat(undefined, { style: 'currency', currency, maximumFractionDigits: 0 }).format(value)
