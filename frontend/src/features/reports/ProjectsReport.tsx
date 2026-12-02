import { useState } from 'react'
import { Link } from 'react-router-dom'
import { LoadingState } from '../../components/LoadingState'
import { formatMoney } from '../commercial/moneyFormat'
import { marginText, unavailableText } from './reportFormat'
import { useProjectsReport, type ProjectReportRow } from './useReports'

/** Every project, ranked by margin on invoiced revenue. Projects whose margin cannot be shown sit in their own group. */
export function ProjectsReport({ orgId }: { orgId: string }) {
  const [activeOnly, setActiveOnly] = useState(true)
  const report = useProjectsReport(orgId, activeOnly)
  const rows = report.data?.rows ?? []
  const usable = rows.filter((r) => !r.marginUnavailable)
  const unavailable = rows.filter((r) => r.marginUnavailable)
  const money = (value: string, currency = 'INR') => formatMoney(value, currency)

  return (
    <section className="text-sm">
      <label className="mb-3 flex items-center gap-2">
        <input type="checkbox" checked={activeOnly} onChange={(e) => setActiveOnly(e.target.checked)} />
        Active only
      </label>
      {report.isPending ? (
        <LoadingState label="Loading projects" />
      ) : rows.length === 0 ? (
        <p className="text-text-meta">No project has revenue, costs or estimates yet.</p>
      ) : (
        <>
          <ul aria-label="Projects by margin" className="divide-y divide-border border-y border-border">
            {usable.map((r) => <ProjectItem key={r.projectId} orgId={orgId} row={r} money={money} />)}
          </ul>
          {unavailable.length > 0 && (
            <section aria-label="Margin not available" className="mt-6">
              <h3 className="mb-2 font-semibold text-text-primary">Margin not available</h3>
              <ul className="divide-y divide-border border-y border-border">
                {unavailable.map((r) => <ProjectItem key={r.projectId} orgId={orgId} row={r} money={money} />)}
              </ul>
            </section>
          )}
        </>
      )}
    </section>
  )
}

function ProjectItem({ orgId, row, money }: { orgId: string; row: ProjectReportRow; money: (v: string, c?: string) => string }) {
  return (
    <li className="flex flex-wrap items-center justify-between gap-2 py-2">
      <span>
        <Link to={`/orgs/${orgId}/reports/projects/${row.projectId}`} className="font-medium">{row.name}</Link>
        {row.clientName && <span className="ml-2 text-text-meta">{row.clientName}</span>}
        {row.status === 'ARCHIVED' && <span className="ml-2 rounded bg-surface px-1.5 text-xs">Archived</span>}
      </span>
      <span className="text-right">
        <span className="block">
          {row.revenueInvoiced != null && <>Invoiced {money(row.revenueInvoiced, row.currency)}, </>}
          cost {money(row.actualCost)}
        </span>
        {row.marginUnavailable ? (
          <span className="block text-text-meta">{unavailableText(row.marginUnavailable, row.currency)}</span>
        ) : (
          <span className="block font-medium">
            Margin {marginText(row.marginInvoiced, row.marginInvoicedPercent, (v) => money(v))}
          </span>
        )}
      </span>
    </li>
  )
}
