// Maps the app's job lifecycle onto the browser tab's title and favicon.
const TAB_ICONS = { idle: '/icon_blue.png', running: '/icon_yellow.png', done: '/icon_green.png' };

export function tabIcon(appState) {
  return TAB_ICONS[appState] ?? TAB_ICONS.idle;
}

export function tabTitle(appState, progressPct) {
  if (appState === 'running') return progressPct != null ? `(${progressPct}%) BuddyNet` : 'BuddyNet';
  if (appState === 'failed') return '✗ BuddyNet';
  if (appState === 'done') return '✓ BuddyNet';
  return 'BuddyNet';
}
