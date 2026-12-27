export const compareSeeders = (a, b) => (a?.seeders ?? -1) - (b?.seeders ?? -1)

export const hasSwarmCounts = items =>
    (items || []).some(item => item?.seeders != null || item?.leechers != null)
