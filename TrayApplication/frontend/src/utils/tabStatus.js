// Maps the app's job lifecycle onto the browser tab's title and favicon.
const TAB_ICONS = { idle: '/icon_blue.png', running: '/icon_yellow.png', done: '/icon_blue.png' };

export function tabIcon(appState) {
  return TAB_ICONS[appState] ?? TAB_ICONS.idle;
}

export function tabTitle(appState, progressPct) {
  if (appState === 'running') return progressPct != null ? `(${progressPct}%) buddynet` : 'buddynet';
  if (appState === 'done') return '✓ buddynet';
  return 'buddynet';
}
