import { useState, type FormEvent } from 'react'
import { formatMoney } from '../commercial/moneyFormat'
import { fieldClass, formatDate, labelClass } from '../crm/crmFormat'
import { errorText } from '../crm/useCrm'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { hoursTimesRate } from './reportFormat'
import { useCostEntries, useDeleteCostEntry, useSaveCostEntry, type CostEntry } from './useReports'

const KINDS = { DEVELOPER: 'Developer', INFRASTRUCTURE: 'Infrastructure', OTHER: 'Other' } as const

/** A project's cost entries, newest first, with a form to add or edit one. Developer entries can use hours and a rate. */
export function CostEntries({ orgId, projectId }: { orgId: string; projectId: string }) {
  const entries = useCostEntries(orgId, projectId)
  const remove = useDeleteCostEntry(orgId)
  const [editing, setEditing] = useState<CostEntry | null>(null)

  return (
    <section aria-label="Cost entries" className="mt-6 text-sm">
      <h3 className="mb-2 font-semibold text-text-primary">Cost entries</h3>
      <CostEntryForm key={editing?.id ?? 'new'} orgId={orgId} projectId={projectId} editing={editing} onDone={() => setEditing(null)} />
      {(entries.data ?? []).length === 0 ? (
        <p className="mt-3 text-text-meta">No cost entries yet.</p>
      ) : (
        <ul aria-label="Cost entries" className="mt-3 divide-y divide-border border-y border-border">
          {entries.data!.map((e) => (
            <li key={e.id} className="flex flex-wrap items-center justify-between gap-2 py-2">
              <span>
                {KINDS[e.kind]}, {formatDate(e.incurredOn)}: {e.note}
                {e.hours && e.hourlyRate && (
                  <span className="ml-2 text-text-meta">
                    {Number(e.hours)} h × ₹{Number(e.hourlyRate)}
                  </span>
                )}
              </span>
              <span className="flex items-center gap-2">
                {formatMoney(e.amount, 'INR')}
                <button type="button" className={quietButton} onClick={() => setEditing(e)}>Edit</button>
                <button type="button" className={quietButton} aria-label={`Delete ${e.note}`} disabled={remove.isPending}
                  onClick={() => remove.mutate(e.id)}>Delete</button>
              </span>
            </li>
          ))}
        </ul>
      )}
      {remove.error && <p role="alert" className="mt-2 text-error-text">{errorText(remove.error, 'The entry wasn’t deleted.')}</p>}
    </section>
  )
}

function CostEntryForm({ orgId, projectId, editing, onDone }: {
  orgId: string
  projectId: string
  editing: CostEntry | null
  onDone: () => void
}) {
  const save = useSaveCostEntry(orgId, projectId)
  const [date, setDate] = useState(editing?.incurredOn ?? new Date().toISOString().slice(0, 10))
  const [kind, setKind] = useState<CostEntry['kind']>(editing?.kind ?? 'DEVELOPER')
  const [note, setNote] = useState(editing?.note ?? '')
  const [amount, setAmount] = useState(editing && !editing.hours ? editing.amount : '')
  const [hours, setHours] = useState(editing?.hours ? String(Number(editing.hours)) : '')
  const [rate, setRate] = useState(editing?.hourlyRate ? String(Number(editing.hourlyRate)) : '')
  const worked = kind === 'DEVELOPER' ? hoursTimesRate(hours, rate) : null

  function submit(event: FormEvent) {
    event.preventDefault()
    const body = worked
      ? { incurredOn: date, kind, note: note.trim(), hours: hours.trim(), hourlyRate: rate.trim() }
      : { incurredOn: date, kind, note: note.trim(), ...(amount.trim() ? { amount: amount.trim() } : {}) }
    save.mutate(editing ? { id: editing.id, version: editing.version, body } : { body }, {
      onSuccess: () => {
        setNote('')
        setAmount('')
        setHours('')
        setRate('')
        onDone()
      },
    })
  }

  return (
    <form aria-label="Cost entry" className="flex flex-wrap items-end gap-2" onSubmit={submit}>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Date</span>
        <input type="date" className={fieldClass} value={date} onChange={(e) => setDate(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Kind</span>
        <select className={fieldClass} value={kind} onChange={(e) => setKind(e.target.value as CostEntry['kind'])}>
          {Object.entries(KINDS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Note</span>
        <input className={fieldClass} maxLength={200} value={note} onChange={(e) => setNote(e.target.value)} />
      </label>
      {kind === 'DEVELOPER' && (
        <>
          <label className="flex flex-col gap-1">
            <span className={labelClass}>Hours</span>
            <input className={`${fieldClass} w-24`} inputMode="decimal" value={hours} onChange={(e) => setHours(e.target.value)} />
          </label>
          <label className="flex flex-col gap-1">
            <span className={labelClass}>Hourly rate</span>
            <input className={`${fieldClass} w-28`} inputMode="decimal" value={rate} onChange={(e) => setRate(e.target.value)} />
          </label>
        </>
      )}
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Amount</span>
        <input className={`${fieldClass} w-32`} inputMode="decimal" disabled={worked !== null} value={worked ?? amount}
          onChange={(e) => setAmount(e.target.value)} />
      </label>
      <button type="submit" className={primaryButton} disabled={save.isPending || !note.trim()}>
        {editing ? 'Save entry' : 'Add entry'}
      </button>
      {editing && <button type="button" className={quietButton} onClick={onDone}>Cancel</button>}
      {save.error && <p role="alert" className="w-full text-error-text">{errorText(save.error, 'The entry wasn’t saved. Try again.')}</p>}
    </form>
  )
}
