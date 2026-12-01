import { Link, useParams } from 'react-router-dom'
import { InlineAlert } from '../../components/InlineAlert'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { ProposalSection } from './ProposalSection'
import { QuotationSection } from './QuotationSection'

/** Quotations and proposals of one opportunity. Owner and Admin. */
export function CommercialPage() {
  const { org, can } = useCurrentOrg()
  const { opportunityId = '' } = useParams()
  if (!can('MANAGE_COMMERCIAL')) {
    return <InlineAlert title="Only Owners and Admins can see quotations and proposals" description="Ask your Owner." />
  }
  return (
    <section>
      <Link to={`/orgs/${org.id}/crm/leads`} className="text-sm">Back to CRM</Link>
      <h2 className="mt-2 text-xl font-semibold text-text-primary">Quotations and proposals</h2>
      <QuotationSection orgId={org.id} opportunityId={opportunityId} />
      <ProposalSection orgId={org.id} opportunityId={opportunityId} />
    </section>
  )
}
