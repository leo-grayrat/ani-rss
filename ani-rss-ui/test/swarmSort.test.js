import test from 'node:test'
import assert from 'node:assert/strict'
import {compareSeeders, hasSwarmCounts} from '../src/js/swarmSort.js'

test('compareSeeders places unknown below zero and orders numerically', () => {
  const rows = [
    {title: 'active', seeders: 12},
    {title: 'unknown-null', seeders: null},
    {title: 'dead', seeders: 0},
    {title: 'low', seeders: 5},
    {title: 'unknown-undef'}
  ]
  const sorted = [...rows].sort(compareSeeders).map(r => r.title)
  assert.deepEqual(sorted, ['unknown-null', 'unknown-undef', 'dead', 'low', 'active'])
  assert.equal(compareSeeders({seeders: 0}, {seeders: 0}), 0)
  assert.equal(compareSeeders({seeders: null}, {}), 0)
})

test('hasSwarmCounts shows columns only when source reports seeders or leechers', () => {
  assert.equal(hasSwarmCounts([]), false)
  assert.equal(hasSwarmCounts([{seeders: null, leechers: null}]), false)
  assert.equal(hasSwarmCounts([{seeders: 0, leechers: null}]), true)
  assert.equal(hasSwarmCounts([{seeders: null, leechers: 3}]), true)
})
