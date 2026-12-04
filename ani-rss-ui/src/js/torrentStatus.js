export const stateLabel = state => {
  const map = {
    forcedDL: '强制下载',
    downloading: '下载中',
    forcedMetaDL: '获取元数据',
    metaDL: '元数据',
    stalledDL: '下载停滞',
    queuedDL: '等待下载',
    checkingDL: '检查下载',
    allocating: '分配空间',
    moving: '移动中',
    forcedUP: '强制上传',
    uploading: '上传中',
    stalledUP: '做种中',
    queuedUP: '等待做种',
    checkingUP: '检查做种',
    stoppedUP: '已停止做种',
    pausedUP: '已暂停做种',
    stoppedDL: '已停止下载',
    pausedDL: '已暂停下载',
    checkingResumeData: '检查恢复数据',
    missingFiles: '文件缺失',
    error: '错误',
    unknown: '未知'
  }
  return map[state] || state || '未知'
}

const completedStates = new Set(['queuedUP', 'uploading', 'stalledUP', 'stoppedUP', 'pausedUP', 'forcedUP', 'checkingUP'])

export const isCompleted = item => completedStates.has(item.state) && item.progress >= 100
