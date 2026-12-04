import test from 'node:test'
import assert from 'node:assert/strict'
import {isCompleted, stateLabel} from '../src/js/torrentStatus.js'

test('completed and seeding torrents appear in completed tab', () => {
  for (const state of ['queuedUP', 'uploading', 'stalledUP', 'stoppedUP', 'pausedUP', 'forcedUP', 'checkingUP']) {
    assert.equal(isCompleted({state, progress: 100}), true, state)
    assert.equal(isCompleted({state, progress: 99}), false, state)
  }
})
test('incomplete or failed torrents are not completed', () => {
  for (const state of ['downloading', 'stalledDL', 'stoppedDL', 'checkingDL', 'missingFiles', 'error', 'unknown']) {
    assert.equal(isCompleted({state, progress: 100}), false, state)
  }
  assert.equal(isCompleted({state: 'stalledUP'}), false)
  assert.equal(stateLabel('stalledUP'), '做种中')
})
