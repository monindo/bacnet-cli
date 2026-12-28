// The checks of one device: its health, the commands that stay, and how it follows the protocol.

import { h, pane } from './parts.js';
import { Task } from './task.js';
import { OVERRIDES, overridesView } from './view-checks.js';

const WRITES = {
  object: { label: 'Objects to write', hint: 'Outputs or values of the bench device, one on each line: analog-output,1. At most 16.', example: 'analog-output,1', wide: true },
  priority: { label: 'Priority of the test writes', hint: 'A priority that nothing else uses on the bench.' },
  allowObjects: { label: 'Create and delete objects', hint: 'Also adds and removes a recipient of each Notification Class, and writes the week of each Schedule back.' },
  allowFile: { label: 'Write the files back', hint: 'Writes the present content of each File object again.' },
  acknowledge: { label: 'Acknowledge an alarm of this object', hint: 'One transition is acknowledged. Nothing takes this back.', pick: 'object' },
  timeSync: { label: 'Set the clock', hint: 'Sends the time of this computer. Nothing takes this back.' },
  communicationControl: { label: 'Stop the communication for a moment', hint: 'For one minute at most, then the device is allowed again. The page asks for the password of the device.' },
  backup: { label: 'Run a backup', hint: 'Runs the backup of the device and reads its configuration files.' },
  restore: { label: 'Restore that backup', hint: 'Only with the backup. A failure can leave the device without a configuration.' },
  restart: { label: 'Restart the device', hint: 'A warm start; the check waits until the device answers. Its outputs can move.' }
};

export const DeviceChecks = {
  props: { device: String },
  setup(props) {
    const id = props.device;
    return () => h('div', null, [
      pane('Health', 'Its answer time, the difference of its clock and the size of its messages. Reads only.', [
        h(Task, { name: 'audit-health', preset: { devices: [id] }, submit: 'Check', meta: { wait: { hide: true },
          slow: { label: 'Slow from', presets: ['200ms', '500ms', '1s', '2s'], hint: 'An answer time above this is a finding.' }, drift: { label: 'Clock wrong from', presets: ['10s', '1m', '5m'], hint: 'A difference above this is a finding.' } } })]),
      pane('Commands and overrides that stay', 'The outputs that are held at a priority, overridden at the device or out of service. Reads only; a release changes the device.', [
        h(Task, { name: 'audit-overrides', preset: { devices: [id] }, first: ['priorities'], submit: 'Look for them', view: overridesView, meta: { ...OVERRIDES, wait: { hide: true } } })]),
      pane('How it follows the protocol', 'Ask the device for what each device must answer, and compare. It changes no value and no configuration.', [
        h(Task, { name: 'probe', preset: { device: id }, first: ['maxObjects', 'noCov'], submit: 'Check the device', meta: {
          maxObjects: { label: 'Most objects to read', hint: 'Fewer objects make the check faster.' }, noCov: { label: 'Do not try subscriptions', hint: 'For a device that has few of them and needs them all.' },
          wait: { label: 'Wait for the answers' } } })]),
      pane('The writes that it accepts', 'Try each kind of change that you allow below, then put the values back. Changes the device.', [
        h(Task, { name: 'probe-write', preset: { device: id }, first: ['object', 'priority', 'allowObjects', 'allowFile', 'timeSync', 'communicationControl', 'backup', 'restore', 'restart', 'acknowledge'],
          submit: 'Review the plan…', title: 'Run these write checks?', warning: 'Use a device on a bench, not one that controls equipment.', meta: WRITES })])
    ]);
  }
};
