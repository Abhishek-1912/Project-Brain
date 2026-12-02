import { LoadingState } from '../../components/LoadingState'
import { formatMoney } from '../commercial/moneyFormat'
import { unavailableText } from './reportFormat'
import { useMonthsReport } from './useReports'

/** The last 12 months: revenue invoiced, cost and result, with a note about invoices left out for their currency. */
export function MonthsReport({ orgId }: { orgId: string }) {
  const months = useMonthsReport(orgId)
  if (months.isPending) return <LoadingState label="Loading months" />
  const rows = months.data ?? []
  const leftOut = rows.filter((r) => r.otherCurrencyInvoices > 0)
  const money = (value: string) => formatMoney(value, 'INR')

  return (
    <section className="text-sm">
      <table aria-label="Months" className="w-full">
        <thead>
          <tr className="border-b border-border text-left">
            <th className="py-1">Month</th>
            <th className="py-1 text-right">Revenue invoiced</th>
            <th className="py-1 text-right">Cost</th>
            <th className="py-1 text-right">Result</th>
            <th className="py-1 text-right">Received (incl. tax)</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.month} className="border-b border-border">
              <td className="py-1">{r.month}</td>
              <td className="py-1 text-right">{money(r.revenueInvoiced)}</td>
              <td className="py-1 text-right">{money(r.actualCost)}</td>
              <td className="py-1 text-right">
                {r.result == null ? (
                  <span className="text-text-meta">
                    <span>—</span> <span>{unavailableText(r.resultUnavailable)}</span>
                  </span>
                ) : (
                  money(r.result)
                )}
              </td>
              <td className="py-1 text-right text-text-meta">{money(r.receivedInclTax)}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {leftOut.map((r) => (
        <p key={r.month} className="mt-2 text-text-meta">
          {r.otherCurrencyInvoices} invoice{r.otherCurrencyInvoices === 1 ? '' : 's'} in another currency{' '}
          {r.otherCurrencyInvoices === 1 ? 'was' : 'were'} left out of {r.month}.
        </p>
      ))}
    </section>
  )
}
