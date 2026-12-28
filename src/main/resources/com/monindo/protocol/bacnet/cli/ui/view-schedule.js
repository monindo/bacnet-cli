// A Schedule object: the week as a calendar, the exceptions, and its text to change.

import { run, upload } from './api.js';
import { clock, date, message, plain } from './format.js';
import { C, button, failed, h, loading, table, worded } from './parts.js';
import { notify, propose, store } from './store.js';

const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
const minutes = (t) => (t.hour || 0) * 60 + (t.minute || 0);
const isNull = (v) => !v || v.type === 'null';

// Each day is a row of 24 hours. A block is a value from its time until the next one.
function week(days) {
  const x = (m) => 86 + m / 1440 * 700;
  const blocks = days.slice(0, 7).flatMap((d, i) => {
    const list = [...(d.daySchedule || [])].sort((a, b) => minutes(a.time) - minutes(b.time));
    return list.map((e, k) => {
      const from = x(minutes(e.time));
      const to = x(k + 1 < list.length ? minutes(list[k + 1].time) : 1440);
      const text = plain(e.value);
      return isNull(e.value) ? null : h('g', { key: i + '-' + k }, [h('title', null, DAYS[i] + ' from ' + clock(e.time) + ': ' + text),
        h('rect', { class: 'block', x: from, y: 22 + i * 30, width: Math.max(2, to - from - 1), height: 24, rx: 2 }),
        to - from > 30 ? h('text', { class: 'value', x: from + 6, y: 38 + i * 30 }, text.length * 7 > to - from - 8 ? text.slice(0, Math.max(1, Math.floor((to - from - 14) / 7))) + '…' : text) : null]);
    });
  });
  return h('svg', { class: 'week', viewBox: '0 0 800 236', role: 'img', 'aria-label': 'The week of the schedule. The table below has the same times.' }, [
    ...[0, 6, 12, 18, 24].map((t) => h('g', { key: 'h' + t }, [h('path', { class: 'grid', d: 'M' + x(t * 60) + ' 18V230' }), h('text', { class: 'hour', x: x(t * 60), y: 12 }, String(t).padStart(2, '0') + ':00')])),
    ...DAYS.map((d, i) => h('text', { key: d, class: 'day', x: 78, y: 38 + i * 30 }, d)), ...blocks
  ]);
}

function period(p) {
  const [kind, v] = Object.entries(p || {})[0] || ['', ''];
  if (kind === 'ofCalendarReference') {
    return 'calendar ' + plain(v);
  }
  const e = v && typeof v === 'object' && !('year' in v) && Object.values(v)[0] && kind === 'ofCalendarEntry' ? Object.values(v)[0] : v;
  return e && e.startDate ? date(e.startDate) + ' to ' + date(e.endDate) : e && 'year' in e ? date(e) : JSON.stringify(v);
}

const times = (list) => (list || []).map((e) => clock(e.time) + ' ' + plain(e.value)).join(', ') || 'nothing';

export const Schedule = {
  props: { device: String, object: String },
  setup(props) {
    const data = Vue.shallowRef(null);
    const error = Vue.ref(null);
    const text = Vue.ref('');
    const load = async () => {
      const r = await run('schedule-show', { device: props.device, object: props.object });
      data.value = r.result;
      error.value = r.result ? null : r.error;
      if (r.result) {
        text.value = r.result.text || '';
      }
    };
    const review = async () => {
      const f = await upload('schedule.yaml', text.value);
      if (f.error) {
        notify(message(f.error), true);
        return;
      }
      await propose('schedule-set', { device: props.device, object: props.object, file: f.file }, 'Change this schedule?', load);
    };
    load();
    return () => {
      const d = data.value;
      if (error.value) {
        return failed('The schedule cannot be read', error.value, load);
      }
      if (!d) {
        return loading('Reading the schedule.');
      }
      const exceptions = d.exceptions || [];
      return h('section', { class: 'schedule' }, [
        d.weekly ? week(d.weekly) : h('p', { class: 'muted' }, 'This schedule has no week, only exceptions.'),
        d.weekly ? table('Week', ['Day', 'Times and values'], d.weekly.slice(0, 7).map((x, i) => [DAYS[i], times(x.daySchedule)])) : null,
        exceptions.length ? table('Exceptions', ['When', 'Priority', 'Times and values'], exceptions.map((e) => [period(e.period), plain(e.eventPriority), times(e.listOfTimeValues)])) : h('p', { class: 'muted' }, 'No exception.'),
        h('p', { class: 'muted' }, [worded('Outside these times the value is ' + plain(d.scheduleDefault) + '.', 'scheduleDefault')]),
        store.info.readOnly ? null : h('details', { class: 'edit' }, [h('summary', null, 'Change the schedule'), h('p', { class: 'hint' }, 'One line for each day: the times and their values. A value null ends a period. The dialog shows the write before it goes.'),
          h(C.VTextarea, { id: 'schedule-text', class: 'mono', label: 'Schedule', modelValue: text.value, 'onUpdate:modelValue': (v) => { text.value = v || ''; }, rows: 14, variant: 'outlined', density: 'compact', hideDetails: true, spellcheck: false }),
          h('div', { class: 'actions line' }, [button('Review the change…', review, { id: 'schedule-review', loading: store.planning }), button('Put back the text', () => { text.value = d.text || ''; })])])
      ]);
    };
  }
};
