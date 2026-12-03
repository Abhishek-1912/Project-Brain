import { expect, test } from 'vitest'
import { partProgress, partsErrorMessage, runErrorMessage } from './useRequirements'

test('a run in parts says which part it is on', () => {
  expect(partProgress('PART_2_OF_5', 'Analyzing', 'Analyzing the document')).toContain('Analyzing part 2 of 5')
  expect(partProgress(null, 'Analyzing', 'Analyzing the document')).toBe('Analyzing the document')
})

test('a stopped run in parts says finished parts are kept', () => {
  expect(partsErrorMessage({ errorCode: 'PROVIDER_BUSY', currentStep: 'PART_2_OF_5' })).toContain('kept')
  expect(partsErrorMessage({ errorCode: 'PROVIDER_BUSY', currentStep: null })).not.toContain('kept')
})

test('a request that is too large is not blamed on stories', () => {
  expect(runErrorMessage('TEXT_TOO_LONG')).not.toContain('stories')
})
