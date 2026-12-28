// What the page did and does now: each task with its state and its result.

import { stop } from './api.js';
import { age, count, show } from './format.js';
import { TASKS } from './nav.js';
import { button, empty, h, heading, icon } from './parts.js';
import { Output, result } from './results.js';
import { running, store } from './store.js';

// The words of a task for the list: the operation, and what it is about.
function about(j) {
  const a = j.arguments || {};
  const target = a.device !== undefined ? 'device ' + a.device : Array.isArray(a.devices) && a.devices.length ? count(a.devices.length, 'device', 'devices') : a.bbmd ? 'BBMD ' + a.bbmd : '';
  return [TASKS[j.operation] || String(j.operation).replace(/-/g, ' '), target, a.object ? String(a.object) : ''].filter(Boolean).map(show).join(' · ');
}

export const Activity = {
  setup() {
    const open = Vue.reactive({});
    return () => {
      const all = Object.values(store.jobs).sort((a, b) => Number(b.id) - Number(a.id)).slice(0, 100);
      const live = running();
      return h('div', null, [
        heading('Activity', (live.length ? count(live.length, 'task runs', 'tasks run') + ' now. ' : 'Nothing runs now. ') + 'Each reading and each change of this page is one task; the last 100 are here.',
          live.length > 1 ? [button('Stop all', () => live.forEach((j) => stop(j.id)), { id: 'stop-all' })] : []),
        all.length ? h('div', { class: 'pane' }, all.map((j) => h('details', { class: 'job', key: j.id, onToggle: (e) => { open[j.id] = e.target.open; } }, [
          h('summary', null, [icon('chevronDown', { class: 'turn' }), result(j), h('span', { class: 'name' }, about(j)), h('span', { class: 'muted' }, age(Date.parse(j.started), store.now)),
            j.state === 'running' ? button('Stop', (e) => { e.preventDefault(); stop(j.id); }, { size: 'x-small' }) : null]),
          open[j.id] ? h(Output, { job: j.id, plain: true }) : null
        ]))) : h('div', { class: 'pane' }, [empty('Nothing yet', 'Open the site or a device: each reading shows here.')])
      ]);
    };
  }
};
