import { useState } from 'react'
import { InlineAlert } from '../../components/InlineAlert'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { ExchangeRateStrip } from './ExchangeRateStrip'
import { MonthsReport } from './MonthsReport'
import { ProjectsReport } from './ProjectsReport'

type Tab = 'projects' | 'months'

/** Reports for Owner and Admin: projects ranked by margin, and the last 12 months. */
export function ReportsPage() {
  const { org, can } = useCurrentOrg()
  const [tab, setTab] = useState<Tab>('projects')
  if (!can('MANAGE_COMMERCIAL')) {
    return <InlineAlert title="Only Owners and Admins can see reports" description="Ask your Owner." />
  }
  const tabClass = (name: Tab) =>
    `rounded-md px-3 py-1.5 text-sm ${tab === name ? 'bg-primary-dim font-medium text-text-primary' : 'text-text-secondary hover:bg-surface'}`
  return (
    <section>
      <h2 className="mb-3 text-xl font-semibold text-text-primary">Reports</h2>
      <ExchangeRateStrip orgId={org.id} />
      <div role="tablist" aria-label="Report" className="mb-4 flex gap-2">
        <button type="button" role="tab" aria-selected={tab === 'projects'} className={tabClass('projects')} onClick={() => setTab('projects')}>
          Projects
        </button>
        <button type="button" role="tab" aria-selected={tab === 'months'} className={tabClass('months')} onClick={() => setTab('months')}>
          Months
        </button>
      </div>
      {tab === 'projects' ? <ProjectsReport orgId={org.id} /> : <MonthsReport orgId={org.id} />}
    </section>
  )
}
