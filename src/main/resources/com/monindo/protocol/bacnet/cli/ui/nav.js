// The map of the page: the sections of the rail, the views and their tabs. A view is a thing or a task of the person.

export const SECTIONS = [
  ['Operate', ['site', 'device', 'watch', 'alarms']],
  ['Engineer', ['checks', 'compare', 'commission', 'network']],
  ['This computer', ['simulate', 'changes', 'settings']]
];

export const VIEWS = {
  site: { title: 'Site', icon: 'sitemapOutline', tabs: [['devices', 'Devices'], ['networks', 'Networks'], ['report', 'Site report']] },
  device: { title: 'Device', icon: 'serverNetwork', tabs: [['overview', 'Overview'], ['points', 'Points'], ['alarms', 'Alarms'], ['schedules', 'Schedules'], ['trends', 'Trends'], ['checks', 'Checks'], ['maintenance', 'Maintenance']] },
  watch: { title: 'Watch', icon: 'chartLine', tabs: [] },
  alarms: { title: 'Alarms', icon: 'bellRingOutline', tabs: [['active', 'Active'], ['live', 'As they come']] },
  checks: { title: 'Checks', icon: 'clipboardCheckOutline', tabs: [['network', 'This network'], ['health', 'Health'], ['clocks', 'Clocks'], ['overrides', 'Overrides'], ['checkout', 'Checkout plan']] },
  compare: { title: 'Compare', icon: 'compareHorizontal', tabs: [['snapshots', 'Snapshots'], ['ede', 'EDE files']] },
  commission: { title: 'Commission', icon: 'wrenchOutline', tabs: [['new', 'New devices'], ['groups', 'Control groups']] },
  network: { title: 'Network', icon: 'lanConnect', tabs: [['bbmd', 'Broadcast tables'], ['authorization', 'Authorization']] },
  simulate: { title: 'Simulate', icon: 'playBoxOutline', tabs: [['devices', 'Devices'], ['serve', 'Serve a configuration'], ['bbmd', 'BBMD'], ['sc', 'Secure Connect']] },
  changes: { title: 'Changes', icon: 'history', tabs: [['record', 'Record'], ['devices', 'Audit logs of devices']] },
  settings: { title: 'Settings', icon: 'cogOutline', tabs: [['session', 'This session'], ['profiles', 'Site profiles'], ['agents', 'AI agents'], ['shell', 'Command line'], ['about', 'About']] },
  activity: { title: 'Activity', icon: 'progressClock', tabs: [] }
};

export const tabsOf = (view) => VIEWS[view].tabs.map((t) => t[0]);

export const tabTitle = (view, tab) => (VIEWS[view].tabs.find((t) => t[0] === tab) || [])[1] || '';

// Each task that the page can start, in the words of the person. Activity lists the tasks with these words.
export const TASKS = {
  discover: 'Find devices', routers: 'Find routers', survey: 'Make the site report', ping: 'Measure the answer time', doctor: 'Check this network', 'who-has': 'Find a point by its name',
  'audit-health': 'Check the health', objects: 'Read the objects', props: 'Read an object', read: 'Read properties', priority: 'Read the priorities', epics: 'Write the conformance text',
  'audit-overrides': 'Look for overrides', write: 'Write a value', 'write-plain': 'Write a property', relinquish: 'Release a priority', create: 'Create an object', delete: 'Delete an object',
  watch: 'Watch points', listen: 'Listen for alarms', alarms: 'Read the alarms', 'event-log': 'Read the alarm history', enrollments: 'Read what can raise an alarm',
  'recipients-show': 'Read the recipients', ack: 'Acknowledge an alarm', 'life-safety': 'Silence or reset life safety', 'recipients-add': 'Add a recipient', 'recipients-remove': 'Remove a recipient',
  'recipients-subscribe': 'Subscribe a recipient', 'recipients-unsubscribe': 'End a subscription', trend: 'Read a trend log', 'schedule-show': 'Read a schedule', 'schedule-set': 'Change a schedule',
  backup: 'Back up', restore: 'Restore', 'file-get': 'Read a file', 'file-put': 'Replace a file', reinit: 'Restart', dcc: 'Change the communication', 'time-check': 'Check the clocks',
  'time-sync': 'Set the clocks', 'who-am-i': 'Ask as a new device', 'you-are': 'Give a number to a device', 'write-group': 'Command a control group', 'text-message': 'Send a text',
  'private-transfer': 'Call a service of the vendor', checkout: 'Run a checkout plan', probe: 'Check how it follows the protocol', 'probe-write': 'Check the writes that it accepts',
  'bbmd-show': 'Read broadcast tables', 'bbmd-add': 'Add BBMDs to a table', 'bbmd-remove': 'Remove a BBMD from a table', 'bbmd-set': 'Replace a broadcast table',
  'bbmd-unregister': 'Remove a foreign device', 'bbmd-run': 'Run a BBMD', 'sc-cert': 'Make test certificates', 'sc-hub': 'Run a hub', sim: 'Simulate devices',
  'serve-check': 'Check a configuration', serve: 'Publish values as a device', snapshot: 'Take a snapshot', diff: 'Compare snapshots', 'ede-export': 'Export the points',
  'ede-check': 'Check an EDE set', 'ede-diff': 'Compare two EDE sets', 'audit-log': 'Read the record of changes', undo: 'Undo a session', 'audit-query': 'Ask a device who did what',
  'audit-notify': 'Report an operation to a device', 'auth-token': 'Ask for an access token', 'site-add': 'Add a site profile', 'site-list': 'Read the site profiles',
  'site-show': 'Read a site profile', 'site-use': 'Choose the default site', 'site-remove': 'Remove a site profile', 'skills-list': 'Read the skills', 'skills-show': 'Read a skill',
  'skills-install': 'Install skills', 'skills-update': 'Update skills', 'skills-remove': 'Remove skills', completion: 'Write the script of a shell', describe: 'Read the reference',
  version: 'Read the version'
};
