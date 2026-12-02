import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { formatMoney, round2, STATUS_LABELS } from '../commercial/moneyFormat'
import { fieldClass, labelClass } from '../crm/crmFormat'
import { errorText } from '../crm/useCrm'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useContractAction, useContracts, useInvoiceMilestone, useSaveContract, type Contract } from '../billing/useBilling'
import type { ScopeVersion } from './useClientWork'

/** The project's contracts: drafted by Owner or Admin, sent and withdrawn by the Owner, accepted by the client. */
export function ContractList({ orgId, projectId, scopes }: { orgId: string; projectId: string; scopes: ScopeVersion[] }) {
  const { can } = useCurrentOrg()
  const owner = can('APPROVE_COMMERCIAL')
  const contracts = useContracts(orgId, { projectId })
  const action = useContractAction(orgId)
  const invoiceMilestone = useInvoiceMilestone(orgId)
  const [editing, setEditing] = useState<Contract | 'new' | null>(null)
  const approved = scopes.filter((s) => s.status === 'APPROVED')

  return (
    <section aria-label="Contracts" className="mt-8">
      <div className="mb-2 flex flex-wrap items-center justify-between gap-3">
        <h3 className="font-semibold text-text-primary">Contracts</h3>
        {editing === null && (
          <button type="button" className={quietButton} disabled={approved.length === 0}
            title={approved.length === 0 ? 'The client must approve a scope version first' : undefined}
            onClick={() => setEditing('new')}>New contract</button>
        )}
      </div>
      {editing !== null && (
        <ContractForm orgId={orgId} projectId={projectId} approved={approved} contract={editing === 'new' ? null : editing}
          onDone={() => setEditing(null)} />
      )}
      {(contracts.data ?? []).length === 0 ? (
        <p className="text-text-meta">No contracts yet.</p>
      ) : (
        <ul className="divide-y divide-border border-y border-border">
          {contracts.data!.map((c) => (
            <li key={c.id} className="py-2">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span>
                  <span className="font-medium text-text-primary">{c.title}</span>
                  {c.number && <span className="ml-2 text-text-meta">Contract {c.number}</span>}
                  <span className="ml-2 rounded bg-surface px-1.5 text-xs">{STATUS_LABELS[c.status]}</span>
                  <span className="ml-2 text-text-meta">{formatMoney(c.total, c.currency)} before tax</span>
                </span>
                <span className="flex flex-wrap gap-1">
                  {c.status === 'DRAFT' && (
                    <>
                      <button type="button" className={quietButton} onClick={() => setEditing(c)}>Edit</button>
                      <button type="button" className={quietButton} onClick={() => action.mutate({ id: c.id, action: 'delete' })}>Delete</button>
                      {owner && (
                        <button type="button" className={primaryButton} onClick={() => action.mutate({ id: c.id, action: 'send' })}>Send to client</button>
                      )}
                    </>
                  )}
                  {c.status === 'SENT' && owner && (
                    <button type="button" className={quietButton} onClick={() => action.mutate({ id: c.id, action: 'withdraw' })}>Withdraw</button>
                  )}
                </span>
              </div>
              {c.decisionComment && <p className="mt-1 text-text-meta">{c.decidedByName}: {c.decisionComment}</p>}
              <ul className="mt-1 pl-4">
                {c.milestones.map((m) => (
                  <li key={m.id} className="flex flex-wrap items-center justify-between gap-2 py-0.5">
                    <span>{m.position}. {m.title}: {formatMoney(m.amount, c.currency)}{m.dueNote && `, ${m.dueNote}`}</span>
                    {m.invoiceId ? (
                      <Link to={`/orgs/${orgId}/billing/invoices/${m.invoiceId}`}>View invoice</Link>
                    ) : c.status === 'ACCEPTED' ? (
                      <button type="button" className={quietButton}
                        onClick={() => invoiceMilestone.mutate({ contractId: c.id, milestoneId: m.id })}>Create invoice</button>
                    ) : null}
                  </li>
                ))}
              </ul>
            </li>
          ))}
        </ul>
      )}
      {(action.error || invoiceMilestone.error) && (
        <p role="alert" className="mt-2 text-error-text">{errorText(action.error ?? invoiceMilestone.error, 'That didn’t work. Try again.')}</p>
      )}
    </section>
  )
}

type MilestoneDraft = { title: string; amount: string; dueNote: string }

function ContractForm({ orgId, projectId, approved, contract, onDone }: {
  orgId: string
  projectId: string
  approved: ScopeVersion[]
  contract: Contract | null
  onDone: () => void
}) {
  const save = useSaveContract(orgId)
  const [title, setTitle] = useState(contract?.title ?? '')
  const [scopeVersionId, setScopeVersionId] = useState(contract?.scopeVersionId ?? approved[0]?.id ?? '')
  const [ownership, setOwnership] = useState(contract?.ownershipTerms ?? '')
  const [confidentiality, setConfidentiality] = useState(contract?.confidentialityTerms ?? '')
  const [payment, setPayment] = useState(contract?.paymentTerms ?? '')
  const [milestones, setMilestones] = useState<MilestoneDraft[]>(
    contract ? contract.milestones.map((m) => ({ title: m.title, amount: m.amount, dueNote: m.dueNote ?? '' })) : [{ title: '', amount: '', dueNote: '' }],
  )
  const total = round2(milestones.reduce((sum, m) => sum + (Number(m.amount) || 0), 0))
  const set = (i: number, patch: Partial<MilestoneDraft>) => setMilestones(milestones.map((m, j) => (j === i ? { ...m, ...patch } : m)))

  function submit(event: FormEvent) {
    event.preventDefault()
    const fields = {
      scopeVersionId,
      title: title.trim(),
      currency: 'INR',
      ownershipTerms: ownership || null,
      confidentialityTerms: confidentiality || null,
      paymentTerms: payment || null,
      milestones: milestones.filter((m) => m.title.trim()).map((m) => ({ title: m.title.trim(), amount: m.amount, dueNote: m.dueNote || null })),
    }
    save.mutate(contract ? { id: contract.id, edit: { ...fields, version: contract.version } } : { create: { ...fields, projectId } },
      { onSuccess: onDone })
  }

  return (
    <form aria-label={contract ? 'Edit contract' : 'New contract'} className="mb-4 flex flex-col gap-3 rounded-md border border-border p-3" onSubmit={submit}>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Title</span>
        <input className={fieldClass} maxLength={200} value={title} onChange={(e) => setTitle(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Agreed scope</span>
        <select className={fieldClass} value={scopeVersionId} onChange={(e) => setScopeVersionId(e.target.value)}>
          {approved.map((s) => <option key={s.id} value={s.id}>Scope version {s.number}</option>)}
        </select>
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Ownership terms</span>
        <textarea className={fieldClass} rows={2} maxLength={20000} value={ownership} onChange={(e) => setOwnership(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Confidentiality terms</span>
        <textarea className={fieldClass} rows={2} maxLength={20000} value={confidentiality} onChange={(e) => setConfidentiality(e.target.value)} />
      </label>
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Payment terms</span>
        <textarea className={fieldClass} rows={2} maxLength={20000} value={payment} onChange={(e) => setPayment(e.target.value)} />
      </label>
      <fieldset className="flex flex-col gap-2">
        <legend className={labelClass}>Payment milestones (before tax)</legend>
        {milestones.map((m, i) => (
          <div key={i} className="grid grid-cols-[1fr_8rem_1fr_auto] gap-2">
            <input aria-label={`Milestone ${i + 1} title`} className={fieldClass} maxLength={200} value={m.title} onChange={(e) => set(i, { title: e.target.value })} />
            <input aria-label={`Milestone ${i + 1} amount`} className={fieldClass} inputMode="decimal" value={m.amount} onChange={(e) => set(i, { amount: e.target.value })} />
            <input aria-label={`Milestone ${i + 1} due when`} className={fieldClass} maxLength={200} value={m.dueNote} onChange={(e) => set(i, { dueNote: e.target.value })} />
            <button type="button" className={quietButton} disabled={milestones.length === 1} onClick={() => setMilestones(milestones.filter((_, j) => j !== i))}>Remove</button>
          </div>
        ))}
        <div>
          <button type="button" className={quietButton} disabled={milestones.length >= 50}
            onClick={() => setMilestones([...milestones, { title: '', amount: '', dueNote: '' }])}>Add milestone</button>
        </div>
        <p className="font-medium">Total before tax: {formatMoney(total, 'INR')}</p>
      </fieldset>
      <div className="flex gap-2">
        <button type="submit" className={primaryButton} disabled={save.isPending || !title.trim() || !scopeVersionId}>Save draft</button>
        <button type="button" className={quietButton} onClick={onDone}>Cancel</button>
      </div>
      {save.error && <p role="alert" className="text-error-text">{errorText(save.error, 'The contract wasn’t saved. Try again.')}</p>}
    </form>
  )
}
