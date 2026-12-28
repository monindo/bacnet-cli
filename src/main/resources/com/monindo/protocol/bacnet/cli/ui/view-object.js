// One object of a device: its value, the command that holds it, and its properties. A change starts here.

import { run } from './api.js';
import { PRIORITIES, priorityField } from './fields.js';
import { count, failure, message, plain, show, words } from './format.js';
import { C, button, empty, failed, h, iconButton, loading, locked, state, table, worded } from './parts.js';
import { tree } from './results.js';
import { go, loadObjects, notify, objectsOf, propose, store, watch } from './store.js';
import { Task } from './task.js';

const line = { density: 'compact', variant: 'outlined', hideDetails: true };
const named = (n) => n + (PRIORITIES[n] ? ' · ' + PRIORITIES[n] : '');

// The command of an output: who holds it, what stays after a release, and a write at a priority.
const Command = {
  props: { device: String, object: String },
  emits: ['sent'],
  setup(props, { emit }) {
    const data = Vue.ref(null);
    const error = Vue.ref(null);
    const value = Vue.ref('');
    const priority = Vue.ref(null);
    const binary = props.object.startsWith('binary-');
    const load = async () => {
      const r = await run('priority', { device: props.device, object: props.object });
      data.value = r.result;
      error.value = r.result ? null : r.error;
    };
    const after = async () => {
      await load();
      emit('sent');
    };
    const done = Vue.ref(null);
    // A write shows its result under its button. After a release, the row is gone: the page says it at the bottom.
    const written = (level, text) => async (r) => {
      done.value = r.code === 0 ? ['ok', 'Written: ' + text + ' at priority ' + level + '. Changes has the undo.'] : ['error', message(r.error) || 'The change was not done.'];
      await after();
    };
    const change = (operation, level, text) => {
      done.value = null;
      return operation === 'write' ? propose('write', { device: props.device, object: props.object, priority: level, value: text }, 'Write this value?', written(level, text), true)
        : propose('relinquish', { device: props.device, object: props.object, priority: level }, 'Release this priority?', after);
    };
    load();
    return () => {
      if (error.value) {
        return failed('The priorities cannot be read', error.value, load);
      }
      if (!data.value) {
        return loading('Reading the priorities.');
      }
      const held = (data.value.slots || []).filter((s) => s.value !== null);
      const holder = held[0];
      const rest = held[1] ? plain(held[1].value) + ', held at priority ' + held[1].priority : plain(data.value.relinquishDefault) + ', the relinquish default';
      const taken = priority.value && held.find((s) => s.priority === priority.value);
      const hidden = priority.value && holder && priority.value > holder.priority;
      return h('section', { class: 'command-pane' }, [
        h('h3', null, [worded('Command', 'priority')]),
        h('p', { class: 'lead' }, holder ? 'Held at priority ' + named(holder.priority) + '. After a release: ' + rest + '.'
          : 'Nobody commands it. It has its relinquish default: ' + plain(data.value.relinquishDefault) + '.'),
        ...held.map((s) => h('div', { class: s === holder ? 'slot on' : 'slot', key: s.priority }, [
          h('span', null, named(s.priority)), h('span', { class: 'num' }, plain(s.value)),
          store.info.readOnly ? null : button('Release…', () => change('relinquish', s.priority), { size: 'x-small', variant: 'text', class: 'release' })
        ])),
        store.info.readOnly ? locked() : h('form', {
          class: 'write', onSubmit: (e) => {
            e.preventDefault();
            if (String(value.value).trim() && priority.value) {
              change('write', priority.value, String(value.value).trim());
            }
          }
        }, [
          binary ? h(C.VSelect, { ...line, id: 'value', modelValue: value.value || null, 'onUpdate:modelValue': (v) => { value.value = v || ''; }, label: 'New value', items: ['active', 'inactive'] })
            : h(C.VTextField, { ...line, id: 'value', modelValue: value.value, 'onUpdate:modelValue': (v) => { value.value = v || ''; }, label: 'New value', placeholder: props.object.startsWith('multi-state') ? 'A state: its number or its text' : '21.5', maxlength: 200 }),
          priorityField(priority.value, (v) => { priority.value = v; }, { id: 'priority' }, held.map((s) => s.priority)),
          taken ? h('p', { class: 'taken' }, [state('warning', 'Priority ' + priority.value + ' holds ' + plain(taken.value) + '. A write replaces it.')])
            : hidden ? h('p', { class: 'taken' }, [state('warning', 'Priority ' + holder.priority + ' wins: the output keeps ' + plain(holder.value) + ' until that priority is released.')])
              : !priority.value ? h('p', { class: 'taken hint' }, 'Choose the priority of your role. 8 is the manual operator. Release it at the end of your work.') : null,
          button('Write…', null, { id: 'write', type: 'submit', disabled: !String(value.value).trim() || !priority.value, loading: store.planning }),
          done.value ? h('p', { class: 'taken', id: 'written', role: 'status' }, [state(done.value[0], done.value[1])]) : null
        ])
      ]);
    };
  }
};

// Where the work on this kind of object is.
const PLACES = {
  'trend-log': ['trends', 'See its records'], 'trend-log-multiple': ['trends', 'See its records'], schedule: ['schedules', 'See its week'],
  'event-log': ['alarms', 'See the alarm history'], 'notification-class': ['alarms', 'See who receives the alarms'], 'notification-forwarder': ['alarms', 'See who receives the alarms'],
  file: ['maintenance', 'Read or replace its content']
};

const FIXED = ['object-identifier', 'object-type', 'priority-array', 'property-list', 'status-flags', 'event-state'];

function property(r) {
  if (r.error) {
    return state('error', failure(r.error));
  }
  const inner = r.value && typeof r.value === 'object' && 'value' in r.value ? r.value.value : r.value;
  const text = r.text === null || r.text === undefined ? plain(r.value) : show(r.text);
  return Array.isArray(inner) && inner.length ? h('div', null, [h('span', { class: 'text' }, text.length > 160 ? text.slice(0, 160) + '…' : text), tree(r.value, 0)]) : h('span', { class: 'text' }, text);
}

export const ObjectPane = {
  props: { device: String, object: String },
  setup(props) {
    const results = Vue.shallowRef(null);
    const error = Vue.ref(null);
    const editing = Vue.ref(null);
    const edited = Vue.ref('');
    const load = async () => {
      const r = await run('props', { device: props.device, object: props.object });
      results.value = r.result ? r.result.results || [] : null;
      error.value = r.result ? null : r.error;
    };
    const sent = () => {
      editing.value = null;
      load();
      loadObjects(props.device, true);
    };
    const follow = async () => {
      if (await watch(props.device, [props.object])) {
        notify('The point is in Watch.');
      }
    };
    const edit = (name, text) => {
      editing.value = name;
      edited.value = text;
    };
    const write = () => propose('write-plain', { device: props.device, object: props.object, property: editing.value, value: String(edited.value).trim() }, 'Write this property?', sent);
    load();
    return () => {
      const all = results.value;
      const of = (name) => (all || []).find((r) => r.property === name && !r.error);
      const present = of('present-value');
      const flags = of('status-flags');
      const commandable = Boolean(of('priority-array'));
      const type = props.object.split(',')[0];
      const row = objectsOf(props.device).find((o) => o.object === props.object);
      const place = PLACES[type];
      const cell = (r) => {
        const name = r.property + (r.index === null || r.index === undefined ? '' : '[' + r.index + ']');
        if (editing.value === name) {
          return h('form', { class: 'edit-row', onSubmit: (e) => { e.preventDefault(); write(); } }, [
            h(C.VTextField, { ...line, id: 'edit-value', modelValue: edited.value, 'onUpdate:modelValue': (v) => { edited.value = v || ''; }, 'aria-label': 'New value of ' + name, maxlength: 4096, autofocus: true }),
            button('Write…', null, { type: 'submit', disabled: !String(edited.value).trim(), loading: store.planning }), button('Cancel', () => { editing.value = null; }, { variant: 'text' })]);
        }
        const can = !store.info.readOnly && !r.error && !FIXED.includes(r.property) && !(commandable && r.property === 'present-value') && (r.index === null || r.index === undefined);
        return h('div', { class: 'prop' }, [property(r), can ? iconButton('pencilOutline', 'Write ' + words(r.property), () => edit(name, r.text === null || r.text === undefined ? plain(r.value) : String(r.text)), { size: 'x-small', class: 'edit-button' }) : null]);
      };
      return h('aside', { class: 'pane detail', 'aria-label': 'Object ' + props.object }, [
        h('div', { class: 'detail-head' }, [h('div', { class: 'heading-text' }, [h('h2', { class: 'name' }, of('object-name') ? show(of('object-name').text) : row ? row.name : show(props.object)), h('p', { class: 'mono muted' }, show(props.object))]),
          h('div', { class: 'actions' }, [present ? iconButton('eyeOutline', 'Watch this point', follow, { id: 'watch-object' }) : null, iconButton('refresh', 'Read the object again', load), iconButton('close', 'Close (Esc)', () => go('device', props.device, 'points'), { id: 'close-object' })])]),
        error.value ? failed('The object cannot be read', error.value, load) : !all ? loading('Reading the properties.') : h('div', null, [
          present ? h('p', { class: 'big num' }, show(present.text)) : null,
          flags ? h('p', { class: 'flags' }, [state(/fault/.test(flags.text) ? 'error' : flags.text && flags.text !== 'normal' && !/^0+$/.test(flags.text) ? 'warning' : 'ok', flags.text && !/^0+$/.test(flags.text) ? flags.text : 'normal')]) : null,
          commandable ? h(Command, { device: props.device, object: props.object, onSent: sent }) : null,
          place ? h('p', { class: 'place' }, [button(place[1], () => go('device', props.device, place[0], props.object), { appendIcon: undefined })]) : null,
          h('h3', null, count(all.length, 'property', 'properties')),
          all.length ? table('', ['Property', 'Value'], all.map((r) => [h('span', { title: r.property }, words(r.property) + (r.index === null || r.index === undefined ? '' : ' [' + r.index + ']')), cell(r)])) : empty('No properties', 'The device gave none.'),
          store.info.readOnly ? null : h('details', { class: 'edit' }, [h('summary', null, 'Delete this object'),
            h(Task, { name: 'delete', preset: { device: props.device, object: props.object }, submit: 'Delete…', title: 'Delete this object?', warning: 'The device does not keep the object, and a delete has no undo. Take a snapshot first.', onEnded: () => loadObjects(props.device, true) })])
        ])
      ]);
    };
  }
};
