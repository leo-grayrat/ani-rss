export const compareSeeders = (a, b) => (a?.seeders ?? -1) - (b?.seeders ?? -1)

export const hasSwarmCounts = items =>
    (items || []).some(item => item?.seeders != null || item?.leechers != null)

const HASH_FROM_MAGNET = /btih:([a-fA-F0-9]{40})/i
const HASH_FROM_TORRENT = /\/([a-fA-F0-9]{40})\.torrent/i
const HEX_40 = /^[a-fA-F0-9]{40}$/

export const extractInfoHash = item => {
  if (!item) return ''
  const direct = String(item.infoHash ?? '').trim()
  if (HEX_40.test(direct)) return direct.toLowerCase()
  const magnet = String(item.magnet ?? '')
  const mm = magnet.match(HASH_FROM_MAGNET)
  if (mm) return mm[1].toLowerCase()
  const torrent = String(item.torrent ?? '')
  const tm = torrent.match(HASH_FROM_TORRENT)
  if (tm) return tm[1].toLowerCase()
  return ''
}
