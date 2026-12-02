import { useState, type FormEvent } from 'react'
import { fieldClass } from '../crm/crmFormat'
import { errorText } from '../crm/useCrm'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton } from '../requirements/TestModeBanner'
import { useExchangeRate, useSaveExchangeRate } from './useReports'

/** The one US dollar to rupee rate. Owner and Admin read it; only the Owner changes it. */
export function ExchangeRateStrip({ orgId }: { orgId: string }) {
  const { can } = useCurrentOrg()
  const rate = useExchangeRate(orgId)
  const save = useSaveExchangeRate(orgId)
  const [value, setValue] = useState('')
  if (!rate.data) return null
  const current = rate.data

  function submit(event: FormEvent) {
    event.preventDefault()
    save.mutate({ usdToInr: value.trim(), version: current.version }, { onSuccess: () => setValue('') })
  }

  return (
    <div className="mb-4 flex flex-wrap items-center gap-3 text-sm">
      <span>{current.usdToInr ? `Exchange rate: ₹${current.usdToInr} per US dollar` : 'Exchange rate not set'}</span>
      {can('APPROVE_COMMERCIAL') && (
        <form className="flex items-center gap-2" onSubmit={submit}>
          <input aria-label="Rupees per US dollar" className={`${fieldClass} w-28`} inputMode="decimal" value={value}
            onChange={(e) => setValue(e.target.value)} />
          <button type="submit" className={primaryButton} disabled={save.isPending || !value.trim()}>Save rate</button>
        </form>
      )}
      {save.error && <span role="alert" className="text-error-text">{errorText(save.error, 'The rate wasn’t saved.')}</span>}
    </div>
  )
}
