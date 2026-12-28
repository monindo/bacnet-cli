// The points of a device: every object with its value and its state, and the one that is open at the right.

import { count, show } from './format.js';
import { magnify } from './icons.js';
import { C, chip, empty, failed, h, iconButton, loading, locked, more, pick, state } from './parts.js';
import { go, loadObjects, notify, store, watch } from './store.js';
import { Task } from './task.js';
import { ObjectPane } from './view-object.js';

// The kinds of objects, in the words of the work.
export const KINDS = [
  ['inputs', 'Inputs', (t) => /-input$/.test(t) || t === 'accumulator' || t === 'pulse-converter'],
  ['outputs', 'Outputs', (t) => /-output$/.test(t)],
  ['values', 'Values', (t) => /-value$/.test(t) || t === 'loop' || t === 'channel' || t === 'command'],
  ['schedules', 'Schedules', (t) => t === 'schedule' || t === 'calendar'],
  ['logs', 'Logs', (t) => /-log(-multiple)?$/.test(t)],
  ['alarms', 'Alarms', (t) => ['notification-class', 'notification-forwarder', 'event-enrollment', 'alert-enrollment'].includes(t)],
  ['files', 'Files', (t) => t === 'file'],
  ['other', 'Other', () => true]
];

export const kindOf = (type) => KINDS.find((k) => k[2](String(type)))[0];

const text = Vue.ref('');
const kind = Vue.ref('all');
const troubled = Vue.ref(false);

// Opens the points with one kind, or with only the ones that need attention.
export function showKind(k, attention) {
  kind.value = k;
  troubled.value = Boolean(attention);
  text.value = '';
}

const HEADERS = [{ title: 'Name', key: 'name' }, { title: 'Object', key: 'object' }, { title: 'Value', key: 'value', align: 'end' }, { title: 'State', key: 'condition' },
  { title: '', key: 'actions', sortable: false, width: 48 }];

async function follow(device, object) {
  if (await watch(device, [object])) {
    notify('The point is in Watch.');
  }
}

const TOOLS = {
  '+create': ['Create an object', 'Add an object to the device. Changes the device; a delete takes it back.',
    (device) => h(Task, { name: 'create', preset: { device: device }, first: ['type', 'instance', 'name'], title: 'Create this object?', onEnded: () => loadObjects(device, true), meta: {
      type: { label: 'Type of the object', hint: 'Such as analog-value or binary-value.' }, instance: { label: 'Number of the object', hint: 'Empty: the device chooses it.' },
      name: { label: 'Name of the object' }, props: { label: 'Other properties, as a file', hint: 'A text file with one property and its value on each line.' } } })],
  '+read': ['Read chosen properties', 'Read some properties of an object, one element of a list, or the points of a file. Reads only.',
    (device) => h(Task, { name: 'read', preset: { device: device }, first: ['object', 'properties', 'index'], submit: 'Read', meta: {
      properties: { label: 'Properties', hint: 'Their names, one on each line. Empty: the present value.', example: 'description' },
      points: { label: 'Points of a file', hint: 'A CSV file with a column of objects. It replaces the object above.' } } })]
};

const Tool = {
  props: { device: String, tool: String },
  setup(props) {
    return () => {
      const [title, lead, body] = TOOLS[props.tool];
      return h('aside', { class: 'pane detail', 'aria-label': title }, [
        h('div', { class: 'detail-head' }, [h('div', { class: 'heading-text' }, [h('h2', null, title), h('p', { class: 'lead' }, lead)]),
          iconButton('close', 'Close', () => go('device', props.device, 'points'))]),
        props.tool === '+create' && store.info.readOnly ? locked() : body(props.device)
      ]);
    };
  }
};

export const Points = {
  props: { device: String },
  setup(props) {
    const rows = Vue.computed(() => {
      const all = (store.objects[props.device] || {}).rows || [];
      const f = text.value.trim().toLowerCase();
      return all.filter((o) => (kind.value === 'all' || kindOf(o.type) === kind.value) && (!troubled.value || o.condition.kind === 'error' || o.condition.kind === 'warning')
        && (!f || (o.object + ' ' + o.name).toLowerCase().includes(f)));
    });
    return () => {
      const entry = store.objects[props.device] || {};
      const all = entry.rows || [];
      if (!all.length) {
        return h('div', { class: 'pane' }, [entry.error ? failed('The device did not give its objects', entry.error, () => loadObjects(props.device))
          : entry.busy ? loading('Reading the objects and their values.') : empty('No objects', 'The device gave an empty list.')]);
      }
      const selected = store.route.object;
      const counts = Object.fromEntries(KINDS.map(([k]) => [k, all.filter((o) => kindOf(o.type) === k).length]));
      const attention = all.filter((o) => o.condition.kind === 'error' || o.condition.kind === 'warning').length;
      return h('div', { class: selected ? 'work' : '' }, [
        h('div', { class: 'pane' }, [
          h('div', { class: 'filter' }, [
            h(C.VTextField, { id: 'filter', modelValue: text.value, 'onUpdate:modelValue': (v) => { text.value = v || ''; }, placeholder: 'Filter by name or object ( / )', 'aria-label': 'Filter the points', prependInnerIcon: magnify, density: 'compact', variant: 'plain', hideDetails: true, clearable: true }),
            h('span', { class: 'muted' }, rows.value.length === all.length ? count(all.length, 'object', 'objects') : rows.value.length + ' of ' + all.length),
            more('More', [['Create an object…', () => go('device', props.device, 'points', '+create')], ['Read chosen properties', () => go('device', props.device, 'points', '+read')]])
          ]),
          h('div', { class: 'chips', role: 'group', 'aria-label': 'Kinds of objects' }, [
            ...[['all', 'All', all.length], ...KINDS.map(([k, t]) => [k, t, counts[k]])].filter((k) => k[2]).map(([k, t, n]) => chip(t + ' ' + n, kind.value === k, () => { kind.value = k; })),
            attention ? chip('Needs attention ' + attention, troubled.value, () => { troubled.value = !troubled.value; }, 'warn') : null
          ]),
          h(C.VDataTableVirtual, {
            id: 'objects', items: rows.value, headers: HEADERS, itemValue: 'object', density: 'compact', fixedHeader: true, height: rows.value.length > 16 ? 'calc(100vh - 340px)' : undefined, hover: true,
            rowProps: pick((o) => go('device', props.device, 'points', o.object), (o) => o.object === selected)
          }, {
            'item.name': ({ item }) => h('div', { class: 'name', title: item.name }, item.name),
            'item.object': ({ item }) => h('span', { class: 'mono' }, item.object),
            'item.value': ({ item }) => h('div', { class: 'num name' + (item.changed ? ' changed' : ''), key: item.value, title: item.value }, item.value),
            'item.condition': ({ item }) => item.condition.text ? state(item.condition.kind, item.condition.text) : '',
            'item.actions': ({ item }) => item.value === '' ? '' : iconButton('eyeOutline', 'Watch ' + show(item.name || item.object), () => follow(props.device, item.object), { size: 'x-small' }),
            'no-data': () => empty('No match', 'No object of this kind has this text in its name or identifier.')
          })
        ]),
        selected && TOOLS[selected] ? h(Tool, { device: props.device, tool: selected, key: selected }) : selected ? h(ObjectPane, { device: props.device, object: selected, key: props.device + '/' + selected }) : null
      ]);
    };
  }
};
