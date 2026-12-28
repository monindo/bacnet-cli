// The alarms of one device: the active ones, what can raise one, the history, and who receives them.

import { run } from './api.js';
import { instant, plain, show } from './format.js';
import { C, button, failed, h, loading, locked, pane, state, table, worded } from './parts.js';
import { objectsOf, propose, store } from './store.js';
import { Task } from './task.js';
import { alarmSentence, alarmView } from './view-alarms.js';

const MOST_ROWS = 500;
const SHORT = { 'notification-class': 'nc:', 'notification-forwarder': 'nf:' };
const short = (object) => {
  const [type, instance] = String(object).split(',');
  return SHORT[type] ? SHORT[type] + instance : object;
};

export function eventLog(r) {
  const records = r.records || [];
  return [table('', ['Time', 'Object', 'Event', 'Message'], records.slice(-MOST_ROWS).reverse().map((x) => x.kind === 'notification'
    ? [instant(x.time), plain(x.object), h('span', null, [state(x.toState === 'normal' ? 'ok' : x.toState === 'fault' ? 'error' : 'warning', plain(x.toState)), h('span', { class: 'muted' }, x.fromState ? ' from ' + show(x.fromState) : '')]), plain(x.message)]
    : [instant(x.time), '', x.kind + ' ' + plain(x.value), '']))];
}

// Who receives the notifications of one Notification Class or forwarder, with the changes in place.
export const Recipients = {
  props: { device: String, object: String },
  setup(props) {
    const data = Vue.shallowRef(null);
    const error = Vue.ref(null);
    const object = short(props.object);
    const forwarder = String(props.object).startsWith('notification-forwarder');
    const load = async () => {
      const r = await run('recipients-show', { device: props.device, object: object });
      data.value = r.result;
      error.value = r.result ? null : r.error;
    };
    const change = (operation, x, text) => propose(operation, { device: props.device, object: object, recipient: String(x.recipient), ...(x.processId === null || x.processId === undefined ? {} : { processId: Number(x.processId) }) }, text, load);
    load();
    return () => {
      if (error.value) {
        return failed('The recipients cannot be read', error.value, load);
      }
      if (!data.value) {
        return loading('Reading the recipients.');
      }
      const list = data.value.recipients || [];
      const timed = data.value.subscriptions || [];
      const edit = !store.info.readOnly;
      return h('div', null, [
        list.length ? table('', ['Recipient', 'Process', 'Must confirm', 'Transitions', 'Days', 'Hours', ''],
          list.map((x) => [h('span', { class: 'mono' }, show(x.recipient)), plain(x.processId), x.confirmed ? 'yes' : 'no', (x.transitions || []).length === 3 ? 'all' : (x.transitions || []).join(', '), (x.days || []).length === 7 ? 'every day' : (x.days || []).join(', '),
            String(x.from).startsWith('00:00') && String(x.to).startsWith('23:59') ? 'all day' : plain(x.from) + ' to ' + plain(x.to), edit ? button('Remove…', () => change('recipients-remove', x, 'Remove this recipient?'), { size: 'x-small' }) : '']))
          : h('p', { class: 'muted' }, 'No recipient: this object sends its alarms to nobody.'),
        timed.length ? table('Subscriptions for a limited time', ['Recipient', 'Process', 'Must confirm', 'Minutes left', ''], timed.map((x) => [h('span', { class: 'mono' }, show(x.recipient)), plain(x.processId), x.confirmed ? 'yes' : 'no', plain(x.minutesRemaining),
          edit ? button('End…', () => change('recipients-unsubscribe', x, 'End this subscription?'), { size: 'x-small' }) : ''])) : null,
        !edit ? locked() : h('details', { class: 'edit' }, [h('summary', null, 'Add a recipient'),
          h(Task, { name: 'recipients-add', preset: { device: props.device, object: object }, first: ['recipient', 'processId', 'transitions', 'confirmed'], submit: 'Review the change…', title: 'Add this recipient?', onEnded: load,
            defaults: { recipient: store.info.client || '' }, meta: {
              recipient: { label: 'Recipient', hint: 'An address such as 192.0.2.10, or device:1001. This computer is ' + show(store.info.client || 'not known') + '.' },
              from: { label: 'From this hour', hint: 'In the time of the device, such as 08:00. Empty: the start of the day.' }, to: { label: 'To this hour', hint: 'Such as 18:00. Empty: the end of the day.' } } })]),
        edit && forwarder ? h('details', { class: 'edit' }, [h('summary', null, 'Subscribe for a limited time'),
          h(Task, { name: 'recipients-subscribe', preset: { device: props.device, object: object }, first: ['recipient', 'for'], title: 'Subscribe this recipient?', onEnded: load, defaults: { recipient: store.info.client || '' }, meta: {
            recipient: { label: 'Recipient', hint: 'An address such as 192.0.2.10, or device:1001.' }, for: { label: 'For', presets: ['10m', '1h', '8h', '1d'], hint: 'The subscription ends by itself after this time.' } } })]) : null
      ]);
    };
  }
};

export const DeviceAlarms = {
  props: { device: String },
  setup(props) {
    const id = props.device;
    const chosen = Vue.ref(null);
    return () => {
      const logs = objectsOf(id, ['event-log']);
      const classes = objectsOf(id, ['notification-class', 'notification-forwarder']);
      const open = chosen.value || (store.route.object && classes.some((c) => c.object === store.route.object) ? store.route.object : classes[0] ? classes[0].object : null);
      return h('div', null, [
        pane('Active alarms', 'What is in alarm or not acknowledged now.', [
          h(Task, { name: 'alarms', preset: { devices: [id] }, auto: true, submit: 'Read again', view: alarmView, sentence: alarmSentence, meta: { wait: { hide: true } } })]),
        pane([worded('Who receives the alarms', 'notificationClass')], classes.length ? 'The recipients of a Notification Class of this device. A change here changes the device.' : null, [
          classes.length > 1 ? h(C.VSelect, { id: 'class', class: 'medium mb-3', label: 'Notification Class', density: 'compact', variant: 'outlined', hideDetails: true, modelValue: open, 'onUpdate:modelValue': (v) => { chosen.value = v; },
            items: classes.map((c) => ({ title: c.name + ' · ' + c.object, value: c.object })) }) : classes.length ? h('p', { class: 'muted' }, classes[0].name + ' · ' + classes[0].object) : null,
          open ? h(Recipients, { device: id, object: open, key: open }) : h('p', { class: 'muted' }, 'This device has no Notification Class object: it sends no alarm.')]),
        pane('What can raise an alarm', 'The objects of this device that report events, and their state. Reads only.', [
          h(Task, { name: 'enrollments', preset: { device: id }, submit: 'Read', meta: {
            acknowledgment: { label: 'Only these', titles: { all: 'All', acked: 'Acknowledged', 'not-acked': 'Not acknowledged' } }, class: { label: 'Only this Notification Class', hint: 'Its number.' } },
          view: (d) => [(d.enrollments || []).length ? table('', ['Object', 'Kind of event', 'State', 'Priority', 'Notification Class'], d.enrollments.map((e) => [h('a', { href: '#/device/' + encodeURIComponent(id) + '/points/' + encodeURIComponent(e.object) }, show(e.object)),
            plain(e.eventType), state(e.eventState === 'normal' ? 'ok' : e.eventState === 'fault' ? 'error' : 'warning', plain(e.eventState)), plain(e.priority), plain(e.notificationClass)])) : null] })]),
        pane('Alarm history', logs.length ? 'The records that the device keeps in an Event Log object. Reads only.' : null, [
          logs.length ? h(Task, { name: 'event-log', preset: { device: id }, first: ['object', 'last'], submit: 'Read', view: eventLog,
            defaults: { object: store.route.object && logs.some((l) => l.object === store.route.object) ? store.route.object : logs[0].object, last: 100 }, meta: { object: { label: 'Event log', types: ['event-log'], hint: '' }, last: { hint: 'The newest records. Use From and To in More options for a period.' } } })
            : h('p', { class: 'muted' }, 'This device has no Event Log object: it keeps no history of its alarms.')]),
        h('details', { class: 'pane pad fold' }, [h('summary', null, 'Life safety: silence or reset'),
          h(Task, { name: 'life-safety', preset: { device: id }, first: ['operation', 'object'], submit: 'Review the change…', title: 'Send this to the life-safety objects?',
            warning: 'Use this only when you are responsible for the life-safety system and can see it.', meta: {
              operation: { label: 'What to do', presets: ['silence', 'silence-audible', 'silence-visual', 'unsilence', 'unsilence-audible', 'unsilence-visual', 'reset', 'reset-alarm', 'reset-fault'], hint: 'Silence stops the sounders or the lights. Reset ends an alarm that latched.' },
              object: { label: 'Only this object', types: ['life-safety-point', 'life-safety-zone'], hint: 'Empty: every life-safety object of the device.' } } })])
      ]);
    };
  }
};
