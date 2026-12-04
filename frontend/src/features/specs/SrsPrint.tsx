import { useParams } from 'react-router-dom'
import { LoadingState } from '../../components/LoadingState'
import { PrintButton } from '../commercial/CommercialPrint'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useProject } from '../projects/useProjects'
import type { RequirementItem } from '../requirements/useInventory'
import { useInventory } from '../requirements/useInventory'
import { useRequirement, useStories, type RequirementDocument } from '../requirements/useRequirements'
import { downloadText, PRIORITY_LABELS, srsMarkdown, srsSections } from './srsContent'

const today = () => new Date().toISOString().slice(0, 10)

/** The Software Requirements Specification for one requirement document, laid out for printing. */
export function SrsPrint() {
  const { org } = useCurrentOrg()
  const { documentId = '' } = useParams()
  const document = useRequirement(org.id, documentId)
  if (!document.data) return <LoadingState label="Loading the SRS" />
  return <Srs orgId={org.id} document={document.data} />
}

function Srs({ orgId, document }: { orgId: string; document: RequirementDocument }) {
  const inventory = useInventory(orgId, document.id)
  const stories = useStories(orgId, document.id)
  const project = useProject(orgId, document.projectId)
  if (!inventory.data || !stories.data) return <LoadingState label="Loading the SRS" />

  const input = {
    projectName: project.data?.name ?? '',
    documentName: document.name,
    documentVersion: document.versionNumber ?? 1,
    date: today(),
    items: inventory.data.items,
    stories: stories.data.items,
  }
  const s = srsSections(input)
  const fileName = `${document.name.replace(/\.[^.]+$/, '')}-srs.md`

  return (
    <article className="max-w-3xl text-sm leading-6">
      <div className="no-print mb-4 flex gap-2">
        <PrintButton />
        <button type="button" className="mb-4 rounded-md border border-border px-3 py-1.5 text-sm"
          onClick={() => downloadText(fileName, srsMarkdown(input))}>
          Download Markdown
        </button>
      </div>
      <h1 className="text-2xl font-semibold">Software Requirements Specification</h1>
      <p className="mt-2">
        Project: {input.projectName}
        <br />
        Source: {input.documentName}, version {input.documentVersion}
        <br />
        Date: {input.date}
      </p>

      <Section title="1. Introduction" label="Introduction">
        <p>
          This document lists the {s.active.length} requirements found in the source document, grouped by module and
          type, with open questions and the stories that cover each requirement.
        </p>
      </Section>

      <Section title="2. Functional requirements" label="Functional requirements">
        {s.functional.length === 0 && <p>None.</p>}
        {s.functional.map(([module, list]) => (
          <Group key={module} title={module} items={list} />
        ))}
      </Section>

      <Section title="3. Non-functional and other requirements" label="Non-functional and other requirements">
        {s.other.length === 0 && <p>None.</p>}
        {s.other.map(([label, list]) => (
          <Group key={label} title={label} items={list} />
        ))}
      </Section>

      <Section title="4. Open questions" label="Open questions">
        {s.questions.length === 0 ? (
          <p>None.</p>
        ) : (
          <ul className="list-disc pl-5">
            {s.questions.map((i) => (
              <li key={i.id}>
                <strong>{i.code}</strong>: {i.question ?? 'Needs clarification.'}
              </li>
            ))}
          </ul>
        )}
      </Section>

      <Section title="5. User stories" label="User stories">
        {s.stories.length === 0 && <p>None.</p>}
        {s.stories.map((st) => (
          <div key={st.id} className="mt-3 break-inside-avoid">
            <h4 className="font-semibold">{st.title}</h4>
            <p>
              As {st.asA}, I want {st.iWant}, so that {st.soThat}.
            </p>
            <ul className="list-disc pl-5">
              {st.acceptanceCriteria.map((c) => (
                <li key={c}>{c}</li>
              ))}
            </ul>
          </div>
        ))}
      </Section>

      <Section title="6. Traceability" label="Traceability">
        <table className="mt-2 w-full border-collapse text-left">
          <thead>
            <tr className="border-b border-border">
              <th className="py-1 pr-3">Requirement</th>
              <th className="py-1 pr-3">Source lines</th>
              <th className="py-1">Stories</th>
            </tr>
          </thead>
          <tbody>
            {s.active.map((i) => {
              const covering = s.storiesFor(i.code)
              return (
                <tr key={i.id} className="border-b border-border align-top">
                  <td className="py-1 pr-3 font-mono">{i.code}</td>
                  <td className="py-1 pr-3">{i.lineRefs.join(', ') || 'None'}</td>
                  <td className="py-1">
                    {covering.length === 0 ? 'Not covered' : covering.map((st) => <div key={st.id}>{st.title}</div>)}
                  </td>
                </tr>
              )
            })}
          </tbody>
        </table>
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

function Group({ title, items }: { title: string; items: RequirementItem[] }) {
  return (
    <div className="mt-3">
      <h3 className="font-semibold">{title}</h3>
      <ul className="mt-1 flex flex-col gap-1">
        {items.map((i) => (
          <li key={i.id} className="break-inside-avoid">
            <span className="font-mono">{i.code}</span> <strong>{i.title}</strong> ({PRIORITY_LABELS[i.priority]}):{' '}
            {i.description}
          </li>
        ))}
      </ul>
    </div>
  )
}
