export const filterAnimeGardenWeeks = (weeks, keyword) => {
  const term = String(keyword ?? '').trim().toLowerCase()
  if (!term) return weeks
  const subjects = (weeks || []).flatMap(week => week.subjects || []).filter(anime =>
      [anime.name, ...(anime.keywords || []), ...(anime.search?.include || [])]
          .some(value => String(value ?? '').toLowerCase().includes(term)))
  return subjects.length ? [{weekLabel: '搜索结果', subjects}] : []
}
