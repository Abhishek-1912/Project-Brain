import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { ApiError } from '../../api/client'
import { useAuth } from '../../auth/AuthProvider'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useProject } from '../projects/useProjects'
import { useProjectTeam } from '../team/useProjectTeam'
import { AnalysisView } from './AnalysisView'
import { ClarificationList } from './ClarificationList'
import { PipelineSteps } from './PipelineSteps'
import { RequirementInventory } from './RequirementInventory'
import { ReusedNotice } from './ReusedNotice'
import { DocumentFile } from './DocumentFile'
import { DocumentVersions } from './DocumentVersions'
import { StoryList } from './StoryList'
import { primaryButton, TestModeBanner } from './TestModeBanner'
import {
  analysisKey,
  isActiveRun,
  partProgress,
  partsErrorMessage,
  useAiRun,
  useAnalysis,
  useRequirement,
  useStartAnalysis,
  type AiRun,
  useStories,
} from './useRequirements'
import { useInventory } from './useInventory'
import { blockedReason, usePipeline } from './usePipeline'

export function RequirementDetailPage() {
  const { org } = useCurrentOrg()
  const { projectId = '', documentId = '' } = useParams()
  return (
    <RequirementDetail key={`${org.id}:${documentId}`} projectId={projectId} documentId={documentId} />
  )
}

function RunUsage({ run }: { run: AiRun }) {
  return (
    <p className="font-mono text-xs leading-5 text-text-meta">
      {run.model}, {run.promptVersion}, {run.inputTokens.toLocaleString()} input tokens,{' '}
      {run.outputTokens.toLocaleString()} output tokens, {run.billingTier === 'FREE' ? 'Free tier' : 'Paid tier'}
    </p>
  )
}

function RequirementDetail({ projectId, documentId }: { projectId: string; documentId: string }) {
  const { org, can } = useCurrentOrg()
  const { user } = useAuth()
  const queryClient = useQueryClient()
  const [startedRunId, setStartedRunId] = useState<string | null>(null)
  const project = useProject(org.id, projectId)
  const document = useRequirement(org.id, documentId)
  const analysis = useAnalysis(org.id, documentId)
  const start = useStartAnalysis(org.id, documentId)
  const canManage = can('MANAGE_PROJECTS')
  const inventory = useInventory(org.id, documentId)
  const stories = useStories(org.id, documentId)
  const pipeline = usePipeline(
    org.id,
    documentId,
    `${analysis.dataUpdatedAt}-${inventory.dataUpdatedAt}-${stories.dataUpdatedAt}`,
  )
  const team = useProjectTeam(org.id, projectId, !canManage)

  const latestRun = analysis.data?.latestRun ?? null
  const trackedRunId = startedRunId ?? (isActiveRun(latestRun) ? latestRun!.id : null)
  const trackedRun = useAiRun(org.id, trackedRunId)
  const finishedRunId =
    trackedRun.data && !isActiveRun(trackedRun.data) ? trackedRun.data.id : null

  useEffect(() => {
    if (!finishedRunId) return
    let current = true
    void queryClient.invalidateQueries({ queryKey: analysisKey(org.id, documentId) }).finally(() => {
      if (current) setStartedRunId(null)
    })
    return () => {
      current = false
    }
  }, [finishedRunId, org.id, documentId, queryClient])

  const requirementsPath = `/orgs/${org.id}/projects/${projectId}/requirements`

  if (document.isPending || project.isPending) return <LoadingState label="Loading document" />
  if (!document.data || !project.data) {
    const missing = document.error instanceof ApiError && [400, 404].includes(document.error.status)
    return (
      <InlineAlert
        title={missing ? 'Document not found' : 'Document didn’t load'}
        description={missing ? 'It doesn’t exist in this organization.' : 'Check your connection, then try again.'}
      >
        <Link to={requirementsPath}>Back to requirements</Link>
      </InlineAlert>
    )
  }

  const archived = project.data.status === 'ARCHIVED'
  const approverRole = document.data.approverJobRoleId
  const holdsApproverRole = Boolean(
    approverRole &&
      team.data?.members.some(
        (member) =>
          member.userId === user?.id && member.role !== 'VIEWER' && member.jobRoleIds.includes(approverRole),
      ),
  )
  const canAnswer = !archived && (canManage || holdsApproverRole)
  const canRun = canManage && !archived
  const run = trackedRun.data ?? latestRun
  const running = start.isPending || Boolean(trackedRunId && (!trackedRun.data || isActiveRun(trackedRun.data)))
  const reused = !running && Boolean(start.data?.reused)
  const failed = !running && !reused && run?.status === 'FAILED'
  const completed = !running && !reused && run?.status === 'SUCCEEDED'
  const newQuestions = analysis.data?.newQuestions ?? 0
  const analysisBlocked = blockedReason(pipeline.data, 'ANALYSIS')
  const startFailure = start.error
    ? start.error instanceof ApiError
      ? start.error.message
      : 'The analysis didn’t start. Check your connection, then try again.'
    : null

  function startRun(fresh = false) {
    start.mutate(fresh, {
      onSuccess: (accepted) => {
        if (!accepted.reused) setStartedRunId(accepted.runId)
      },
    })
  }

  return (
    <section>
      <Link to={requirementsPath} className="text-sm">
        Back to requirements
      </Link>
      <div className="mt-3 mb-4 flex min-h-9 flex-wrap items-center justify-between gap-3">
        <h2 className="min-w-0 text-lg font-semibold break-words text-text-primary">{document.data.name}</h2>
        <Link className="text-sm" to={`/orgs/${org.id}/print/requirements/${documentId}/srs`}>
          SRS
        </Link>
        {canRun && !failed && (
          <button
            type="button"
            className={primaryButton}
            disabled={running || Boolean(analysisBlocked)}
            title={analysisBlocked ?? undefined}
            onClick={() => startRun()}
          >
            {analysis.data?.analysis ? 'Update analysis' : 'Analyze document'}
          </button>
        )}
      </div>
      <DocumentFile document={document.data} />
      <DocumentVersions document={document.data} canUpload={canRun} />
      {analysis.data?.documentChanged && !running && (
        <p role="status" className="mb-4 text-sm text-info">
          Document changed, re-analysis required. The analysis below was made from an earlier version.
        </p>
      )}
      <TestModeBanner />
      <PipelineSteps pipeline={pipeline.data} />
      <div aria-live="polite" className="mb-5">
        {running && (
          <p role="status" className="text-sm text-info">
            {run?.status === 'QUEUED'
              ? 'Waiting to start'
              : partProgress(run?.currentStep, 'Analyzing', 'Analyzing the document')}
          </p>
        )}
        {failed && (
          <InlineAlert title="Analysis failed" description={partsErrorMessage(run)}>
            {canRun && (
              <button type="button" className={primaryButton} onClick={() => startRun()}>
                Try again
              </button>
            )}
          </InlineAlert>
        )}
        {reused && (
          <ReusedNotice
            message="Existing analysis reused. Nothing changed since the last run."
            action="Re-analyze from scratch"
            explanation="The AI reads the document again and uses tokens. Your answers and “not needed” choices are kept. Only questions you don’t already have are added."
            canRun={canRun}
            onConfirm={() => startRun(true)}
          />
        )}
        {completed && analysis.data?.analysis && (
          <p className="text-sm text-text-primary">
            Analysis completed.{' '}
            {newQuestions === 0 ? 'No new questions.' : `${newQuestions} new question${newQuestions === 1 ? '' : 's'}.`}
          </p>
        )}
        {completed && <RunUsage run={run!} />}
        {startFailure && !running && (
          <p role="alert" className="mt-2 text-sm text-error-text">
            {startFailure}
          </p>
        )}
      </div>
      <RequirementInventory orgId={org.id} documentId={documentId} canRun={canRun} canEdit={canAnswer} />
      {analysis.isPending ? (
        <LoadingState label="Loading analysis" />
      ) : !analysis.data ? (
        <InlineAlert title="Analysis didn’t load" description="Check your connection, then try again.">
          <button type="button" className={primaryButton} onClick={() => void analysis.refetch()}>
            Try again
          </button>
        </InlineAlert>
      ) : analysis.data.analysis ? (
        <>
          <AnalysisView analysis={analysis.data.analysis} />
          <ClarificationList
            orgId={org.id}
            documentId={documentId}
            questions={analysis.data.questions}
            canAnswer={canAnswer}
          />
          <StoryList
            orgId={org.id}
            projectId={projectId}
            documentId={documentId}
            latestRun={analysis.data.latestStoryRun ?? null}
            canEdit={canAnswer}
            canGenerate={canRun}
            archived={archived}
            blocked={blockedReason(pipeline.data, 'STORIES')}
          />
        </>
      ) : (
        !running &&
        !failed && (
          <p className="max-w-prose text-sm leading-6">
            {canRun
              ? 'Analyze this document to find its features, users, gaps, and risks.'
              : 'This document hasn’t been analyzed yet.'}
          </p>
        )
      )}
    </section>
  )
}
