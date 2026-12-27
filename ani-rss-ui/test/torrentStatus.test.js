import test from 'node:test'
import assert from 'node:assert/strict'
import {isCompleted} from '../src/js/torrentStatus.js'

test('completed and seeding states appear in completed tab only at 100%', () => {
  const completedStates = ['queuedUP', 'uploading', 'stalledUP', 'stoppedUP', 'pausedUP', 'forcedUP', 'checkingUP']
  for (const state of completedStates) {
    assert.equal(isCompleted({state, progress: 100}), true, `${state} @ 100`)
    assert.equal(isCompleted({state, progress: 99.99}), false, `${state} @ 99.99`)
    assert.equal(isCompleted({state, progress: 0}), false, `${state} @ 0`)
    assert.equal(isCompleted({state, progress: null}), false, `${state} @ null`)
    assert.equal(isCompleted({state}), false, `${state} @ undefined`)
  }
})

test('downloading, paused, checking, and error states stay in downloading tab', () => {
  const nonCompletedStates = [
    'unknown', 'forcedDL', 'downloading', 'forcedMetaDL', 'metaDL',
    'stalledDL', 'checkingResumeData', 'queuedDL', 'checkingDL',
    'stoppedDL', 'pausedDL', 'moving', 'missingFiles', 'error', 'allocating'
  ]
  for (const state of nonCompletedStates) {
    assert.equal(isCompleted({state, progress: 100}), false, state)
  }
})

test('matches actual states produced by Transmission and Aria2 converters', () => {
  // Transmission: status==6 -> stalledUP, isFinished -> stoppedUP, else downloading
  assert.equal(isCompleted({state: 'stalledUP', progress: 100}), true)
  assert.equal(isCompleted({state: 'stoppedUP', progress: 100}), true)
  assert.equal(isCompleted({state: 'downloading', progress: 100}), false)
  // Aria2: "complete" -> stoppedUP, else downloading
  assert.equal(isCompleted({state: 'stoppedUP', progress: 100}), true)
})
