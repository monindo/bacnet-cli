// The fields of a task. A person picks what the page knows (devices, objects, files) and reads words of the work,
// not the options of a terminal.

import * as api from './api.js';
import { message, show, words } from './format.js';
import { C, button, choice, h, term } from './parts.js';
import { loadObjects, notify, objectsOf, store, title } from './store.js';

const FILES = ['file', 'files', 'set', 'ede'];
const LISTS = ['texts', 'files', 'set', 'ede'];

export const PRIORITIES = { 1: 'manual life safety', 2: 'automatic life safety', 5: 'critical equipment', 6: 'minimum on and off', 8: 'manual operator', 16: 'lowest' };

const line = { density: 'compact', variant: 'outlined', hideDetails: true };

// The words of an argument, wherever it is: its label, its hint, how to pick it. A task can give its own.
export const FIELD = {
  device: { label: 'Device', pick: 'device', hint: 'A device of the list, its number or its address.' },
  devices: { label: 'Devices', pick: 'devices', hint: '' },
  object: { label: 'Object', pick: 'object', hint: 'An object of the device: pick it, or type analog-output,1 or its name.' },
  objects: { label: 'Points', pick: 'objects', hint: 'Pick points of the device, or type them: analog-input,1 or a name.' },
  value: { label: 'Value', hint: 'Such as 21.5, active, the text of a state, or null.' },
  priority: { label: 'Priority', pick: 'priority', term: 'priority' },
  property: { label: 'Property', hint: 'Its name, such as description. Empty: the present value.' },
  index: { label: 'Element number', hint: 'For one element of a property that is a list.' },
  jsonValue: { label: 'The value has a structure, given as JSON' },
  network: { label: 'Network number', hint: 'Only for a device behind a router that you gave by its address.', term: 'network' },
  mac: { label: 'Address on that network', hint: 'In hexadecimal, such as 0a.' },
  wait: { label: 'Wait for the answers', presets: ['1s', '3s', '5s', '10s', '30s'], hint: 'Longer on a slow or large network.' },
  duration: { label: 'Stop after', presets: ['1m', '10m', '1h', '8h'], hint: 'Empty: until you stop it.' },
  count: { label: 'Stop after this many', hint: 'Empty: no limit.' },
  last: { label: 'Last records', hint: 'How many of the newest records.' },
  from: { label: 'From', hint: 'A date and time, such as 2026-01-31T08:00.' },
  to: { label: 'To', hint: 'A date and time, such as 2026-01-31T18:00.' },
  limit: { label: 'At most', hint: 'The most records to read.' },
  source: { label: 'Your name', hint: 'The device records it with the change.' },
  processId: { label: 'Process identifier', hint: 'Empty: 0.', term: 'processId' },
  maxSize: { label: 'Largest file, in octets', hint: 'A larger file is refused.' },
  maxObjects: { label: 'Most objects of one device' },
  bind: { label: 'Address of this computer', hint: 'The IP address of the network interface to use, such as 192.0.2.10.' },
  port: { label: 'UDP port', hint: '47808 is the usual one. It must be free on this computer.' },
  broadcast: { label: 'Broadcast address', hint: 'The one of that network interface, such as 192.0.2.255.' },
  bbmd: { label: 'BBMD', hint: 'The address of the BBMD, such as 192.0.2.1.', term: 'bbmd' },
  charset: { label: 'Character set of the files', hint: 'Empty: UTF-8.' },
  strict: { label: 'Refuse the set at the first row that is wrong' },
  prefix: { label: 'Name of the set', hint: 'The first part of the file names: Site for Site_EDE.csv.' },
  instance: { label: 'Device number', term: 'instance' },
  name: { label: 'Name' },
  confirmed: { label: 'The recipient must confirm each notification' },
  transitions: { label: 'Transitions', hint: 'Empty: all three.', term: 'transition', items: ['to-offnormal', 'to-fault', 'to-normal'] },
  days: { label: 'Days', hint: 'Empty: every day.', items: ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'] },
  unconfirmed: { label: 'Do not ask for an answer' },
  everyone: { label: 'Send to every device, as one broadcast' },
  vendor: { label: 'Vendor number', hint: 'The number that the vendor has from the standards body.' },
  model: { label: 'Model' },
  serial: { label: 'Serial number' },
  file: { label: 'File' },
  files: { label: 'Files' },
  stateDir: { label: 'Keep the accepted writes under this name', hint: 'The devices find them again at the next start.' },
  out: { label: 'Keep the token under this name', hint: 'A file on this computer. The page never shows it.' }
};

const camel = (option) => option.replace(/-([a-z])/g, (m, c) => c.toUpperCase());

export const label = (a, meta) => (meta && meta.label) || (FIELD[a.name] || {}).label || words(a.name);

// A description of the command in the words of the page: its options become the names of the fields.
function plainWords(text, op) {
  const named = (o) => {
    const a = op.args.find((x) => x.name === camel(o));
    return '\u201c' + (a ? label(a) : words(o)) + '\u201d';
  };
  return show(String(text || '')
    .replace(/'bacnet snapshot'/g, 'a snapshot').replace(/'bacnet trend --output csv'/g, 'a trend log saved as CSV').replace(/'bacnet ([a-z -]+)'/g, '$1')
    .replace(/the environment variable [A-Z_]+ or a prompt/g, 'a question of this page')
    .replace(/[;,]? ?beyond it, exit code [0-9]+/g, '').replace(/run until Ctrl\+C|until Ctrl\+C/g, 'until you stop it')
    .replace(/;? ?[Rr]epeat (it|the option)( for (more|each one))?/g, '; one on each line').replace(/\. ?; /g, '; ').replace(/^; o/, 'O')
    .replace(/--([a-z][a-z-]*)/g, (m, o) => named(o)));
}

// The files that a person can choose: results of tasks and kept files.
function known(match) {
  const made = Object.values(store.jobs).filter((j) => j.ended).reverse().flatMap((j) => (j.files || []).map((f) => ({ name: f.name, title: show(f.name) + ', task ' + j.id, value: 'j:' + j.id + '/' + f.name })));
  const kept = (store.info.kept || []).flatMap((k) => (k.files || []).map((f) => ({ name: f, title: show(k.name + '/' + f) + ', kept', value: 'k:' + k.area + '/' + k.name + '/' + f })));
  return [...made, ...kept].filter((x) => !match || match.test(x.name));
}

const FileField = {
  props: { arg: Object, label: String, modelValue: null, id: String, match: RegExp },
  emits: ['update:modelValue'],
  setup(props, { emit }) {
    const names = Vue.reactive({});
    const busy = Vue.ref(false);
    const input = Vue.ref(null);
    const many = LISTS.includes(props.arg.kind);
    const chosen = () => many ? props.modelValue || [] : props.modelValue ? [props.modelValue] : [];
    const send = async (e) => {
      const files = [...e.target.files];
      e.target.value = '';
      busy.value = true;
      const got = [];
      for (const f of files) {
        const r = await api.upload(f.name, f);
        if (r.error) {
          notify(message(r.error), true);
        } else {
          names[r.file] = r.name;
          got.push(r.file);
        }
      }
      busy.value = false;
      if (got.length) {
        emit('update:modelValue', many ? [...chosen(), ...got] : got[0]);
      }
    };
    return () => h('div', { class: 'file' }, [
      h(C.VSelect, {
        ...line, id: props.id, label: props.label, modelValue: many ? chosen() : props.modelValue || null, 'onUpdate:modelValue': (v) => emit('update:modelValue', v || (many ? [] : null)),
        items: [...known(props.match), ...chosen().filter((x) => x.startsWith('u:')).map((x) => ({ title: show(names[x] || 'file ' + x), value: x }))],
        multiple: many, chips: many, closableChips: many, clearable: true, noDataText: 'No file yet: upload one'
      }),
      h('input', { ref: input, type: 'file', multiple: many, class: 'hidden', tabindex: -1, 'aria-label': 'Upload: ' + props.label, onChange: send }),
      button(many ? 'Upload files…' : 'Upload…', () => input.value.click(), { loading: busy.value })
    ]);
  }
};

const deviceItems = () => Object.keys(store.devices).map((d) => ({ title: title(d) + ' · ' + d, value: d }));

const text = (v) => v && typeof v === 'object' ? v.value : v;

// The devices of a task on several of them: the ones that the person chose, or all that answer.
const Scope = {
  props: { values: Object, id: String, all: Boolean },
  setup(props) {
    const v = props.values;
    if (v.devices === undefined && v.all === undefined) {
      const first = store.chosen.length ? [...store.chosen] : store.route.device ? [store.route.device] : [];
      v.devices = first;
      v.all = props.all && !first.length;
    }
    return () => h('div', { class: 'scope' }, [
      props.all ? choice(v.all ? 'all' : 'some', [['some', 'Chosen devices'], ['all', 'Every device that answers']], (x) => { v.all = x === 'all'; }, 'Which devices') : null,
      v.all ? h('p', { class: 'hint' }, 'One broadcast question finds them first.') : h(C.VCombobox, {
        ...line, id: props.id, label: 'Devices', modelValue: v.devices || [], 'onUpdate:modelValue': (x) => { v.devices = (x || []).map(text).map((d) => String(d).trim()).filter(Boolean); },
        items: deviceItems(), returnObject: false, multiple: true, chips: true, closableChips: true, placeholder: 'Pick devices, or type a number or an address'
      })
    ]);
  }
};

// An object of a device, or several: the list is the one of the device, read when it is not there yet.
const ObjectPick = {
  props: { device: String, types: Array, many: Boolean, modelValue: null, label: String, id: String },
  emits: ['update:modelValue'],
  setup(props, { emit }) {
    Vue.watch(() => props.device, (d) => {
      if (d && store.devices[d] && !store.objects[d]) {
        loadObjects(d, true);
      }
    }, { immediate: true });
    return () => h(C.VCombobox, {
      ...line, id: props.id, label: props.label, items: objectsOf(props.device, props.types).map((o) => ({ title: o.name ? o.name + ' · ' + o.object : o.object, value: o.object })),
      modelValue: props.many ? props.modelValue || [] : props.modelValue || '', returnObject: false, multiple: props.many, chips: props.many, closableChips: props.many,
      'onUpdate:modelValue': (x) => emit('update:modelValue', props.many ? (x || []).map(text).map((o) => String(o).trim()).filter(Boolean) : String(text(x) || '').trim()),
      loading: Boolean(props.device && (store.objects[props.device] || {}).busy), noDataText: props.device ? 'Type an object, such as analog-input,1' : 'Choose the device first'
    });
  }
};

export const priorityField = (value, set, props, held) => h(C.VSelect, {
  ...line, label: 'Priority', modelValue: value || null, 'onUpdate:modelValue': set, clearable: true,
  items: Array.from({ length: 16 }, (_, i) => ({ title: (i + 1) + (PRIORITIES[i + 1] ? ' · ' + PRIORITIES[i + 1] : '') + (held && held.includes(i + 1) ? ' (in use)' : ''), value: i + 1 })), ...props
});

function control(op, a, values, id, m, ctx) {
  const common = { ...line, id: id, label: label(a, m) + (a.required ? ' *' : ''), 'aria-describedby': id + '-text' };
  const v = values[a.name];
  const set = (x) => { values[a.name] = x; };
  const pickAs = m.pick;
  if (pickAs === 'devices') {
    return h(Scope, { values: values, id: id, all: op.args.some((x) => x.name === 'all') });
  }
  if (pickAs === 'device') {
    return h(C.VCombobox, { ...common, items: deviceItems(), returnObject: false, modelValue: v || '', 'onUpdate:modelValue': (x) => set(String(text(x) || '').trim()), placeholder: 'A number or an address' });
  }
  if (pickAs === 'object' || pickAs === 'objects') {
    return h(ObjectPick, { id: id, label: common.label, device: ctx.device ? String(ctx.device) : values.device ? String(values.device) : '', types: m.types, many: pickAs === 'objects', modelValue: v, 'onUpdate:modelValue': set });
  }
  if (pickAs === 'priority') {
    return priorityField(v, set, { id: id, label: common.label, 'aria-describedby': id + '-text' });
  }
  if (a.kind === 'flag') {
    return h(C.VCheckbox, { ...common, label: label(a, m), modelValue: Boolean(v), 'onUpdate:modelValue': set });
  }
  if (a.kind === 'choice') {
    return h(C.VSelect, { ...common, modelValue: v || null, 'onUpdate:modelValue': set, items: a.choices.map((c) => ({ title: (m.titles || {})[c] || words(c), value: c })), clearable: !a.required });
  }
  if (a.kind === 'config') {
    return h(C.VSelect, { ...common, modelValue: v === undefined ? null : v, 'onUpdate:modelValue': set, items: store.info.configurations.map((c, i) => ({ title: show(c.replace(/^.*[\\/]/, '')), value: i })), noDataText: 'None was named at the start of the program' });
  }
  if (FILES.includes(a.kind)) {
    return h(FileField, { arg: a, label: common.label, id: id, match: m.match, modelValue: v, 'onUpdate:modelValue': set });
  }
  if (a.kind === 'texts' && m.items) {
    return h(C.VSelect, { ...common, items: m.items, modelValue: v || [], 'onUpdate:modelValue': set, multiple: true, chips: true, closableChips: true });
  }
  if (a.kind === 'texts') {
    return h(C.VTextarea, { ...common, modelValue: Array.isArray(v) ? v.join('\n') : v || '', 'onUpdate:modelValue': set, rows: m.rows || 2, autoGrow: true, maxRows: 8, placeholder: m.example || 'One on each line' });
  }
  if (m.presets || a.kind === 'duration') {
    return h(C.VCombobox, { ...common, items: m.presets || ['3s', '1m', '10m', '1h'], modelValue: v || '', 'onUpdate:modelValue': (x) => set(String(x || '').trim()), placeholder: m.example || '3s, 5m, 1h', clearable: !a.required });
  }
  return h(C.VTextField, { ...common, modelValue: v === undefined || v === null ? '' : v, 'onUpdate:modelValue': set, type: a.kind === 'integer' ? 'number' : 'text', min: a.min, max: a.kind === 'integer' ? a.max : undefined, placeholder: m.example, maxlength: 4096, autocomplete: 'off' });
}

// One field: its control, and one line that helps. `meta` has the words of the task; `ctx` has the open device.
export function field(op, a, values, id, meta, ctx) {
  const m = { ...(FIELD[a.name] || {}), ...(meta || {}) };
  const hint = m.hint !== undefined ? m.hint : plainWords(a.description, op);
  return h('div', { class: m.pick === 'devices' || m.wide ? 'field wide' : 'field', key: a.name }, [
    control(op, a, values, id, m, ctx || {}),
    hint || m.term ? h('p', { id: id + '-text', class: 'hint' }, [hint, m.term ? term(m.term) : null]) : null
  ]);
}

// The arguments for the server. An empty field is not sent.
export function collect(op, values, preset) {
  const out = { ...preset };
  const scope = op.args.some((a) => a.name === 'all') && !('devices' in out);
  for (const a of op.args) {
    if (a.name in out) {
      continue;
    }
    const v = values[a.name];
    if (scope && a.name === 'devices' && values.all) {
      continue;
    }
    if (v === undefined || v === null || v === '' || v === false || (Array.isArray(v) && !v.length)) {
      continue;
    }
    if (a.kind === 'integer') {
      out[a.name] = Number(v);
    } else if (a.kind === 'texts') {
      const list = (Array.isArray(v) ? v : String(v).split('\n')).map((x) => String(x).trim()).filter(Boolean);
      if (list.length) {
        out[a.name] = list;
      }
    } else if (['text', 'duration', 'kept_dir', 'kept_file'].includes(a.kind)) {
      if (String(v).trim()) {
        out[a.name] = String(v).trim();
      }
    } else {
      out[a.name] = v;
    }
  }
  return out;
}
