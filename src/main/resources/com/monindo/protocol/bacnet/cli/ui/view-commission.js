// Work on devices that are new on the site, and on groups of devices that take one command.

import { button, h, page, pane, worded } from './parts.js';
import { go, store } from './store.js';
import { Task } from './task.js';

const IDENTITY = { vendor: { hint: 'The number of the vendor of the device, 0 to 65535.' }, model: { hint: 'As the device gives it.' }, serial: { hint: 'As the label of the device gives it.' } };

const TABS = {
  new: () => h('div', null, [
    pane('Give a number to a new device', 'Tell the device with this vendor, model and serial number which device number it has. Changes that device.', [
      h(Task, { name: 'you-are', preset: {}, first: ['vendor', 'model', 'serial', 'instance'], submit: 'Review the change…', title: 'Give this identity to the device?', meta: {
        ...IDENTITY, instance: { label: 'Device number to give', hint: 'It must be free on the whole site, 0 to 4194302. Find devices first to see the numbers in use.', term: 'instance' },
        mac: { label: 'Address to give', hint: 'For a device on a network that needs one. In hexadecimal.' } } }),
      h('p', { class: 'actions line' }, [h('span', { class: 'muted' }, 'A new device asks for its number by itself. To see the question:'), button('Listen for messages', () => go('alarms', 'live'))])]),
    pane('Ask as a new device', 'Send the question of a device that has no number yet, to test that a supervisor answers it. Every device receives it.', [
      h(Task, { name: 'who-am-i', preset: {}, first: ['vendor', 'model', 'serial'], submit: 'Review the request…', title: 'Send this question to every device?', meta: IDENTITY })])
  ]),
  groups: () => pane([worded('Command a control group', 'group')], 'Write values to the channels of a group, in one device or in every device. A device gives no answer: read a member to see the result.', [
    h(Task, { name: 'write-group', preset: {}, first: ['group', 'channels', 'priority', 'to', 'everyone'], submit: 'Review the change…', title: 'Write to this control group?', meta: {
      group: { label: 'Number of the group', hint: '1 to 4294967295.' },
      channels: { label: 'Channels and their values', hint: 'One channel on each line: its number, then its value. A value is a number, active, inactive, or null.', example: '1=21.5', wide: true },
      to: { label: 'Only this device', pick: 'device', hint: 'Empty with the box below: every device.' }, everyone: { label: 'Send to every device, on all networks', hint: 'This has no undo.' },
      inhibitDelay: { label: 'Write without the delays of the channels' },
      layout: { label: 'Form of the request', hint: 'Use another form than standard only for a device that does not read the standard one.', titles: { standard: 'Standard', 'priority-first-tagged-value': 'Priority first, tagged value', 'priority-first-untagged-value': 'Priority first, plain value' } } } })])
};

export const Commission = {
  setup() {
    return () => page('commission', 'Bring new devices to the site, and command groups of them.', (TABS[store.route.tab] || TABS.new)());
  }
};
