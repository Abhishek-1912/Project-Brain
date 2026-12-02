import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { PipelineSteps } from './PipelineSteps'
import { blockedReason, type Pipeline } from './usePipeline'

const pipeline: Pipeline = {
  stages: [
    { stage: 'REQUIREMENTS', state: 'DONE', reason: null },
    { stage: 'ANALYSIS', state: 'DONE', reason: null },
    { stage: 'DECISIONS', state: 'READY', reason: '1 essential question needs an answer or Not needed.' },
    { stage: 'STORIES', state: 'BLOCKED', reason: '1 essential question needs an answer or Not needed.' },
  ],
  unresolvedRequirements: [],
}

describe('pipeline steps', () => {
  it('shows each step and why it waits', () => {
    render(<PipelineSteps pipeline={pipeline} />)

    expect(screen.getAllByRole('listitem')).toHaveLength(4)
    expect(screen.getByText('Waiting')).toBeInTheDocument()
    expect(screen.getAllByText(/1 essential question/)).toHaveLength(2)
  })

  it('names a reason only for a blocked step', () => {
    expect(blockedReason(pipeline, 'STORIES')).toMatch(/essential/)
    expect(blockedReason(pipeline, 'DECISIONS')).toBeNull()
    expect(blockedReason(undefined, 'STORIES')).toBeNull()
  })
})
