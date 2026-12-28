// What was changed: the record that this program keeps of its own changes, and the audit logs of devices.

import { run } from './api.js';
import { count, instant, plain, show } from './format.js';
import { TASKS } from './nav.js';
import { C, button, empty, failed, h, loading, locked, page, pane, table } from './parts.js';
import { propose, store, title } from './store.js';
import { Task } from './task.js';

const VIA = { ui: 'this page', cli: 'the terminal', mcp: 'an AI agent' };
const OPERATION = { hint: 'Such as write, create, delete, acknowledge-alarm, device-reset, device-backup or device-restore.' };

const Record = {
  setup() {
    const data = Vue.shallowRef(null);
    const error = Vue.ref(null);
    const last = Vue.ref(100);
    const older = Vue.ref(false);
    const load = async () => {
      const r = await run('audit-log', { last: last.value, ...(older.value ? { allFiles: true } : {}) });
      data.value = r.result;
      error.value = r.result ? null : r.error;
    };
    load();
    return () => {
      const only = store.changesOf;
      const all = data.value ? [...data.value.entries].reverse() : [];
      const entries = only ? all.filter((e) => String(e.device) === String(only)) : all;
      const first = new Set();
      // An undo is for a session that changed a value: the record has the value from before.
      const undoable = new Set(all.filter((e) => e.before !== undefined && e.before !== null && e.result === 'ok').map((e) => e.session));
      return h('div', null, [
        pane('Changes sent from this computer', 'Each change that this program sent, with the value from before. An undo puts the values of one session back.', [
          only ? h('p', { class: 'chosen' }, [h('strong', null, 'Only ' + title(only)), button('Show all devices', () => { store.changesOf = null; }, { variant: 'text' })]) : null,
          error.value ? failed('The record cannot be read', error.value, load) : !data.value ? loading('Reading the record.')
            : !entries.length ? empty('No change yet', 'A change that you send from this page, from the terminal or from an agent shows here.')
              : table(count(entries.length, 'change', 'changes') + ', the newest first', ['Time', 'From', 'What', 'Device', 'Object', 'Priority', 'Before', 'Sent', 'Result', ''], entries.map((e) => {
                const top = !first.has(e.session);
                first.add(e.session);
                return [instant(e.time), VIA[e.via] || plain(e.via), TASKS[String(e.command).replace(/ /g, '-')] || plain(e.command), e.device === undefined || e.device === null ? '' : h('a', { href: '#/device/' + encodeURIComponent(e.device) }, show(e.device)),
                  [e.object, e.property].filter(Boolean).map(show).join(' '), plain(e.priority), plain(e.before), e.sent === undefined ? plain(e.request) : plain(e.sent), plain(e.result),
                  top && undoable.has(e.session) && !store.info.readOnly ? button('Undo this session…', () => propose('undo', { session: e.session }, 'Undo this session?', load), { size: 'x-small', title: 'Session ' + show(e.session) }) : h('span', { class: 'mono muted', title: 'Session ' + show(e.session) }, show(String(e.session).slice(0, 8)))];
              })),
          store.info.readOnly ? locked() : null,
          data.value ? h('p', { class: 'muted' }, 'The record is the file ' + show(data.value.file) + '.') : null
        ], { actions: [
          h(C.VSelect, { modelValue: last.value, 'onUpdate:modelValue': (v) => { last.value = v; load(); }, items: [20, 100, 1000], label: 'Last', density: 'compact', variant: 'outlined', hideDetails: true, class: 'short' }),
          h(C.VCheckbox, { modelValue: older.value, 'onUpdate:modelValue': (v) => { older.value = v; load(); }, label: 'Older files too', density: 'compact', hideDetails: true }), button('Read again', load)] }),
        h('p', { class: 'muted under' }, 'A request to every device, a deleted object and a restart have no undo. A value that somebody changed after you is not put back.')
      ]);
    };
  }
};

const Devices = () => h('div', null, [
  pane('Ask a device who did what', 'Read the Audit Log object of a device: the operations on one device, or those that one device asked for. Reads only.', [
    h(Task, { name: 'audit-query', preset: {}, defaults: { device: store.route.device || '' }, first: ['device', 'log', 'target', 'source'], submit: 'Read', meta: {
      device: { label: 'Device that keeps the log', hint: '' }, log: { label: 'Audit log', pick: 'object', types: ['audit-log'], hint: 'An Audit Log object of that device.' },
      target: { label: 'Operations on this device number', hint: 'Give this, or the box at the right.' }, source: { label: 'Operations that this device number asked for', hint: '' },
      object: { label: 'Only this object', pick: null, hint: 'Such as analog-value,10.' }, property: { label: 'Only this property', hint: 'With a device number in the first box.' },
      priority: { label: 'Only this priority', pick: null, hint: '1 to 16.' }, operation: { label: 'Only these operations', ...OPERATION }, result: { label: 'Only with this result', titles: { all: 'All', succeeded: 'Succeeded', failed: 'Failed' } },
      fromSequence: { label: 'Start at this record number' }, limit: { hint: 'Empty: 1000.' } } })]),
  pane('Report an operation to a device', 'Tell a device that keeps an audit log who did what. The device records what you give and cannot check it: report only what happened.', [
    h(Task, { name: 'audit-notify', preset: {}, defaults: { device: store.route.device || '' }, first: ['device', 'operation', 'source', 'target', 'object', 'value'], submit: 'Review the report…', title: 'Send this report?', meta: {
      device: { label: 'Device that keeps the log', hint: '' }, operation: { label: 'What was done', ...OPERATION }, source: { label: 'Number of the device that asked', pick: null, hint: '0 to 4194302.' },
      target: { label: 'Number of the device that it was done on', hint: '0 to 4194302.' }, object: { label: 'Object of that device', pick: null, hint: 'Such as analog-value,10.' },
      property: { hint: 'With an object.' }, priority: { pick: null, hint: 'The priority of a write, 1 to 16.' }, value: { label: 'Value that was written' },
      error: { label: 'It failed with this error', hint: 'Such as property:write-access-denied. Empty: it succeeded.' }, comment: { label: 'Comment' }, user: { label: 'Number of the user' }, role: { label: 'Number of the role of the user' } } })])
]);

export const Changes = {
  setup() {
    return () => page('changes', 'What was changed, by whom, and how to take it back.', store.route.tab === 'devices' ? Devices() : h(Record));
  }
};
