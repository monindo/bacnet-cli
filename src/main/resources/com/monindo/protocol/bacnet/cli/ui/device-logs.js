// The schedules and the trend logs of one device: pick one in the list, see it at the right.

import { failure, instant, plain, show } from './format.js';
import { chart } from './chart.js';
import { empty, h, pane, state, table } from './parts.js';
import { go, objectsOf, store } from './store.js';
import { Task } from './task.js';
import { Schedule } from './view-schedule.js';

const MOST_ROWS = 500;

// The records of a trend log: its line, then the newest records.
export function trend(r) {
  const records = r.records || [];
  const newest = records.slice(-MOST_ROWS).reverse();
  const cut = records.length > MOST_ROWS ? h('p', { class: 'muted' }, 'The table has the last ' + MOST_ROWS + ' records. Save the CSV for all of them.') : null;
  if (Array.isArray(r.members)) {
    return [...r.members.slice(0, 8).map((name, i) => h('figure', { key: i }, [h('figcaption', { class: 'mono muted' }, show(name)), chart(records.map((x) => ({ time: x.time, value: ((x.values || [])[i] || {}).value })), name)])), cut,
      table('', ['Time', ...r.members.map(show)], newest.map((x) => [instant(x.time), ...r.members.map((_, i) => {
        const v = (x.values || [])[i];
        return !v ? (i === 0 && x.kind !== 'values' ? x.kind + ': ' + plain(x.value) : '') : v.kind === 'failure' ? state('error', failure(v.value)) : plain(v.value);
      })]))];
  }
  return [chart(records, 'the trend log'), cut, table('', ['Time', 'Value', 'State of the point'], newest.map((x) => [instant(x.time), x.kind === 'value' ? plain(x.value) : x.kind + ': ' + plain(x.value), Array.isArray(x.flags) ? x.flags.join(', ') : plain(x.flags)]))];
}

// A list of objects at the left; the one that is open at the right.
function master(device, tab, list, open, body, title) {
  return h('div', { class: 'master' }, [
    h('nav', { class: 'pane list', 'aria-label': title }, list.map((o) => h('button', {
      key: o.object, type: 'button', class: o.object === open ? 'row on' : 'row', 'aria-current': o.object === open ? 'true' : null, onClick: () => go('device', device, tab, o.object)
    }, [h('span', { class: 'name' }, o.name || o.object), h('span', { class: 'mono muted' }, o.object), o.value ? h('span', { class: 'num' }, o.value) : null]))),
    h('div', { class: 'master-body' }, [body])
  ]);
}

const waiting = (device, text) => (store.objects[device] || {}).busy ? h('div', { class: 'pane' }, [empty('Reading the objects', 'The list comes from the objects of the device.')]) : h('div', { class: 'pane' }, [text]);

export const Schedules = {
  props: { device: String },
  setup(props) {
    return () => {
      const all = objectsOf(props.device, ['schedule']);
      const calendars = objectsOf(props.device, ['calendar']);
      if (!all.length) {
        return waiting(props.device, empty('No schedule in this device', 'A Schedule object changes a value at times of the week. This device has none' + (calendars.length ? ', only calendars: open them in Points.' : '.')));
      }
      const open = all.some((o) => o.object === store.route.object) ? store.route.object : all[0].object;
      const o = all.find((x) => x.object === open);
      return master(props.device, 'schedules', all, open, pane(o.name || o.object, 'The value now is ' + (o.value || 'not known') + '. The week below is the one in the device.', [
        h(Schedule, { key: open, device: props.device, object: open }),
        calendars.length ? h('p', { class: 'muted' }, 'Calendars of this device: ' + calendars.map((c) => c.name || c.object).join(', ') + '. An exception can name one.') : null
      ]), 'Schedules');
    };
  }
};

export const Trends = {
  props: { device: String },
  setup(props) {
    return () => {
      const all = objectsOf(props.device, ['trend-log', 'trend-log-multiple']);
      if (!all.length) {
        return waiting(props.device, empty('No trend log in this device', 'A Trend Log object keeps the values of a point over time. To follow a value now, use Watch.'));
      }
      const open = all.some((o) => o.object === store.route.object) ? store.route.object : all[0].object;
      const o = all.find((x) => x.object === open);
      return master(props.device, 'trends', all, open, pane(o.name || o.object, 'The records that the device keeps. Reads only.', [
        h(Task, { key: open, name: 'trend', preset: { device: props.device, object: open }, first: ['last'], defaults: { last: 500 }, auto: true, inline: true, submit: 'Read again', view: trend, meta: {
          last: { label: 'Last records', presets: ['100', '500', '2000'], hint: 'For a period, use From and To in More options.' }, member: { label: 'Only this member', hint: 'The number of one point of a log of several points.' } } })
      ]), 'Trend logs');
    };
  }
};
