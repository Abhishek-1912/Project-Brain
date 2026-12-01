import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { LoadingState } from '../../components/LoadingState'
import { fieldClass, labelClass } from '../crm/crmFormat'
import { errorText } from '../crm/useCrm'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton } from '../requirements/TestModeBanner'
import { useBillingSettings, usePaymentGateway, useSaveBillingSettings, type BillingSettings } from './useBilling'

/** Seller details shown on documents. Admins can read; only the Owner edits. */
export function BillingSettingsPage() {
  const { org } = useCurrentOrg()
  const settings = useBillingSettings(org.id)
  const gateway = usePaymentGateway(org.id)
  return (
    <section className="text-sm">
      <Link to={`/orgs/${org.id}/billing/invoices`}>Back to invoices</Link>
      <h2 className="mt-2 text-xl font-semibold text-text-primary">Billing settings</h2>
      {gateway.data && (
        <p className="mt-2">
          {gateway.data.configured ? `Online payment: set up (${gateway.data.name})` : 'Online payment: not set up'}
        </p>
      )}
      {settings.data ? <SettingsForm key={settings.data.version} orgId={org.id} settings={settings.data} /> : <LoadingState label="Loading settings" />}
    </section>
  )
}

function SettingsForm({ orgId, settings }: { orgId: string; settings: BillingSettings }) {
  const { can } = useCurrentOrg()
  const owner = can('APPROVE_COMMERCIAL')
  const save = useSaveBillingSettings(orgId)
  const [form, setForm] = useState({
    legalName: settings.legalName ?? '',
    address: settings.address ?? '',
    taxId: settings.taxId ?? '',
    paymentInstructions: settings.paymentInstructions ?? '',
    defaultTaxLabel: settings.defaultTaxLabel ?? '',
    defaultTaxPercent: settings.defaultTaxPercent ?? '',
    paymentTermsDays: String(settings.paymentTermsDays),
  })
  const field = (key: keyof typeof form, label: string, multiline = false) => (
    <label className="flex flex-col gap-1">
      <span className={labelClass}>{label}</span>
      {multiline ? (
        <textarea className={fieldClass} rows={3} disabled={!owner} value={form[key]} onChange={(e) => setForm({ ...form, [key]: e.target.value })} />
      ) : (
        <input className={fieldClass} disabled={!owner} value={form[key]} onChange={(e) => setForm({ ...form, [key]: e.target.value })} />
      )}
    </label>
  )

  function submit(event: FormEvent) {
    event.preventDefault()
    save.mutate({
      legalName: form.legalName || null,
      address: form.address || null,
      taxId: form.taxId || null,
      paymentInstructions: form.paymentInstructions || null,
      defaultCurrency: settings.defaultCurrency,
      defaultTaxLabel: form.defaultTaxLabel || null,
      defaultTaxPercent: form.defaultTaxPercent || null,
      paymentTermsDays: Number(form.paymentTermsDays) || 0,
      version: settings.version,
    })
  }

  return (
    <form aria-label="Billing settings" className="mt-4 flex max-w-xl flex-col gap-3" onSubmit={submit}>
      {field('legalName', 'Legal name')}
      {field('address', 'Address', true)}
      {field('taxId', 'Tax id (for example GSTIN)')}
      {field('paymentInstructions', 'Payment instructions (shown on invoices)', true)}
      {field('defaultTaxLabel', 'Default tax label')}
      {field('defaultTaxPercent', 'Default tax percent')}
      {field('paymentTermsDays', 'Payment terms (days)')}
      {owner ? (
        <div><button type="submit" className={primaryButton} disabled={save.isPending}>Save settings</button></div>
      ) : (
        <p className="text-text-meta">Only the Owner can change these.</p>
      )}
      {save.error && <p role="alert" className="text-error-text">{errorText(save.error, 'The settings weren’t saved.')}</p>}
    </form>
  )
}
