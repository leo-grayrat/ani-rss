import test from 'node:test'
import assert from 'node:assert/strict'
import {compareSeeders, extractInfoHash, hasSwarmCounts} from '../src/js/swarmSort.js'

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

test('extractInfoHash extracts 40-char hex hash from infoHash, magnet, and mikan torrent url', () => {
  const h = '54cd3de3dad6681413ce77f8ebe0a1993cff5bee'
  assert.equal(extractInfoHash({infoHash: h.toUpperCase()}), h)
  assert.equal(extractInfoHash({magnet: `magnet:?xt=urn:btih:${h}&dn=demo`}), h)
  assert.equal(extractInfoHash({torrent: `https://mikanani.kas.pub/Download/20261227/${h}.torrent`}), h)
  assert.equal(extractInfoHash({infoHash: 'not-a-hash', magnet: ''}), '')
  assert.equal(extractInfoHash(null), '')
})
