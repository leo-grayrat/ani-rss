const completedStates = ['queuedUP', 'uploading', 'stalledUP', 'stoppedUP', 'pausedUP', 'forcedUP', 'checkingUP']

export const isCompleted = item => completedStates.includes(item.state) && item.progress >= 100
