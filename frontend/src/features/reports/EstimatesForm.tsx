import { useState, type FormEvent } from 'react'
import { fieldClass, labelClass } from '../crm/crmFormat'
import { errorText } from '../crm/useCrm'
import { primaryButton } from '../requirements/TestModeBanner'
import { useEstimates, useSaveEstimates, type Estimates } from './useReports'

/** What the developer expected each kind of cost to be, in rupees. Any of the three may be left empty. */
export function EstimatesForm({ orgId, projectId }: { orgId: string; projectId: string }) {
  const estimates = useEstimates(orgId, projectId)
  if (!estimates.data) return null
  return <EstimatesFields key={estimates.data.version} orgId={orgId} projectId={projectId} estimates={estimates.data} />
}

function EstimatesFields({ orgId, projectId, estimates }: { orgId: string; projectId: string; estimates: Estimates }) {
  const save = useSaveEstimates(orgId, projectId)
  const [developer, setDeveloper] = useState(estimates.developer ?? '')
  const [infrastructure, setInfrastructure] = useState(estimates.infrastructure ?? '')
  const [ai, setAi] = useState(estimates.ai ?? '')

  function submit(event: FormEvent) {
    event.preventDefault()
    save.mutate({
      ...(developer.trim() ? { developer: developer.trim() } : {}),
      ...(infrastructure.trim() ? { infrastructure: infrastructure.trim() } : {}),
      ...(ai.trim() ? { ai: ai.trim() } : {}),
      version: estimates.version,
    })
  }

  const field = (label: string, value: string, set: (v: string) => void) => (
    <label className="flex flex-col gap-1">
      <span className={labelClass}>{label}</span>
      <input className={fieldClass} inputMode="decimal" value={value} onChange={(e) => set(e.target.value)} />
    </label>
  )

  return (
    <form aria-label="Estimates" className="mt-6 flex flex-wrap items-end gap-3 text-sm" onSubmit={submit}>
      {field('Developer estimate', developer, setDeveloper)}
      {field('Infrastructure estimate', infrastructure, setInfrastructure)}
      {field('AI estimate', ai, setAi)}
      <button type="submit" className={primaryButton} disabled={save.isPending}>Save estimates</button>
      {save.error && <p role="alert" className="w-full text-error-text">{errorText(save.error, 'The estimates weren’t saved.')}</p>}
    </form>
  )
}
