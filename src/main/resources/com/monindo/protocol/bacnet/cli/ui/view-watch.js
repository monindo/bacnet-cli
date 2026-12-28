// The watch list: the points that the page follows, with their values as they come.

import * as api from './api.js';
import { spark, chart } from './chart.js';
import { age, count, failure, plain, show } from './format.js';
import { C, button, commandLine, empty, h, heading, pane, state, table } from './parts.js';
import { objectsOf, store, title } from './store.js';
import { Task } from './task.js';

const MOST_POINTS = 600;
const open = Vue.reactive({});
const kept = new Map();

// The values of each point of a watch, the oldest first. A call reads only the lines that came after the call before.
function pointsOf(job) {
  const all = api.linesOf(job);
  const first = api.firstOf(job);
  const k = kept.get(job) || { next: 0, by: new Map() };
  kept.set(job, k);
  for (let i = Math.max(k.next - first, 0); i < all.length; i++) {
    const x = all[i];
    if (!x || typeof x !== 'object') {
      continue;
    }
    const list = k.by.get(x.object) || [];
    if (!list.length) {
      k.by.set(x.object, list);
    }
    list.push(x);
    if (list.length > MOST_POINTS + 100) {
      list.splice(0, list.length - MOST_POINTS);
    }
  }
  k.next = first + all.length;
  return k.by;
}

// The values of one watch: the last value of each point, and its line.
const Values = {
  props: { job: String },
  setup(props) {
    return () => {
      const j = store.jobs[props.job] || {};
      const device = String((j.arguments || {}).device || '');
      const names = Object.fromEntries(objectsOf(device).map((o) => [o.object, o.name]));
      const by = store.ticks[props.job] ? pointsOf(props.job) : new Map();
      if (!by.size) {
        return h('p', { class: 'muted' }, j.ended ? 'No value came.' : 'Waiting for the first value.');
      }
      const key = (o) => props.job + '/' + o;
      return h('div', null, [table('', ['Point', 'Object', 'Value', 'When', 'How', 'Last values', ''], [...by].map(([o, list]) => {
        const x = list[list.length - 1];
        return [names[o] || '', h('span', { class: 'mono' }, show(o)), x.error ? state('error', failure(x.error)) : h('strong', { class: 'num' }, plain(x.value)), new Date(x.time).toLocaleTimeString(),
          x.source === 'cov' ? 'the device tells' : x.source === 'poll' ? 'read again and again' : plain(x.source), spark(list.slice(-60).map((v) => v.value && typeof v.value === 'object' ? v.value.value : v.value)),
          list.length > 1 ? button(open[key(o)] ? 'Hide the line' : 'Show the line', () => { open[key(o)] = !open[key(o)]; }, { size: 'x-small', variant: 'text' }) : ''];
      })), ...[...by].filter(([o]) => open[key(o)]).map(([o, list]) => h('figure', { key: o }, [h('figcaption', { class: 'mono muted' }, show(names[o] || o)), chart(list.slice(-MOST_POINTS), o)]))]);
    };
  }
};

function remove(id) {
  store.watches = store.watches.filter((w) => w.job !== id);
  store.hidden[id] = true;
  kept.delete(id);
}

export const Watch = {
  setup() {
    const jobs = Vue.computed(() => Object.values(store.jobs).filter((j) => j.operation === 'watch' && !store.hidden[j.id]).sort((a, b) => Number(b.id) - Number(a.id)).slice(0, 12));
    return () => h('div', null, [
      heading('Watch', 'Follow values as they change. Reads only: the device tells each change, or the page reads again and again when the device cannot.'),
      ...jobs.value.map((j) => {
        const device = String((j.arguments || {}).device || '');
        const n = ((j.arguments || {}).objects || []).length;
        return pane([h('a', { href: '#/device/' + encodeURIComponent(device) + '/points' }, title(device)), ' · ' + count(n, 'point', 'points')], null, [h(Values, { job: j.id }), commandLine(j.command)], {
          class: 'watch', actions: [j.ended ? state(j.state === 'stopped' || j.code === 0 ? 'quiet' : 'error', j.state === 'stopped' ? 'stopped' : j.code === 0 ? 'ended' : 'failed') : state('busy', 'started ' + age(Date.parse(j.started), store.now)),
            j.ended && j.lines ? h(C.VBtn, { size: 'small', variant: 'outlined', href: '/api/result/' + encodeURIComponent(j.id) + '?download', download: '' }, () => 'Save the values') : null,
            j.ended ? button('Remove', () => remove(j.id), { variant: 'text' }) : button('Stop', () => api.stop(j.id), { class: 'stop' })]
        });
      }),
      jobs.value.length ? null : h('div', { class: 'pane' }, [empty('Nothing is watched', 'Open a device and use the eye button of a point, or add points below.')]),
      pane('Add points', 'Choose a device and its points. A watch runs until you stop it or close the program.', [
        h(Task, { name: 'watch', preset: {}, defaults: { device: store.route.device || '' }, first: ['device', 'objects'], submit: 'Watch', detached: true, meta: {
          device: { hint: '' }, objects: { label: 'Points' }, property: { label: 'Property to follow', hint: 'Empty: the present value.' },
          poll: { label: 'Read again every', presets: ['2s', '10s', '1m', '5m'], hint: 'Only when the device cannot tell each change. Empty: 10 s.' } } })])
    ]);
  }
};
