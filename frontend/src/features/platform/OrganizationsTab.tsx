import { useState } from 'react'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { OrganizationPanel } from './OrganizationPanel'
import {
  STATUSES,
  STATUS_LABELS,
  usePlatformOrganizations,
  usePlatformPlans,
  type PlatformOrganization,
  type Status,
} from './usePlatform'

const selectClass = 'rounded-md border border-border bg-surface-low px-2 py-1.5 text-sm text-text-primary'
const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeZone: 'Asia/Kolkata' })
const HEADINGS = ['Organization', 'Owner', 'Plan', 'Status', 'Trial ends', 'Members', 'Projects', 'Runs this month',
  'Storage', 'Integrations', 'AI this month', '']

const statusLabel = (status: string) => STATUS_LABELS[status as Status] ?? status

function OrganizationRow({ org, onChange }: { org: PlatformOrganization; onChange(): void }) {
  const usage = org.usage
  const cells = [
    org.planKey,
    statusLabel(org.status),
    org.trialEndsAt ? dateFormat.format(new Date(org.trialEndsAt)) : '—',
    `${usage.members} (${usage.pendingInvites} invited)`,
    String(usage.projects),
    String(usage.agentRunsThisMonth),
    `${usage.storageMb} MB`,
    String(usage.integrations),
    `$${Number(usage.aiCostUsdThisMonth).toFixed(2)}`,
  ]
  return (
    <tr className="border-b border-hairline align-top last:border-b-0">
      <th scope="row" className="px-3 py-3 text-left font-medium text-text-primary">
        {org.name}
        <span className="block font-mono text-xs font-normal text-text-meta">{org.slug}</span>
      </th>
      <td className="px-3 py-3">
        {org.owners.length === 0
          ? '—'
          : org.owners.map((owner) => (
              <span key={owner.email} className="block">
                {owner.name ?? 'No name'} <span className="text-text-meta">{owner.email}</span>
              </span>
            ))}
      </td>
      {cells.map((cell, index) => (
        <td key={index} className="px-3 py-3 whitespace-nowrap">
          {cell}
        </td>
      ))}
      <td className="px-3 py-3">
        <button type="button" aria-label={`Change ${org.name}`} className="text-sm font-medium text-primary" onClick={onChange}>
          Change
        </button>
      </td>
    </tr>
  )
}

export function OrganizationsTab() {
  const [status, setStatus] = useState('')
  const [plan, setPlan] = useState('')
  const [openId, setOpenId] = useState<string | null>(null)
  const organizations = usePlatformOrganizations(status, plan)
  const plans = usePlatformPlans()
  const open = organizations.data?.find((org) => org.organizationId === openId)

  return (
    <section>
      <div className="mb-4 flex flex-wrap gap-4">
        <label className="flex items-center gap-2 text-sm">
          Status
          <select className={selectClass} value={status} onChange={(event) => setStatus(event.target.value)}>
            <option value="">All</option>
            {STATUSES.map((value) => (
              <option key={value} value={value}>
                {STATUS_LABELS[value]}
              </option>
            ))}
          </select>
        </label>
        <label className="flex items-center gap-2 text-sm">
          Plan
          <select className={selectClass} value={plan} onChange={(event) => setPlan(event.target.value)}>
            <option value="">All</option>
            {(plans.data ?? []).map((row) => (
              <option key={row.key} value={row.key}>
                {row.name}
              </option>
            ))}
          </select>
        </label>
      </div>

      {organizations.isPending ? (
        <LoadingState label="Loading organizations" />
      ) : !organizations.data ? (
        <InlineAlert title="Organizations didn’t load" description="Check your connection, then try again." />
      ) : organizations.data.length === 0 ? (
        <p className="text-sm text-text-meta">No organizations match.</p>
      ) : (
        <div className="overflow-x-auto rounded-lg border border-border bg-surface">
          <table aria-label="Organizations" className="w-full text-left text-sm">
            <thead className="border-b border-border text-xs text-text-meta">
              <tr>
                {HEADINGS.map((heading, index) => (
                  <th key={index} scope="col" className="px-3 py-2.5 font-medium whitespace-nowrap">
                    {heading}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {organizations.data.map((org) => (
                <OrganizationRow key={org.organizationId} org={org} onChange={() => setOpenId(org.organizationId)} />
              ))}
            </tbody>
          </table>
        </div>
      )}

      {open && <OrganizationPanel org={open} plans={plans.data ?? []} onClose={() => setOpenId(null)} />}
    </section>
  )
}
