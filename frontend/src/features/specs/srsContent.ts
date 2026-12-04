import type { RequirementItem } from '../requirements/useInventory'
import type { Story } from '../requirements/useRequirements'

/** Builds the Software Requirements Specification from the requirement inventory and its stories. */

export const CATEGORY_LABELS: Record<RequirementItem['category'], string> = {
  FUNCTIONAL: 'Functional',
  NON_FUNCTIONAL: 'Non-functional',
  FRONTEND: 'Frontend',
  BACKEND: 'Backend',
  DATABASE: 'Database',
  AUTH: 'Authentication',
  API: 'API',
  INTEGRATION: 'Integration',
  MEDIA: 'Files and media',
  DEPLOYMENT: 'Deployment',
  TESTING: 'Testing',
  CONSTRAINT: 'Constraint',
}

export const PRIORITY_LABELS: Record<RequirementItem['priority'], string> = {
  LOW: 'Low',
  MEDIUM: 'Medium',
  HIGH: 'High',
  URGENT: 'Urgent',
}

export interface SrsInput {
  projectName: string
  documentName: string
  documentVersion: number
  date: string
  items: RequirementItem[]
  stories: Story[]
}

/** Groups items by a key, keeping the order the keys first appear in. */
export function groupBy<T>(list: T[], key: (item: T) => string): [string, T[]][] {
  const groups = new Map<string, T[]>()
  for (const entry of list) {
    const k = key(entry)
    groups.set(k, [...(groups.get(k) ?? []), entry])
  }
  return [...groups.entries()]
}

export function srsSections({ items, stories }: Pick<SrsInput, 'items' | 'stories'>) {
  const active = items.filter((i) => i.status !== 'DISMISSED')
  const liveStories = stories.filter((s) => s.status !== 'REJECTED')
  return {
    active,
    functional: groupBy(active.filter((i) => i.category === 'FUNCTIONAL'), (i) => i.module || 'General'),
    other: groupBy(active.filter((i) => i.category !== 'FUNCTIONAL'), (i) => CATEGORY_LABELS[i.category]),
    questions: active.filter((i) => i.status === 'NEEDS_CLARIFICATION'),
    stories: liveStories,
    storiesFor: (code: string) => liveStories.filter((s) => (s.requirementCodes ?? []).includes(code)),
  }
}

/** Keeps a value inside its table cell or line: escapes pipes and folds line breaks. */
const cell = (value: string) => value.replace(/\\/g, '\\\\').replace(/\|/g, '\\|').replace(/\s*\n\s*/g, ' ')

const requirementLine = (i: RequirementItem) =>
  `- **${i.code} ${cell(i.title)}** (${PRIORITY_LABELS[i.priority]}): ${cell(i.description)}`

export function srsMarkdown(input: SrsInput): string {
  const s = srsSections(input)
  const lines: string[] = [
    '# Software Requirements Specification',
    '',
    `Project: ${cell(input.projectName)}  `,
    `Source: ${cell(input.documentName)}, version ${input.documentVersion}  `,
    `Date: ${input.date}`,
    '',
    '## 1. Introduction',
    '',
    `This document lists the ${s.active.length} requirements found in the source document, grouped by module and type, with open questions and the stories that cover each requirement.`,
    '',
    '## 2. Functional requirements',
    '',
  ]
  if (s.functional.length === 0) lines.push('None.', '')
  for (const [module, list] of s.functional) lines.push(`### ${cell(module)}`, '', ...list.map(requirementLine), '')
  lines.push('## 3. Non-functional and other requirements', '')
  if (s.other.length === 0) lines.push('None.', '')
  for (const [label, list] of s.other) lines.push(`### ${label}`, '', ...list.map(requirementLine), '')
  lines.push('## 4. Open questions', '')
  if (s.questions.length === 0) lines.push('None.', '')
  else lines.push(...s.questions.map((i) => `- **${i.code}**: ${cell(i.question ?? 'Needs clarification.')}`), '')
  lines.push('## 5. User stories', '')
  if (s.stories.length === 0) lines.push('None.', '')
  for (const st of s.stories) {
    lines.push(`### ${cell(st.title)}`, '', `As ${cell(st.asA)}, I want ${cell(st.iWant)}, so that ${cell(st.soThat)}.`, '')
    lines.push(...st.acceptanceCriteria.map((c) => `- ${cell(c)}`), '')
  }
  lines.push('## 6. Traceability', '', '| Requirement | Source lines | Stories |', '| --- | --- | --- |')
  for (const i of s.active) {
    const covering = s.storiesFor(i.code).map((st) => cell(st.title))
    lines.push(`| ${i.code} | ${i.lineRefs.join(', ') || 'None'} | ${covering.join(', ') || 'Not covered'} |`)
  }
  lines.push('')
  return lines.join('\n')
}

/** Saves text as a file through the browser. */
export function downloadText(name: string, text: string, type = 'text/markdown') {
  const url = URL.createObjectURL(new Blob([text], { type }))
  const link = document.createElement('a')
  link.href = url
  link.download = name
  link.click()
  URL.revokeObjectURL(url)
}
