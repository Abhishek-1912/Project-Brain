import { Link } from 'react-router-dom'
import { formatDate } from '../crm/crmFormat'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useClientDecisions } from './useClientWork'

/** On My reviews, for Owners and Admins: scope changes asked for and release problems from the last 30 days. */
const DECISION_LABELS: Record<string, string> = {
  SCOPE_CHANGES: 'Changes asked for: ',
  RELEASE_PROBLEM: 'Problem reported: ',
  CONTRACT_CHANGES: 'Contract changes asked for: ',
  ONLINE_PAYMENT: 'Paid online: ',
}

export function ClientDecisionsSection({ orgId }: { orgId: string }) {
  const { can } = useCurrentOrg()
  const allowed = can('MANAGE_CRM')
  const decisions = useClientDecisions(orgId, allowed)
  if (!allowed || !decisions.data || decisions.data.length === 0) return null

  return (
    <section aria-label="Client decisions" className="mt-8">
      <h2 className="text-lg font-semibold text-text-primary">Client decisions</h2>
      <p className="mt-1 mb-4 text-sm">Scope and contract changes asked for, release problems and online payments in the last 30 days.</p>
      <ul className="rounded-lg border border-border bg-surface text-sm">
        {decisions.data.map((d) => (
          <li key={`${d.type}-${d.projectId}-${d.decidedAt}`} className="border-b border-hairline px-4 py-3 last:border-b-0">
            <Link to={`/orgs/${orgId}/projects/${d.projectId}/client`} className="font-medium">
              {DECISION_LABELS[d.type] ?? ''}{d.title}
            </Link>
            <p className="mt-1 text-xs text-text-meta">
              {d.clientName}, {d.projectName}, {formatDate(d.decidedAt)}
            </p>
          </li>
        ))}
      </ul>
    </section>
  )
}
