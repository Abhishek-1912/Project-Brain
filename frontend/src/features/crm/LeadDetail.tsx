import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { Dialog } from '../../components/Dialog'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { primaryButton, quietButton } from '../requirements/TestModeBanner'
import { FollowUpLog, OpportunityList } from './CrmParts'
import { fieldClass, labelClass } from './crmFormat'
import {
  errorText,
  LEAD_STATUS_LABELS,
  problemCode,
  useClients,
  useConvertLead,
  useLead,
  useUpdateLead,
  type Lead,
  type LeadStatus,
} from './useCrm'

export function LeadDetailPage() {
  const { org } = useCurrentOrg()
  const { leadId = '' } = useParams()
  const lead = useLead(org.id, leadId)
  const [converting, setConverting] = useState(false)

  if (lead.isPending) return <LoadingState label="Loading lead" />
  if (!lead.data) return <InlineAlert title="The lead didn’t load" description="Check your connection, then try again." />
  const { lead: current, opportunities, followUps } = lead.data
  const won = current.status === 'WON'

  return (
    <section>
      <div className="flex flex-wrap justify-between gap-3 text-sm">
        <Link to={`/orgs/${org.id}/crm/leads`}>Back to leads</Link>
        {won && current.clientId && <Link to={`/orgs/${org.id}/crm/clients/${current.clientId}`}>Open client</Link>}
      </div>
      <div className="mt-3 mb-4 flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold text-text-primary">{current.companyName}</h2>
        {!won && (
          <button type="button" className={primaryButton} onClick={() => setConverting(true)}>
            Convert to client
          </button>
        )}
      </div>
      <LeadForm key={current.version} orgId={org.id} lead={current} />
      <OpportunityList orgId={org.id} owner={{ leadId }} opportunities={opportunities} />
      <FollowUpLog orgId={org.id} owner={{ leadId }} followUps={followUps} />
      {converting && <ConvertLeadDialog orgId={org.id} lead={current} onClose={() => setConverting(false)} />}
    </section>
  )
}

function LeadForm({ orgId, lead }: { orgId: string; lead: Lead }) {
  const update = useUpdateLead(orgId, lead.id)
  const [form, setForm] = useState({
    companyName: lead.companyName,
    contactName: lead.contactName ?? '',
    email: lead.email ?? '',
    phone: lead.phone ?? '',
    source: lead.source ?? '',
    notes: lead.notes ?? '',
    status: lead.status,
    lostReason: lead.lostReason ?? '',
  })
  const [problem, setProblem] = useState<string | null>(null)
  const won = lead.status === 'WON'
  const set = (name: keyof typeof form) => (e: { target: { value: string } }) =>
    setForm((current) => ({ ...current, [name]: e.target.value }))

  function submit(event: FormEvent) {
    event.preventDefault()
    if (form.status === 'LOST' && !form.lostReason.trim()) {
      setProblem('Give a reason for losing this lead.')
      return
    }
    setProblem(null)
    update.mutate({ ...form, lostReason: form.status === 'LOST' ? form.lostReason : null, version: lead.version })
  }

  const text = (name: keyof typeof form, label: string, max: number) => (
    <label className="flex flex-col gap-1">
      <span className={labelClass}>{label}</span>
      <input className={fieldClass} maxLength={max} value={form[name]} onChange={set(name)} disabled={won} />
    </label>
  )

  return (
    <form className="grid gap-3 sm:grid-cols-2" noValidate onSubmit={submit}>
      {text('companyName', 'Company', 200)}
      {text('contactName', 'Contact name', 200)}
      {text('email', 'Email', 320)}
      {text('phone', 'Phone', 40)}
      {text('source', 'Source', 100)}
      <label className="flex flex-col gap-1">
        <span className={labelClass}>Status</span>
        <select className={fieldClass} value={form.status} onChange={set('status')} disabled={won}>
          {Object.entries(LEAD_STATUS_LABELS)
            .filter(([value]) => won || value !== 'WON')
            .map(([value, label]) => (
              <option key={value} value={value}>{label}</option>
            ))}
        </select>
      </label>
      {(form.status as LeadStatus) === 'LOST' && (
        <label className="flex flex-col gap-1 sm:col-span-2">
          <span className={labelClass}>Why was it lost?</span>
          <input className={fieldClass} maxLength={500} value={form.lostReason} onChange={set('lostReason')}
            aria-invalid={problem ? true : undefined} />
        </label>
      )}
      <label className="flex flex-col gap-1 sm:col-span-2">
        <span className={labelClass}>Notes</span>
        <textarea className={fieldClass} rows={3} maxLength={10000} value={form.notes} onChange={set('notes')} disabled={won} />
      </label>
      {!won && (
        <div className="sm:col-span-2">
          <button type="submit" className={primaryButton} disabled={update.isPending}>Save lead</button>
        </div>
      )}
      {(problem || update.error) && (
        <p role="alert" className="text-sm text-error-text sm:col-span-2">
          {problem ?? errorText(update.error, 'The lead wasn’t saved. Try again.')}
        </p>
      )}
    </form>
  )
}

/** Creates a client from the lead. When the name is taken, offers a new name or the existing client. */
function ConvertLeadDialog({ orgId, lead, onClose }: { orgId: string; lead: Lead; onClose(): void }) {
  const convert = useConvertLead(orgId, lead.id)
  const navigate = useNavigate()
  const clash = problemCode(convert.error) === 'CLIENT_NAME_TAKEN'
  const clients = useClients(orgId)
  const [choice, setChoice] = useState<'rename' | 'attach'>('rename')
  const [name, setName] = useState(lead.companyName)
  const [existing, setExisting] = useState('')

  function submit(event: FormEvent) {
    event.preventDefault()
    const body = clash && choice === 'attach' ? { existingClientId: existing } : { clientName: name.trim() }
    convert.mutate(body, { onSuccess: (client) => navigate(`/orgs/${orgId}/crm/clients/${client.id}`) })
  }

  return (
    <Dialog title="Convert to client" onClose={onClose}>
      <form className="mt-4 flex flex-col gap-3" onSubmit={submit}>
        <p className="text-sm">Its opportunities and follow-ups move to the new client, and its contact is added.</p>
        {clash && (
          <fieldset className="flex flex-col gap-1 text-sm">
            <legend className="sr-only">Name clash</legend>
            <label className="flex items-center gap-2">
              <input type="radio" name="clash" checked={choice === 'rename'} onChange={() => setChoice('rename')} />
              Use a different name
            </label>
            <label className="flex items-center gap-2">
              <input type="radio" name="clash" checked={choice === 'attach'} onChange={() => setChoice('attach')} />
              Add to existing client
            </label>
          </fieldset>
        )}
        {clash && choice === 'attach' ? (
          <label className="flex flex-col gap-1">
            <span className={labelClass}>Existing client</span>
            <select className={fieldClass} value={existing} onChange={(e) => setExisting(e.target.value)}>
              <option value="">Choose a client</option>
              {(clients.data ?? []).map((c) => (
                <option key={c.id} value={c.id}>{c.name}</option>
              ))}
            </select>
          </label>
        ) : (
          <label className="flex flex-col gap-1">
            <span className={labelClass}>Client name</span>
            <input className={fieldClass} maxLength={200} value={name} onChange={(e) => setName(e.target.value)} />
          </label>
        )}
        {convert.error && (
          <p role="alert" className="text-sm text-error-text">{errorText(convert.error, 'The lead wasn’t converted.')}</p>
        )}
        <div className="flex justify-end gap-3">
          <button type="button" className={quietButton} onClick={onClose}>Cancel</button>
          <button type="submit" className={primaryButton}
            disabled={convert.isPending || (clash && choice === 'attach' ? !existing : !name.trim())}>
            {clash && choice === 'attach' ? 'Add to client' : 'Create client'}
          </button>
        </div>
      </form>
    </Dialog>
  )
}
