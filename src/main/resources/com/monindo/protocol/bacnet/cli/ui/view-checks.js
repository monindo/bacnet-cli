// Checks of the site: this network, the health and the clocks of devices, the commands that stay, and a checkout plan.

import { plain, show } from './format.js';
import { button, h, page, pane, table } from './parts.js';
import { errors } from './results.js';
import { propose, store } from './store.js';
import { Task } from './task.js';

const KIND = { priority: 'command at a priority', overridden: 'overridden at the device', 'out-of-service': 'out of service' };

// The commands and overrides of a result, with the release in the row. `again` reads them again after a release.
export function overridesView(d, job, action, again) {
  const release = (x) => x.kind === 'priority' && !store.info.readOnly ? button('Release…', () => propose('relinquish', { device: String(x.device), object: x.object, priority: x.priority }, 'Release this priority?', again), { size: 'x-small' }) : '';
  return [(d.findings || []).length ? table('', ['Device', 'Object', 'Name', 'What', 'Priority', 'Value', ''], d.findings.map((x) => [
    h('a', { href: '#/device/' + encodeURIComponent(x.device) + '/points/' + encodeURIComponent(x.object) }, show(x.device)), h('span', { class: 'mono' }, show(x.object)), x.name, KIND[x.kind] || plain(x.kind),
    x.priority ? h(x.flagged ? 'strong' : 'span', null, String(x.priority)) : '', plain(x.value), release(x)])) : null, errors(d.errors)];
}

export const OVERRIDES = {
  priorities: { label: 'Priorities to flag', hint: 'The numbers of the priorities that must be empty after the work, one on each line. Empty: 8, the manual operator.', example: '8', term: 'priority' },
  maxObjects: { label: 'Most objects of one device' }, wait: { hide: false }
};

const TABS = {
  network: () => pane('This network', 'Check the settings of this session and what the network answers. Reads only.', [
    h(Task, { name: 'doctor', preset: {}, first: [], auto: true, submit: 'Check again', defaults: { wait: '3s' } })]),
  health: () => pane('Health of devices', 'Look for devices that are silent or slow, whose clock is wrong, or whose messages are small. Reads only.', [
    h(Task, { name: 'audit-health', preset: {}, first: ['devices'], submit: 'Check', meta: {
      slow: { label: 'Slow from', presets: ['200ms', '500ms', '1s', '2s'], hint: 'An answer time above this is a finding.' }, drift: { label: 'Clock wrong from', presets: ['10s', '1m', '5m'], hint: 'A difference above this is a finding.' } } })]),
  clocks: () => h('div', null, [
    pane('Clocks', 'Read the time of each device and compare it with this computer. Reads only.', [
      h(Task, { name: 'time-check', preset: {}, first: ['devices'], submit: 'Check the clocks' })]),
    pane('Set the clocks', 'Send the time of this computer. Changes the devices; a device gives no answer to it.', [
      h(Task, { name: 'time-sync', preset: {}, first: ['devices', 'everyone'], submit: 'Review the change…', title: 'Send the time of this computer?', meta: {
        everyone: { label: 'Send one broadcast to every device', hint: 'Also reaches the devices that are not in the list. It has no undo.' },
        utc: { label: 'Send the time as UTC only' }, local: { label: 'Send the local time only' } } })])
  ]),
  overrides: () => pane('Commands and overrides that stay', 'Look for outputs that are held at a priority, overridden at the device or out of service. Reads only; a release changes the device.', [
    h(Task, { name: 'audit-overrides', preset: {}, first: ['devices', 'priorities'], submit: 'Look for them', view: overridesView, meta: OVERRIDES })]),
  checkout: () => pane('Checkout plan', 'Run a plan that commands each point, reads it back and releases it. The report goes into the file of the site.', [
    h(Task, { name: 'checkout', preset: {}, first: ['plan'], submit: 'Review the plan…', title: 'Run this checkout plan?', warning: 'The plan moves real equipment. Each command is released at the end, and when you stop the plan.', meta: {
      plan: { label: 'Plan', hint: 'A text file that lists the points and the values to try. Upload it.' } } })])
};

export const Checks = {
  setup() {
    return () => page('checks', 'Find what is wrong on the site before somebody else does.', (TABS[store.route.tab] || TABS.network)());
  }
};
