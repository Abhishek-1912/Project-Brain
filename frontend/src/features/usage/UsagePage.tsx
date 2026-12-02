import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { RUN_STATUS } from '../agentRuns/useAgentRuns'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { BudgetForm } from './BudgetForm'
import { useUsage, type UsageReport } from './useUsage'

const timeFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

const RUN_TYPES: Record<UsageReport['recentRuns'][number]['runType'], string> = {
  ANALYSIS: 'Requirement analysis',
  STORIES: 'Stories',
  ARCHITECTURE: 'Architecture',
  AGENT: 'Agent',
  CONTRACT_DRAFT: 'Contract draft',
  RELEASE_NOTES: 'Release notes',
  REQUIREMENTS: 'Requirement inventory',
}

const count = (value: number) => value.toLocaleString('en-US')
const dollars = (value: number) => `$${value.toFixed(2)}`
/** How long a coding worker ran. Other runs have none. */
const workerTime = (seconds: number | undefined) =>
  !seconds ? '—' : seconds < 60 ? `${seconds} s` : `${Math.floor(seconds / 60)} min ${seconds % 60} s`
/** Small amounts need more places than two. */
const cost = (value: number) => `$${value.toFixed(4)}`

function Meter({ label, used, limit, text }: { label: string; used: number; limit: number; text: string }) {
  return (
    <div>
      <p className="text-sm font-medium text-text-primary">{text}</p>
      <progress aria-label={label} className="mt-1 h-2 w-full" max={limit || 1} value={limit ? Math.min(used, limit) : 1} />
    </div>
  )
}

function Table({ title, headings, rows }: { title: string; headings: string[]; rows: { key: string; cells: string[] }[] }) {
  return (
    <div className="mt-8">
      <h3 className="mb-2 text-base font-semibold text-text-primary">{title}</h3>
      {rows.length === 0 ? (
        <p className="text-sm text-text-meta">Nothing yet.</p>
      ) : (
        <div className="overflow-x-auto rounded-lg border border-border bg-surface">
          <table aria-label={title} className="w-full text-left text-sm">
            <thead className="border-b border-border text-xs text-text-meta">
              <tr>
                {headings.map((heading) => (
                  <th key={heading} scope="col" className="px-4 py-2.5 font-medium">
                    {heading}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => (
                <tr key={row.key} className="border-b border-hairline last:border-b-0">
                  {row.cells.map((cell, index) => (
                    <td key={index} className="max-w-xs px-4 py-3 break-words">
                      {cell}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  )
}

export function UsagePage() {
  const { org, can } = useCurrentOrg()
  const allowed = can('VIEW_AUDIT')
  const usage = useUsage(org.id, allowed)
  const spendHeadings = ['This month', 'Tokens this month', 'All time', 'Tokens all time']
  const spend = (row: UsageReport['byProject'][number] | UsageReport['byAgent'][number]) => [
    cost(row.monthCostUsd),
    count(row.monthTokens),
    cost(row.totalCostUsd),
    count(row.totalTokens),
  ]

  if (!allowed) {
    return <InlineAlert title="Usage is for Owners and Admins" description="Ask an Owner or Admin about AI spending." />
  }
  if (usage.isPending) return <LoadingState label="Loading usage" />
  if (!usage.data) {
    return <InlineAlert title="Usage didn’t load" description="Check your connection, then try again." />
  }
  const report = usage.data

  return (
    <section>
      <h2 className="text-lg font-semibold text-text-primary">Usage</h2>
      <p className="mt-1 mb-4 max-w-prose text-sm leading-6">
        AI spending this month (UTC) against the budget. Free models cost $0, so the token limit is what holds them.
      </p>
      {report.warning && (
        <p role="status" className="mb-4 rounded-md bg-warning-tint px-3 py-2 text-sm text-text-primary">
          {report.blocked
            ? 'The monthly AI budget is used up. New AI work is refused until the Owner raises it.'
            : `This month’s AI spending has reached ${report.budget.warnPercent}% of the budget.`}
        </p>
      )}
      <div className="grid max-w-xl gap-4">
        <Meter
          label="Dollars used"
          used={report.month.costUsd}
          limit={report.budget.monthlyLimitUsd}
          text={`${dollars(report.month.costUsd)} of ${dollars(report.budget.monthlyLimitUsd)}`}
        />
        <Meter
          label="Tokens used"
          used={report.month.tokens}
          limit={report.budget.monthlyTokenLimit}
          text={`${count(report.month.tokens)} of ${count(report.budget.monthlyTokenLimit)} tokens`}
        />
      </div>
      {can('EDIT_ORGANIZATION') && <BudgetForm orgId={org.id} budget={report.budget} />}
      <Table
        title="By project"
        headings={['Project', ...spendHeadings]}
        rows={report.byProject.map((row) => ({ key: row.projectId, cells: [row.name, ...spend(row)] }))}
      />
      <Table
        title="By agent"
        headings={['Agent', ...spendHeadings]}
        rows={report.byAgent.map((row) => ({ key: row.agentId, cells: [row.name, ...spend(row)] }))}
      />
      <Table
        title="Recent runs"
        headings={['Started', 'Kind', 'Agent', 'Model', 'Tokens', 'Cost', 'Worker time', 'Status']}
        rows={report.recentRuns.map((run) => ({
          key: run.runId,
          cells: [
            timeFormat.format(new Date(run.createdAt)),
            RUN_TYPES[run.runType],
            run.agentName ?? '—',
            run.model ?? '—',
            count(run.inputTokens + run.outputTokens),
            cost(run.costUsd),
            workerTime(run.workerSeconds),
            RUN_STATUS[run.status],
          ],
        }))}
      />
    </section>
  )
}
