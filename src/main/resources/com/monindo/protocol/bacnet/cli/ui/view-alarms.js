// The alarms of several devices: the ones that are active, and the ones that come while you listen.

import * as api from './api.js';
import { count, failure, instant, plain, show } from './format.js';
import { C, button, h, page, pane, state, table } from './parts.js';
import { go, openDevice, propose, store, title } from './store.js';
import { Task } from './task.js';

const kind = (s) => s === 'normal' ? 'ok' : s === 'fault' ? 'error' : 'warning';

// When the alarm took the state that it has.
function since(e) {
  const t = e.timeStamps || {};
  const key = e.eventState === 'normal' ? 'to-normal' : e.eventState === 'fault' ? 'to-fault' : 'to-offnormal';
  return t[key] ? instant(t[key]) : '';
}

export const alarmSentence = (d) => {
  const events = (d.devices || []).flatMap((x) => x.events || []);
  const waiting = events.filter((e) => (e.unacknowledged || []).length).length;
  return [events.length ? 'warning' : 'ok', events.length ? count(events.length, 'active alarm', 'active alarms') + (waiting ? ', ' + waiting + ' not acknowledged' : ', all acknowledged') : 'No active alarm'];
};

// The active alarms of a result, with the acknowledgement in the row. `again` reads them again after a change.
export function alarmView(d, job, action, again) {
  const list = (d.devices || []).flatMap((x) => (x.events || []).map((e) => ({ ...e, device: String(x.device) })));
  const failedOnes = (d.devices || []).filter((x) => x.error);
  const one = (d.devices || []).length === 1;
  const waits = list.some((e) => (e.unacknowledged || []).length);
  const acknowledge = (e, t) => propose('ack', { device: e.device, object: e.object, transition: t, ...(store.operator.trim() ? { source: store.operator.trim() } : {}) }, 'Acknowledge this alarm?', again);
  return [
    waits && !store.info.readOnly ? h('div', { class: 'toolbar' }, [h(C.VTextField, { id: 'operator', modelValue: store.operator, 'onUpdate:modelValue': (v) => { store.operator = v || ''; }, label: 'Acknowledge as', placeholder: 'Your name', density: 'compact', variant: 'outlined', hideDetails: true, maxlength: 64, class: 'medium' }),
      h('span', { class: 'hint' }, 'The device records this name with the acknowledgement.')]) : null,
    list.length ? table('', [...(one ? [] : ['Device']), 'Object', 'State', 'Since', 'Not acknowledged'], list.map((e) => [
      ...(one ? [] : [h('a', { href: '#/device/' + encodeURIComponent(e.device) + '/alarms', onClick: () => openDevice(e.device, 'alarms') }, title(e.device))]),
      h('a', { href: '#/device/' + encodeURIComponent(e.device) + '/points/' + encodeURIComponent(e.object) }, show(e.object)), state(kind(e.eventState), e.eventState), since(e),
      (e.unacknowledged || []).length ? h('span', { class: 'actions' }, e.unacknowledged.map((t) => store.info.readOnly ? show(t) : button('Acknowledge ' + show(t) + '…', () => acknowledge(e, t), { key: t, size: 'x-small' }))) : h('span', { class: 'muted' }, 'nothing')])) : null,
    (d.devices || []).some((x) => x.truncated) ? h('p', { class: 'muted' }, 'A device gave only a part of its list.') : null,
    failedOnes.length ? table('Not read', ['Device', 'Why'], failedOnes.map((x) => [x.device, failure(x.error.kind || x.error)])) : null
  ];
}

function line(x) {
  const event = x.schema && !String(x.schema).startsWith('bacnet-cli/listen-message');
  return event ? [instant(x.time), plain(x.device), plain(x.object), state(kind(x.toState), plain(x.toState)), plain(x.message)]
    : [instant(x.time), plain(x.from || x.address || x.source), show(x.service || x.kind || 'message'), '', plain(x.text || x.message || Object.entries(x).filter(([k]) => !['schema', 'time'].includes(k)).map(([k, v]) => k + ': ' + plain(v)).join(', '))];
}

const Notifications = {
  props: { job: String },
  setup(props) {
    return () => {
      if (!store.ticks[props.job]) {
        return h('p', { class: 'muted' }, 'Nothing came yet. A device sends an alarm when it changes state, and only to its recipients.');
      }
      const all = api.linesOf(props.job).filter((x) => typeof x === 'object');
      return table(count(all.length, 'notification', 'notifications') + ', the newest first', ['Time', 'Device', 'Object or service', 'State', 'Message'], all.slice(-500).reverse().map(line));
    };
  }
};

const Active = () => pane('Active alarms', 'The alarms that are active or not acknowledged. Reads only; an acknowledgement changes the device.', [
  h(Task, { name: 'alarms', preset: {}, first: ['devices'], submit: 'Read the alarms', view: alarmView, sentence: alarmSentence })]);

const Live = () => h('div', null, [
  pane('As they come', 'Receive the alarms and events that devices send to this computer. Reads only.', [
    h(Task, { name: 'listen', preset: {}, first: ['duration', 'device', 'messages'], live: Notifications, submit: 'Listen', defaults: { duration: '10m' }, meta: {
      duration: { label: 'Listen for', hint: 'Empty: until you stop it.' }, device: { label: 'Only from this device', hint: 'Empty: from every device.' },
      messages: { label: 'Also show the other messages that come', hint: 'Text messages and requests of other devices.' }, count: { label: 'Stop after this many' } } })]),
  pane('Nothing comes?', null, [
    h('p', null, 'A device sends its alarms only to the recipients of its Notification Class. This computer is ' + show(store.info.client || 'at the address of this session') + ': it must be in that list.'),
    store.route.device ? h('p', { class: 'actions line' }, [button('Open the recipients of ' + title(store.route.device), () => go('device', store.route.device, 'alarms'))])
      : h('p', { class: 'muted' }, 'Open a device, then its Alarms tab, to add this computer.')])
]);

export const Alarms = {
  setup() {
    return () => page('alarms', 'The alarms of the site, for several devices at one time.', store.route.tab === 'live' ? Live() : Active());
  }
};
