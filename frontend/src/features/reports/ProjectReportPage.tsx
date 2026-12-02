import { Link, useParams } from 'react-router-dom'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { PrintButton } from '../commercial/CommercialPrint'
import { formatMoney } from '../commercial/moneyFormat'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { CostEntries } from './CostEntries'
import { EstimatesForm } from './EstimatesForm'
import { marginText, unavailableText } from './reportFormat'
import { useProjectReport } from './useReports'

const KIND_LABELS: Record<string, string> = { DEVELOPER: 'Developer', INFRASTRUCTURE: 'Infrastructure', AI: 'AI', OTHER: 'Other' }

/** One project: revenue, each cost kind estimated against actual, both margins, estimates and cost entries. */
export function ProjectReportPage() {
  const { org, can } = useCurrentOrg()
  const { projectId = '' } = useParams()
  const report = useProjectReport(org.id, projectId)
  if (!can('MANAGE_COMMERCIAL')) {
    return <InlineAlert title="Only Owners and Admins can see reports" description="Ask your Owner." />
  }
  if (report.isPending) return <LoadingState label="Loading report" />
  if (!report.data) return <InlineAlert title="The report didn’t load" description="Check your connection, then try again." />
  const r = report.data
  const inr = (value: string | null | undefined) => (value == null ? '—' : formatMoney(value, 'INR'))

  return (
    <section className="text-sm">
      <Link to={`/orgs/${org.id}/reports`} className="no-print">Back to reports</Link>
      <h2 className="mt-2 text-xl font-semibold text-text-primary">{r.name}</h2>
      {r.clientName && <p className="text-text-meta">{r.clientName}</p>}
      <div className="mt-2"><PrintButton /></div>

      <section aria-label="Revenue" className="mt-4">
        <h3 className="font-semibold text-text-primary">Revenue</h3>
        {r.revenue.invoiced == null || r.revenue.received == null || r.revenue.receivedExTax == null ? (
          <p>{unavailableText('MIXED_CURRENCY')}</p>
        ) : (
          <>
            <p>Invoiced (before tax): {formatMoney(r.revenue.invoiced, r.revenue.currency)}</p>
            <p>
              Received: {formatMoney(r.revenue.received, r.revenue.currency)} with tax,{' '}
              {formatMoney(r.revenue.receivedExTax, r.revenue.currency)} without
            </p>
            <p className="text-text-meta">Tax is not counted as revenue.</p>
          </>
        )}
      </section>

      <table aria-label="Costs" className="mt-4 w-full">
        <thead>
          <tr className="border-b border-border text-left">
            <th className="py-1">Cost</th>
            <th className="py-1 text-right">Estimated</th>
            <th className="py-1 text-right">Actual</th>
            <th className="py-1 text-right">Difference</th>
          </tr>
        </thead>
        <tbody>
          {r.costs.map((c) => (
            <tr key={c.kind} className="border-b border-border">
              <td className="py-1">
                <span>{KIND_LABELS[c.kind]}</span>
                {c.overEstimate && <span className="ml-2 rounded bg-warning-tint px-1.5 text-xs">Over estimate</span>}
              </td>
              <td className="py-1 text-right">{c.estimated == null ? <span className="text-text-meta">no estimate</span> : inr(c.estimated)}</td>
              <td className="py-1 text-right">
                {c.actual == null ? <span className="text-text-meta">no comparison until the rate is set</span> : inr(c.actual)}
              </td>
              <td className="py-1 text-right">{inr(c.difference)}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <p className="mt-2">
        AI cost: {formatMoney(r.aiCostUsd, 'USD')}
        {r.rate ? ` at ₹${r.rate} per dollar` : ' (the exchange rate is not set)'}. Total actual cost: {inr(r.actualCostTotal)}.
      </p>

      <section aria-label="Margin" className="mt-4">
        {r.marginUnavailable ? (
          <p>{unavailableText(r.marginUnavailable, r.revenue.currency)}</p>
        ) : (
          <>
            <p>Margin on invoiced revenue: {marginText(r.marginInvoiced, r.marginInvoicedPercent, (v) => inr(v))}</p>
            <p>Margin on received revenue: {marginText(r.marginReceived, r.marginReceivedPercent, (v) => inr(v))}</p>
          </>
        )}
      </section>

      <div className="no-print">
        <EstimatesForm orgId={org.id} projectId={projectId} />
        <CostEntries orgId={org.id} projectId={projectId} />
      </div>
    </section>
  )
}
