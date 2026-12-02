import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ErrorState } from '../../components/ErrorState'
import { LoadingState } from '../../components/LoadingState'
import { AuditTab } from './AuditTab'
import { OrganizationsTab } from './OrganizationsTab'
import { PlansTab } from './PlansTab'
import { SettingsTab } from './SettingsTab'
import { usePlatformMe } from './usePlatform'

const TABS = ['Organizations', 'Plans', 'Settings', 'Audit'] as const
type Tab = (typeof TABS)[number]

/** The operator's console. Anyone else sees the same answer as for a page that does not exist. */
export function PlatformPage() {
  const me = usePlatformMe()
  const [tab, setTab] = useState<Tab>('Organizations')

  if (me.isPending) return <LoadingState label="Loading" />
  if (me.error) {
    return <ErrorState title="The console didn’t load" description="Check your connection, then try again." />
  }
  if (!me.data) {
    return (
      <ErrorState
        title="Not found."
        description="This address doesn’t match a page in Project Brain."
        action={<Link to="/">Go to your organizations</Link>}
      />
    )
  }

  return (
    <main className="min-h-svh bg-surface-dim px-4 py-8 md:px-10 md:py-10">
      <p className="text-sm font-semibold text-primary">Project Brain</p>
      <header className="mt-2 mb-6 flex flex-wrap items-baseline justify-between gap-3">
        <h1 className="text-3xl font-semibold tracking-tight text-text-primary">Platform console</h1>
        <Link to="/" className="text-sm">
          Back to your organizations
        </Link>
      </header>
      <div role="tablist" aria-label="Console sections" className="mb-6 flex flex-wrap gap-1 border-b border-border">
        {TABS.map((name) => (
          <button
            key={name}
            type="button"
            role="tab"
            aria-selected={tab === name}
            className={`-mb-px border-b-2 px-3 py-2 text-sm ${
              tab === name ? 'border-primary font-medium text-text-primary' : 'border-transparent text-text-secondary hover:text-text-primary'
            }`}
            onClick={() => setTab(name)}
          >
            {name}
          </button>
        ))}
      </div>
      <div role="tabpanel" aria-label={tab}>
        {tab === 'Organizations' && <OrganizationsTab />}
        {tab === 'Plans' && <PlansTab />}
        {tab === 'Settings' && <SettingsTab />}
        {tab === 'Audit' && <AuditTab />}
      </div>
    </main>
  )
}
