import { useParams } from 'react-router-dom'
import { LoadingState } from '../../components/LoadingState'
import { useArchitecture, useArchitectureVersion, sectionsOf } from '../architecture/useArchitecture'
import { PrintButton } from '../commercial/CommercialPrint'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useProject } from '../projects/useProjects'

/** The project's blueprint: its approved architecture (or the draft, marked as such), laid out for printing. */
export function BlueprintPrint() {
  const { org } = useCurrentOrg()
  const { projectId = '' } = useParams()
  const project = useProject(org.id, projectId)
  const state = useArchitecture(org.id, projectId)
  const chosen = state.data?.current ?? state.data?.draft ?? null

  if (!state.data) return <LoadingState label="Loading the blueprint" />
  if (!chosen) {
    return (
      <article className="max-w-3xl text-sm">
        <h1 className="text-2xl font-semibold">Project Blueprint</h1>
        <p className="mt-3">No architecture yet. Generate one on the project's Architecture page first.</p>
      </article>
    )
  }
  return <Blueprint orgId={org.id} versionId={chosen.id} projectName={project.data?.name ?? ''} />
}

function Blueprint({ orgId, versionId, projectName }: { orgId: string; versionId: string; projectName: string }) {
  const version = useArchitectureVersion(orgId, versionId)
  if (!version.data) return <LoadingState label="Loading the blueprint" />

  const { overview, dataModel, apiDesign } = sectionsOf(version.data)
  const approved = version.data.status === 'APPROVED'

  return (
    <article className="max-w-3xl text-sm leading-6">
      <PrintButton />
      <h1 className="text-2xl font-semibold">Project Blueprint</h1>
      <p className="mt-2">
        Project: {projectName}
        <br />
        Architecture version {version.data.versionNumber}, {approved ? 'approved' : 'draft, not approved yet'}
        <br />
        Date: {new Date().toISOString().slice(0, 10)}
      </p>

      <Section title="1. Summary" label="Summary">
        <p>{overview.summary}</p>
      </Section>

      <Section title="2. Components" label="Components">
        <div className="mt-2 grid grid-cols-1 gap-3 sm:grid-cols-2 print:grid-cols-2">
          {overview.components.map((c) => (
            <div key={c.name} className="break-inside-avoid rounded-lg border border-border p-3">
              <p className="font-semibold">{c.name}</p>
              {c.technology && <p className="text-xs text-text-meta">{c.technology}</p>}
              <p className="mt-1">{c.responsibility}</p>
            </div>
          ))}
        </div>
      </Section>

      <Section title="3. Tech stack" label="Tech stack">
        <Table head={['Area', 'Choice', 'Reason']} rows={overview.techStack.map((t) => [t.area, t.choice, t.reason])} />
      </Section>

      <Section title="4. Data model" label="Data model">
        {dataModel.tables.length === 0 && <p>None.</p>}
        <div className="mt-2 grid grid-cols-1 gap-3 sm:grid-cols-2 print:grid-cols-2">
          {dataModel.tables.map((t) => (
            <div key={t.name} className="break-inside-avoid rounded-lg border border-border p-3">
              <p className="font-mono font-semibold">{t.name}</p>
              <p className="text-xs text-text-meta">{t.description}</p>
              <ul className="mt-2">
                {t.columns.map((c) => (
                  <li key={c.name} className="font-mono text-xs">
                    {c.name}: {c.type}
                    {c.nullable ? '' : ', required'}
                  </li>
                ))}
              </ul>
              {t.relations.length > 0 && (
                <ul className="mt-2 text-xs">
                  {t.relations.map((r) => (
                    <li key={r.column}>
                      {r.column} references {r.referencesTable}.{r.referencesColumn}
                    </li>
                  ))}
                </ul>
              )}
            </div>
          ))}
        </div>
      </Section>

      <Section title="5. API" label="API">
        <Table
          head={['Method', 'Path', 'Summary', 'Roles']}
          rows={apiDesign.endpoints.map((e) => [e.method, e.path, e.summary, e.roles.join(', ') || 'Any'])}
        />
      </Section>

      <Section title="6. Key decisions" label="Key decisions">
        {overview.decisions.length === 0 && <p>None.</p>}
        {overview.decisions.map((d) => (
          <div key={d.title} className="mt-3 break-inside-avoid">
            <h3 className="font-semibold">{d.title}</h3>
            <p>Decision: {d.decision}</p>
            <p>Reason: {d.reason}</p>
            <p>Alternatives: {d.alternatives.join(', ') || 'None'}</p>
          </div>
        ))}
      </Section>

      <Section title="7. Risks" label="Risks">
        {overview.risks.length === 0 ? (
          <p>None.</p>
        ) : (
          <ul className="list-disc pl-5">
            {overview.risks.map((r) => (
              <li key={r.text}>{r.text}</li>
            ))}
          </ul>
        )}
      </Section>
    </article>
  )
}

function Section({ title, label, children }: { title: string; label: string; children: React.ReactNode }) {
  return (
    <section aria-label={label} className="mt-6">
      <h2 className="text-lg font-semibold">{title}</h2>
      {children}
    </section>
  )
}

function Table({ head, rows }: { head: string[]; rows: string[][] }) {
  if (rows.length === 0) return <p>None.</p>
  return (
    <table className="mt-2 w-full border-collapse text-left">
      <thead>
        <tr className="border-b border-border">
          {head.map((h) => (
            <th key={h} className="py-1 pr-3">
              {h}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {rows.map((row, r) => (
          <tr key={r} className="border-b border-border align-top">
            {row.map((value, c) => (
              <td key={c} className="py-1 pr-3">
                {value}
              </td>
            ))}
          </tr>
        ))}
      </tbody>
    </table>
  )
}
