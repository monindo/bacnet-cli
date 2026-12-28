// The work on one device as a whole: backup, restart, communication, files, messages and its conformance text.

import { C, h, locked, pane, worded } from './parts.js';
import { objectsOf, store } from './store.js';
import { Task } from './task.js';

const STEPS = {
  warmstart: 'Warm start', coldstart: 'Cold start', 'activate-changes': 'Activate the changes that wait', 'start-backup': 'Step: start a backup', 'end-backup': 'Step: end a backup',
  'start-restore': 'Step: start a restore', 'end-restore': 'Step: end a restore', 'abort-restore': 'Step: abandon a restore'
};
const TALK = { enable: 'Allow again', 'disable-initiation': 'Stop what the device starts by itself', disable: 'Stop everything, its answers too' };
const INSTANCE = { label: 'Number of the device', hint: 'Only when you opened the device by its address.' };

export const Maintenance = {
  props: { device: String },
  setup(props) {
    const id = props.device;
    const file = Vue.ref(null);
    return () => {
      const files = objectsOf(id, ['file']);
      const open = file.value || (store.route.object && files.some((f) => f.object === store.route.object) ? store.route.object : files[0] ? files[0].object : null);
      const ro = store.info.readOnly;
      return h('div', null, [
        ro ? h('div', { class: 'pane pad' }, [locked(), h('p', { class: 'hint' }, 'Backup, restore, restart, communication and messages change the device: this tab does not show them.')]) : null,
        h('div', { class: 'columns' }, [
          h('div', null, [
            ro ? null : pane([worded('Back up', 'backup')], 'Save the configuration files of the device on this computer. The device can stop its control during the backup.', [
              h(Task, { name: 'backup', preset: { device: id }, submit: 'Back up…', title: 'Back up this device?' })]),
            ro ? null : pane('Restore', 'Write a backup to the device. It stops its control and restarts.', [
              h(Task, { name: 'restore', preset: { device: id }, first: ['files'], submit: 'Restore…', title: 'Restore this device?', warning: 'Do not stop the task while it runs: the device could stay without a configuration.', meta: {
                files: { label: 'Files of the backup', hint: 'All files of one backup, with backup.json. Pick a backup of this page, or upload its files.' } } })]),
            pane('Files', files.length ? 'Read the content of a File object, or replace it.' : null, files.length ? [
              files.length > 1 ? h(C.VSelect, { class: 'medium mb-3', label: 'File', density: 'compact', variant: 'outlined', hideDetails: true, modelValue: open, 'onUpdate:modelValue': (v) => { file.value = v; },
                items: files.map((f) => ({ title: (f.name || f.object) + ' · ' + f.object, value: f.object })) }) : h('p', { class: 'muted' }, (files[0].name || files[0].object) + ' · ' + files[0].object),
              h(Task, { key: 'get' + open, name: 'file-get', preset: { device: id, object: open }, submit: 'Read the file' }),
              h('details', { class: 'edit' }, [h('summary', null, 'Replace its content'),
                h(Task, { key: 'put' + open, name: 'file-put', preset: { device: id, object: open }, first: ['file'], submit: 'Review the change…', title: 'Replace the content of this file?', meta: { file: { label: 'New content', hint: 'A file of this computer.' } } })])
            ] : [h('p', { class: 'muted' }, 'This device has no File object.')])
          ]),
          h('div', null, [
            ro ? null : pane([worded('Restart', 'restart')], 'Restart the device, or make it use changes that wait. Its control stops during a restart.', [
              h(Task, { name: 'reinit', preset: { device: id }, first: ['state'], submit: 'Restart…', title: 'Send this to the device?', meta: {
                state: { label: 'What to do', titles: STEPS, hint: 'The steps are the parts of a backup or a restore by hand.' }, instance: INSTANCE } })]),
            ro ? null : pane([worded('Communication', 'communication')], 'Make the device quiet for a time, or allow it again.', [
              h(Task, { name: 'dcc', preset: { device: id }, first: ['state', 'duration'], submit: 'Review the change…', title: 'Change the communication of this device?', meta: {
                state: { label: 'What to do', titles: TALK, hint: 'When everything is stopped, the device answers only a request to allow it again.' },
                duration: { label: 'For this many minutes', presets: null, hint: 'Give a time, so that a mistake ends by itself. Empty: until you allow it again.' }, instance: INSTANCE } })]),
            ro ? null : pane('Messages', 'Send a text to the device, or call a service that only its vendor describes.', [
              h(Task, { name: 'text-message', preset: { device: id }, first: ['text', 'urgent'], submit: 'Review the message…', title: 'Send this text?', meta: {
                text: { label: 'Text', hint: 'What a display or a log of the device shows.' }, urgent: { label: 'Urgent', hint: '' }, class: { label: 'Kind of message', hint: 'A number or a text that the device knows.' },
                sourceDevice: { label: 'Sent in the name of this device number' } } }),
              h('details', { class: 'edit' }, [h('summary', null, 'A service of the vendor'),
                h(Task, { name: 'private-transfer', preset: { device: id }, first: ['vendor', 'service', 'params'], submit: 'Review the request…', title: 'Call this service of the vendor?',
                  warning: 'The page does not know what the service does. Read the document of the vendor first.', meta: {
                    vendor: { label: 'Vendor number' }, service: { label: 'Service number' }, params: { label: 'Parameters', hint: 'As the document of the vendor gives them.' } } })])]),
            pane([worded('Conformance text', 'epics')], 'Write what the device supports as an EPICS text, for a test tool. Reads only.', [
              h(Task, { name: 'epics', preset: { device: id }, submit: 'Write the text' })])
          ])
        ])
      ]);
    };
  }
};
