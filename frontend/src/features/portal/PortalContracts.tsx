import { useState } from 'react'
import { formatMoney, STATUS_LABELS } from '../commercial/moneyFormat'
import { fieldClass, formatDate } from '../crm/crmFormat'
import { errorText } from '../crm/useCrm'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { useDecideContract, usePortalContracts, type PortalContract } from './usePortalBilling'

/** A project's contracts in the portal: read the terms and milestones, then accept or ask for changes. */
export function PortalContracts({ clientId, projectId }: { clientId: string; projectId: string }) {
  const contracts = usePortalContracts(clientId, projectId)
  if (!contracts.data || contracts.data.length === 0) return null
  return (
    <section aria-label="Contracts" className="mt-8">
      <h2 className="text-lg font-semibold text-text-primary">Contracts</h2>
      {contracts.data.map((c) => <ContractCard key={c.id} clientId={clientId} projectId={projectId} contract={c} />)}
    </section>
  )
}

function ContractCard({ clientId, projectId, contract: c }: { clientId: string; projectId: string; contract: PortalContract }) {
  const decide = useDecideContract(clientId, projectId)
  const [asking, setAsking] = useState(false)
  const [comment, setComment] = useState('')
  const number = c.number ?? 0

  return (
    <article className="mt-3 rounded-lg border border-border bg-surface p-4">
      <h3 className="font-semibold">
        Contract {c.number}: {c.title}
        <span className="ml-2 rounded bg-surface-high px-1.5 text-xs font-normal">{STATUS_LABELS[c.status]}</span>
      </h3>
      <p className="mt-1 text-text-meta">{formatMoney(c.total, c.currency)} before tax</p>
      <dl className="mt-3 flex flex-col gap-2">
        <div><dt className="font-medium">Ownership</dt><dd className="whitespace-pre-wrap">{c.ownershipTerms}</dd></div>
        <div><dt className="font-medium">Confidentiality</dt><dd className="whitespace-pre-wrap">{c.confidentialityTerms}</dd></div>
        <div><dt className="font-medium">Payment</dt><dd className="whitespace-pre-wrap">{c.paymentTerms}</dd></div>
      </dl>
      <h4 className="mt-3 font-medium">Payment milestones</h4>
      <ul className="pl-4">
        {c.milestones.map((m) => (
          <li key={m.position}>
            {m.position}. {m.title}: {formatMoney(m.amount, c.currency)}{m.dueOn && `, due ${formatDate(m.dueOn)}`}{m.dueNote && `, ${m.dueNote}`}
          </li>
        ))}
      </ul>
      {c.decidedAt && (
        <p className="mt-3 text-text-meta">
          {STATUS_LABELS[c.status]} by {c.decidedByName} on {formatDate(c.decidedAt)}{c.decisionComment && `: ${c.decisionComment}`}
        </p>
      )}
      {c.status === 'SENT' && !asking && (
        <div className="mt-3 flex gap-2">
          <button type="button" className={primaryButton} disabled={decide.isPending}
            onClick={() => decide.mutate({ contractId: c.id, decision: 'ACCEPT', number })}>Accept contract</button>
          <button type="button" className={quietButton} onClick={() => setAsking(true)}>Ask for changes</button>
        </div>
      )}
      {c.status === 'SENT' && asking && (
        <div className="mt-3 flex flex-col gap-2">
          <textarea aria-label="What needs to change" className={fieldClass} rows={3} maxLength={4000} value={comment}
            onChange={(e) => setComment(e.target.value)} />
          <div className="flex gap-2">
            <button type="button" className={primaryButton} disabled={decide.isPending || !comment.trim()}
              onClick={() => decide.mutate({ contractId: c.id, decision: 'REQUEST_CHANGES', number, comment: comment.trim() })}>
              Send request
            </button>
            <button type="button" className={quietButton} onClick={() => setAsking(false)}>Back</button>
          </div>
        </div>
      )}
      {decide.error && <p role="alert" className="mt-2 text-error-text">{errorText(decide.error, 'Your decision wasn’t saved. Try again.')}</p>}
    </article>
  )
}
