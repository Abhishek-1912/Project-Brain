import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { usePlatformAudit, type PlatformAuditEvent } from './usePlatform'

const ACTIONS: Record<string, string> = {
  PLATFORM_ORGANIZATIONS_VIEWED: 'Opened the organization list',
  PLATFORM_SUBSCRIPTION_CHANGED: 'Changed a subscription',
  PLATFORM_PLAN_CHANGED: 'Changed a plan',
  PLATFORM_SETTINGS_CHANGED: 'Changed the settings',
}

const timeFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })

/** The server never sends a note; leaving one out here too keeps it off the screen if that ever changes. */
function details(metadata: PlatformAuditEvent['metadata']) {
  const parts = Object.entries(metadata ?? {})
    .filter(([key]) => key !== 'note')
    .map(([key, value]) => `${key}: ${typeof value === 'object' ? JSON.stringify(value) : String(value)}`)
  return parts.length ? parts.join(', ') : '—'
}

export function AuditTab() {
  const audit = usePlatformAudit()
  if (audit.isPending) return <LoadingState label="Loading the audit" />
  if (!audit.data) return <InlineAlert title="The audit didn’t load" description="Check your connection, then try again." />
  if (audit.data.length === 0) return <p className="text-sm text-text-meta">Nothing yet.</p>

  return (
    <div className="overflow-x-auto rounded-lg border border-border bg-surface">
      <table aria-label="Platform audit" className="w-full text-left text-sm">
        <thead className="border-b border-border text-xs text-text-meta">
          <tr>
            {['When', 'Who', 'What', 'Organization', 'Details'].map((heading) => (
              <th key={heading} scope="col" className="px-3 py-2.5 font-medium">
                {heading}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {audit.data.map((event) => (
            <tr key={event.id} className="border-b border-hairline align-top last:border-b-0">
              <td className="px-3 py-3 whitespace-nowrap">{timeFormat.format(new Date(event.createdAt))}</td>
              <td className="px-3 py-3">{event.actorEmail}</td>
              <td className="px-3 py-3">{ACTIONS[event.action] ?? event.action}</td>
              <td className="px-3 py-3 font-mono text-xs">{event.targetOrganizationId ?? '—'}</td>
              <td className="max-w-md px-3 py-3 break-words">{details(event.metadata)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
