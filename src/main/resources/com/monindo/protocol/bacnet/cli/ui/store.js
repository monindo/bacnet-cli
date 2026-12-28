// The state of the page: where the person is, what was read, and the change that waits for an answer.

import * as api from './api.js';
import { flags, message, plain, show } from './format.js';
import { VIEWS, tabsOf } from './nav.js';

const HELP = 'bacnet-ui-help';

function remembered(key) {
  try {
    return localStorage.getItem(key);
  } catch (e) {
    return null; // no storage: the state is for this page only
  }
}

export function remember(key, value) {
  try {
    localStorage.setItem(key, value);
  } catch (e) {
    // The choice stays for this page only.
  }
}

export const store = Vue.reactive({
  info: null, failure: null, connected: true, jobs: {}, notes: {}, now: Date.now(),
  route: { view: 'site', tab: 'devices', device: null, object: null }, operations: {}, ticks: {}, forms: {}, ask: null, palette: false,
  help: remembered(HELP) === 'open', devices: {}, objects: {}, chosen: [], discovering: false, discovered: null,
  plan: null, planning: false, sending: false, notice: null, operator: '', watches: [], hidden: {}, tabs: {}, changesOf: null
});

setInterval(() => { store.now = Date.now(); }, 1000);

function route() {
  const p = location.hash.replace(/^#\/?/, '').split('/').map((x) => {
    try {
      return decodeURIComponent(x);
    } catch (e) {
      return '';
    }
  });
  let view = VIEWS[p[0]] ? p[0] : 'site';
  if (view === 'device') {
    const device = p[1] || store.route.device;
    if (device) {
      store.route = { view: view, device: device, tab: tabsOf(view).includes(p[2]) ? p[2] : 'overview', object: p[3] || null };
      store.tabs.device = store.route.tab;
      return;
    }
    view = 'site';
  }
  const tabs = tabsOf(view);
  store.route = { view: view, device: store.route.device, tab: tabs.includes(p[1]) ? p[1] : tabs[0] || null, object: p[2] || null };
  store.tabs[view] = store.route.tab;
}

// Opens a view of the rail at the tab where the person left it.
export function openView(view) {
  if (view === 'device') {
    go('device', store.route.device, store.tabs.device || 'overview');
  } else {
    go(view, store.tabs[view]);
  }
}

window.addEventListener('hashchange', route);
route();

export function go(...parts) {
  location.hash = '#/' + parts.filter((x) => x !== null && x !== undefined).map(encodeURIComponent).join('/');
}

export function toggleHelp(on) {
  store.help = on === undefined ? !store.help : on;
  remember(HELP, store.help ? 'open' : 'closed');
}

export function notify(text, error) {
  store.notice = { text: text, error: Boolean(error), key: Date.now() };
}

export function running() {
  return Object.values(store.jobs).filter((j) => !j.ended);
}

// ---- The devices and their objects.

export function title(device) {
  const d = store.devices[device] || {};
  return d.title || (d.properties && plain(d.properties['object-name'])) || 'Device ' + show(device);
}

export function product(device) {
  const d = store.devices[device] || {};
  const p = d.properties || {};
  return [plain(p['vendor-name']) || (d.vendorId === undefined ? '' : 'vendor ' + d.vendorId), plain(p['model-name'])].filter(Boolean).join(' ');
}

// What the status flags and the reliability of an object say, as a state chip.
function condition(o) {
  const set = flags(o.statusFlags);
  const reliability = o.reliabilityText && o.reliabilityText !== 'no-fault-detected' ? show(o.reliabilityText) : null;
  const text = [...set, reliability].filter(Boolean).join(', ');
  return { kind: set.includes('fault') || reliability ? 'error' : text ? 'warning' : o.statusFlags ? 'ok' : 'quiet', text: text || (o.statusFlags ? 'normal' : ''), flags: set };
}

export async function loadObjects(device, quiet) {
  const old = store.objects[device];
  if (old && old.busy) {
    return;
  }
  store.objects[device] = { rows: [], ...(old || {}), busy: true, quiet: Boolean(quiet) };
  const r = await api.run('objects', { device: device, values: true });
  const entry = store.objects[device];
  entry.busy = false;
  if (!r.result) {
    entry.error = r.error;
    return;
  }
  const before = new Map(entry.rows.map((x) => [x.object, x.value]));
  entry.error = null;
  entry.partial = r.error;
  entry.time = Date.now();
  entry.command = r.job.command;
  entry.rows = Vue.markRaw((r.result.objects || []).map((o) => {
    const value = o.presentValueText === null || o.presentValueText === undefined ? plain(o.presentValue) : show(o.presentValueText);
    return { object: show(o.object), type: o.type, name: show(o.name), value: value, condition: condition(o), changed: before.has(o.object) && before.get(o.object) !== value };
  }));
  const self = (r.result.objects || []).find((o) => o.type === 'device');
  if (self) {
    store.devices[device] = { id: device, ...(store.devices[device] || {}), title: show(self.name) };
  }
}

// Opens a device: it is in the list of the site from now on.
export function openDevice(id, tab, object) {
  const device = String(id).trim();
  if (!device) {
    return;
  }
  store.devices[device] = store.devices[device] || { id: device };
  go('device', device, tab || 'overview', object);
}

export function objectsOf(device, types) {
  const rows = (store.objects[device] || {}).rows || [];
  return types ? rows.filter((o) => types.includes(o.type)) : rows;
}

// ---- A change: its plan, then the answer of the person.

// Asks for the plan of a change. The dialog shows it; after() runs when the change was sent.
// Asks for the plan of a change, then the dialog shows it. With place, the caller shows the result under its control.
export async function propose(operation, args, title, after, place) {
  if (store.planning || store.plan) {
    return;
  }
  store.planning = true;
  const p = await api.plan(operation, args);
  store.planning = false;
  if (!p.plan) {
    notify(message(p.error) || 'The change was refused.', true);
    return;
  }
  store.plan = { ...p, id: p.plan, title: title, after: after, place: Boolean(place) };
}

export async function sendPlan(typed) {
  const p = store.plan;
  store.sending = true;
  const r = await api.send(p.id, typed);
  store.sending = false;
  store.plan = null;
  if (!p.place) {
    notify(r.code === 0 ? 'Sent. The device accepted the change.' : message(r.error) || 'The change failed.', r.code !== 0);
  }
  if (p.after) {
    await p.after(r);
  }
}

// A question of a job: the first one that waits.
let asking = false;
async function ask() {
  const job = Object.values(store.jobs).find((j) => j.asks && !j.ended && !(store.ask && store.ask.job === j.id));
  if (store.ask) {
    const mine = store.jobs[store.ask.job];
    if (!mine || !mine.asks || mine.ended || mine.asks !== store.ask.kind) {
      store.ask = null;
    }
  }
  if (store.ask || !job || asking) {
    return;
  }
  asking = true;
  const q = await api.question(job.id);
  asking = false;
  if (q.ask) {
    store.ask = { ...q, job: job.id, command: job.command, operation: job.operation };
  }
}
Vue.watch(() => Object.values(store.jobs).map((j) => (j.asks || '') + j.state + j.id).join(), ask);

export async function answer(yes, text) {
  const q = store.ask;
  store.sending = true;
  const r = q.kind === 'password' && yes ? await api.password(q.job, q.ask, text) : q.kind === 'password' ? await api.stop(q.job)
    : await api.answer(q.job, q.ask, yes, text);
  store.sending = false;
  if (r.error) {
    notify(message(r.error), true);
  } else if (!yes) {
    notify('Not sent.');
  }
  store.ask = null;
  await ask();
}

export function cancelPlan() {
  if (store.plan && !store.sending) {
    api.cancel(store.plan.id);
    store.plan = null;
    notify('Not sent.');
  }
}

// ---- The watch list: the jobs that follow values.

export async function watch(device, objects, more) {
  const job = await api.start('watch', { device: String(device), objects: objects, ...(more || {}) });
  if (job.error) {
    notify(message(job.error), true);
    return null;
  }
  store.watches.unshift({ job: job.id, device: String(device), objects: objects });
  return job;
}
