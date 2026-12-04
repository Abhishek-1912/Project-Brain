import { BlueprintPrint } from './features/specs/BlueprintPrint'
import { SrsPrint } from './features/specs/SrsPrint'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { IntegrationsPage } from './features/delivery/IntegrationsPage'
import { ProjectDeliveryPage } from './features/delivery/ProjectDeliveryPage'
import { useState, type ReactNode } from 'react'
import { Link, Navigate, Outlet, Route, Routes } from 'react-router-dom'
import { ApiError } from './api/client'
import { useAuth } from './auth/AuthProvider'
import { LoginPage } from './auth/LoginPage'
import { RequireAuth } from './auth/RequireAuth'
import { ResetPasswordPage } from './auth/ResetPasswordPage'
import { SignUpPage } from './auth/SignUpPage'
import { AppLayout } from './components/AppLayout'
import { ErrorState } from './components/ErrorState'
import { LoadingState } from './components/LoadingState'
import { ArchitecturePage } from './features/architecture/ArchitecturePage'
import { ArchitectureVersionView } from './features/architecture/ArchitectureVersionView'
import { KnowledgePage } from './features/knowledge/KnowledgePage'
import { AuditLogPage } from './features/audit/AuditLogPage'
import { AgentActivityPage } from './features/agentActivity/AgentActivityPage'
import { UsagePage } from './features/usage/UsagePage'
import { PlanUsagePage } from './features/plans/PlanUsagePage'
import { PlatformPage } from './features/platform/PlatformPage'
import { AgentsPage } from './features/agents/AgentsPage'
import { AccessTokensPage } from './features/tokens/AccessTokensPage'
import { CreateOrganizationPage } from './features/organizations/CreateOrganizationPage'
import { useOrganizations } from './features/organizations/useOrganizations'
import { ProjectListPage } from './features/projects/ProjectListPage'
import { DefectsPage } from './features/quality/DefectsPage'
import { ReleaseDetail } from './features/quality/ReleaseDetail'
import { ReleasesPage } from './features/quality/ReleasesPage'
import { RequirementDetailPage } from './features/requirements/RequirementDetailPage'
import { RequirementListPage } from './features/requirements/RequirementListPage'
import { MyReviewsPage } from './features/reviews/MyReviewsPage'
import { TaskListPage } from './features/tasks/TaskListPage'
import { InviteAcceptPage } from './features/team/InviteAcceptPage'
import { readPendingInvite } from './features/team/pendingInvite'
import { ProjectTeamPage } from './features/team/ProjectTeamPage'
import { TeamPage } from './features/team/TeamPage'

import { ClientDetailPage } from './features/crm/ClientDetail'
import { ClientsPage } from './features/crm/ClientsPage'
import { LeadDetailPage } from './features/crm/LeadDetail'
import { LeadsPage } from './features/crm/LeadsPage'
import { CommercialPage } from './features/commercial/CommercialPage'
import { ProjectReportPage } from './features/reports/ProjectReportPage'
import { ReportsPage } from './features/reports/ReportsPage'
import { ProposalPrint, QuotationPrint } from './features/commercial/CommercialPrint'
import { BillingSettingsPage } from './features/billing/BillingSettingsPage'
import { InvoiceDetailPage } from './features/billing/InvoiceDetail'
import { InvoicePrint } from './features/billing/InvoicePrint'
import { InvoicesPage } from './features/billing/InvoicesPage'
import { ProjectClientPage } from './features/portalTeam/ProjectClientPage'
import { PortalClientPage } from './features/portal/PortalClientPage'
import { PortalInviteAccept } from './features/portal/PortalInviteAccept'
import { PortalHome, PortalLayout } from './features/portal/PortalLayout'
import { PortalProjectPage } from './features/portal/PortalProject'
import { PortalInvoiceDetailPage } from './features/portal/PortalInvoiceDetail'
import { PortalInvoicesPage } from './features/portal/PortalInvoices'
import { readPendingPortalInvite } from './features/portal/pendingPortalInvite'
import { usePortalClients } from './features/portal/usePortal'
function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        refetchOnWindowFocus: false,
        // API errors are answers. Only a dropped connection is worth retrying.
        retry: (failures, error) => !(error instanceof ApiError) && failures < 1,
      },
    },
  })
}

function UserQueryClient({ children }: { children: ReactNode }) {
  const [client] = useState(createQueryClient)
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>
}

// A new client per user keeps one account's data out of the next session.
function SignedInApp() {
  const { user } = useAuth()
  return (
    <UserQueryClient key={user?.id}>
      <Outlet />
    </UserQueryClient>
  )
}

function OrganizationIndex() {
  const { data, isPending, isFetching, refetch } = useOrganizations()
  const portalClients = usePortalClients()

  // Sign-up always lands here, so an invite in progress resumes from this point.
  if (readPendingInvite()) return <Navigate to="/invite" replace />
  if (readPendingPortalInvite()) return <Navigate to="/portal/invite" replace />
  if (isPending || (data?.length === 0 && portalClients.isPending)) return <LoadingState label="Loading organizations" />
  if (!data) {
    return (
      <ErrorState
        title="Organizations didn’t load"
        description="Check your connection, then try again."
        action={
          <button
            type="button"
            disabled={isFetching}
            className="rounded-md bg-primary px-3 py-2 font-medium text-on-primary hover:bg-primary-hover disabled:opacity-60"
            onClick={() => void refetch()}
          >
            Try again
          </button>
        }
      />
    )
  }
  // A client contact with no organization of their own goes to the portal.
  if (!data[0] && (portalClients.data ?? []).length > 0) return <Navigate to="/portal" replace />
  return <Navigate to={data[0] ? `/orgs/${data[0].id}` : '/orgs/new'} replace />
}

function PageNotFound() {
  return (
    <ErrorState
      title="Page not found"
      description="This address doesn’t match a page in Project Brain."
      action={<Link to="/">Go to your organizations</Link>}
    />
  )
}

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/signup" element={<SignUpPage />} />
      <Route path="/reset-password" element={<ResetPasswordPage />} />
      <Route path="/invite" element={<InviteAcceptPage />} />
      <Route path="/portal/invite" element={<PortalInviteAccept />} />
      <Route
        element={
          <RequireAuth>
            <SignedInApp />
          </RequireAuth>
        }
      >
        <Route index element={<OrganizationIndex />} />
        <Route path="orgs/new" element={<CreateOrganizationPage />} />
        <Route path="platform" element={<PlatformPage />} />
        <Route path="portal" element={<PortalLayout />}>
          <Route index element={<PortalHome />} />
          <Route path="clients/:clientId" element={<PortalClientPage />} />
          <Route path="clients/:clientId/projects/:projectId" element={<PortalProjectPage />} />
          <Route path="clients/:clientId/invoices" element={<PortalInvoicesPage />} />
          <Route path="clients/:clientId/invoices/:invoiceId" element={<PortalInvoiceDetailPage />} />
        </Route>
        <Route path="orgs/:orgId" element={<AppLayout />}>
          <Route index element={<ProjectListPage />} />
          <Route path="projects/:projectId" element={<TaskListPage />} />
          <Route path="projects/:projectId/team" element={<ProjectTeamPage />} />
          <Route path="projects/:projectId/requirements" element={<RequirementListPage />} />
          <Route path="projects/:projectId/requirements/:documentId" element={<RequirementDetailPage />} />
          <Route path="projects/:projectId/architecture" element={<ArchitecturePage />} />
          <Route path="projects/:projectId/architecture/versions/:versionId" element={<ArchitectureVersionView />} />
          <Route path="projects/:projectId/knowledge" element={<KnowledgePage />} />
          <Route path="projects/:projectId/delivery" element={<ProjectDeliveryPage />} />
          <Route path="projects/:projectId/defects" element={<DefectsPage />} />
          <Route path="projects/:projectId/releases" element={<ReleasesPage />} />
          <Route path="projects/:projectId/client" element={<ProjectClientPage />} />
          <Route path="projects/:projectId/releases/:releaseId" element={<ReleaseDetail />} />
          <Route path="crm/leads" element={<LeadsPage />} />
          <Route path="crm/leads/:leadId" element={<LeadDetailPage />} />
          <Route path="crm/clients" element={<ClientsPage />} />
          <Route path="crm/clients/:clientId" element={<ClientDetailPage />} />
          <Route path="crm/opportunities/:opportunityId/commercial" element={<CommercialPage />} />
          <Route path="print/quotations/:id" element={<QuotationPrint />} />
          <Route path="print/proposals/:id" element={<ProposalPrint />} />
          <Route path="print/invoices/:id" element={<InvoicePrint />} />
          <Route path="print/requirements/:documentId/srs" element={<SrsPrint />} />
          <Route path="print/projects/:projectId/blueprint" element={<BlueprintPrint />} />
          <Route path="billing/invoices" element={<InvoicesPage />} />
          <Route path="billing/invoices/:invoiceId" element={<InvoiceDetailPage />} />
          <Route path="billing/settings" element={<BillingSettingsPage />} />
          <Route path="reports" element={<ReportsPage />} />
          <Route path="reports/projects/:projectId" element={<ProjectReportPage />} />
          <Route path="reviews" element={<MyReviewsPage />} />
          <Route path="team" element={<TeamPage />} />
          <Route path="audit" element={<AuditLogPage />} />
          <Route path="access-tokens" element={<AccessTokensPage />} />
          <Route path="agents" element={<AgentsPage />} />
          <Route path="agent-activity" element={<AgentActivityPage />} />
          <Route path="usage" element={<UsagePage />} />
          <Route path="plan" element={<PlanUsagePage />} />
          <Route path="integrations" element={<IntegrationsPage />} />
        </Route>
        <Route path="*" element={<PageNotFound />} />
      </Route>
    </Routes>
  )
}
