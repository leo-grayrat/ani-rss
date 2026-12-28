import test from 'node:test'
import assert from 'node:assert/strict'
import {filterAnimeGardenWeeks} from '../src/js/animeGardenFilter.js'

const weeks = [
  {
    weekLabel: '周一',
    subjects: [
      {
        id: 501963,
        name: '无职转生 第三季 ～到了异世界就拿出真本事～',
        search: {include: ['Mushoku Tensei S3', '無職轉生Ⅲ ～異世界行ったら本気だす～']}
      }
    ]
  },
  {
    weekLabel: '周五',
    subjects: [
      {
        id: 545917,
        name: '画完这个再去死',
        keywords: ['legacy-alias'],
        search: {include: ['Kore Kaite Shine', 'これ描いて死ね']}
      }
    ]
  }
]

test('empty or whitespace query restores original weekday tabs', () => {
  assert.deepEqual(filterAnimeGardenWeeks(weeks, ''), weeks)
  assert.deepEqual(filterAnimeGardenWeeks(weeks, '   '), weeks)
})

test('matches by name, search.include alias, and legacy keywords across weekdays', () => {
  const byName = filterAnimeGardenWeeks(weeks, '无职转生')
  assert.equal(byName.length, 1)
  assert.equal(byName[0].weekLabel, '搜索结果')
  assert.equal(byName[0].subjects[0].id, 501963)

  const byInclude = filterAnimeGardenWeeks(weeks, 'mushoku tensei s3')
  assert.equal(byInclude[0].subjects[0].id, 501963)

  const byJp = filterAnimeGardenWeeks(weeks, 'これ描いて')
  assert.equal(byJp[0].subjects[0].id, 545917)

  const byLegacy = filterAnimeGardenWeeks(weeks, 'LEGACY-ALIAS')
  assert.equal(byLegacy[0].subjects[0].id, 545917)
})

test('returns empty array when no subject matches', () => {
  assert.deepEqual(filterAnimeGardenWeeks(weeks, 'non-existent-anime'), [])
})
