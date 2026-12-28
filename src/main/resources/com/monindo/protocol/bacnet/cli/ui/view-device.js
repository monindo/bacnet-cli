// One device: what it is, what needs attention, and its tabs. A tab takes the open device and never asks for it.

import { run } from './api.js';
import { address, age, count, message, plain, show } from './format.js';
import { DeviceAlarms } from './device-alarms.js';
import { DeviceChecks } from './device-checks.js';
import { Schedules, Trends } from './device-logs.js';
import { Maintenance } from './device-maintenance.js';
import { C, button, chip, facts, h, heading, loading, more, pane, state, tabs, todo } from './parts.js';
import { drift, ms } from './results.js';
import { go, loadObjects, objectsOf, product, propose, store, title } from './store.js';
import { KINDS, Points, kindOf, showKind } from './view-points.js';

const LIVE = 10000;
const identity = Vue.reactive({});
const alarms = Vue.reactive({});
const pings = Vue.reactive({});
const clocks = Vue.reactive({});

const IDENTITY = [['vendor-name', 'Vendor'], ['model-name', 'Model'], ['firmware-revision', 'Firmware'], ['application-software-version', 'Software'], ['location', 'Location'],
  ['description', 'Description'], ['system-status', 'State of the device'], ['protocol-revision', 'Protocol revision'], ['max-apdu-length-accepted', 'Largest message, octets'],
  ['segmentation-supported', 'Splits large messages'], ['database-revision', 'Revision of its configuration']];

const SPLITS = { 0: 'yes, both ways', 1: 'only what it sends', 2: 'only what it receives', 3: 'no' };

async function loadIdentity(id) {
  const self = objectsOf(id, ['device'])[0];
  if (!self || (identity[id] && identity[id].busy)) {
    return;
  }
  identity[id] = { ...(identity[id] || {}), busy: true };
  const r = await run('props', { device: id, object: self.object });
  const values = r.result ? Object.fromEntries((r.result.results || []).filter((p) => !p.error).map((p) => [p.property, p.text === null || p.text === undefined ? plain(p.value) : show(p.text)])) : null;
  if (values && SPLITS[values['segmentation-supported']]) {
    values['segmentation-supported'] = SPLITS[values['segmentation-supported']];
  }
  identity[id] = values ? { object: self.object, values: values } : { error: r.error };
}

async function loadAlarms(id) {
  alarms[id] = { ...(alarms[id] || {}), busy: true };
  const r = await run('alarms', { devices: [id] });
  const d = r.result && r.result.devices ? r.result.devices[0] : null;
  alarms[id] = d && !d.error ? { events: d.events || [] } : { error: d && d.error ? d.error : r.error };
}

async function ping(id) {
  pings[id] = { busy: true };
  const r = await run('ping', { device: id, count: 5 });
  pings[id] = r.result ? r.result : { error: r.error };
}

async function clock(id) {
  clocks[id] = { busy: true };
  const r = await run('time-check', { devices: [id] });
  const d = r.result && r.result.devices ? r.result.devices[0] : null;
  clocks[id] = d && !d.error ? d : { error: d && d.error ? d.error : r.error };
}

const attention = (kind, text, to, filter) => h('li', { key: text }, [state(kind, ''), h('a', { href: to, onClick: () => showKind('all', filter) }, text)]);

const Overview = {
  props: { device: String },
  setup(props) {
    const id = props.device;
    Vue.watch(() => (store.objects[id] || {}).time, (t) => {
      if (t) {
        loadAlarms(id);
      }
    }, { immediate: true });
    return () => {
      const d = store.devices[id] || {};
      const entry = store.objects[id] || {};
      const known = identity[id] || {};
      const values = { ...Object.fromEntries(Object.entries(d.properties || {}).map(([k, v]) => [k, plain(v)])), ...(known.values || {}) };
      const rows = entry.rows || [];
      const flagged = (f) => rows.filter((o) => o.condition.flags.includes(f)).length;
      const faulty = rows.filter((o) => o.condition.kind === 'error').length;
      const a = alarms[id] || {};
      const waiting = (a.events || []).filter((e) => (e.unacknowledged || []).length).length;
      const points = '#/device/' + encodeURIComponent(id) + '/points';
      const list = [
        (a.events || []).length ? attention('warning', count(a.events.length, 'active alarm', 'active alarms') + (waiting ? ', ' + waiting + ' not acknowledged' : ''), '#/device/' + encodeURIComponent(id) + '/alarms') : null,
        faulty ? attention('error', count(faulty, 'point in fault', 'points in fault'), points, true) : null,
        flagged('overridden') ? attention('warning', count(flagged('overridden'), 'point overridden at the device', 'points overridden at the device'), points, true) : null,
        flagged('out-of-service') ? attention('warning', count(flagged('out-of-service'), 'point out of service', 'points out of service'), points, true) : null
      ].filter(Boolean);
      const p = pings[id];
      const c = clocks[id];
      const kinds = KINDS.map(([key, text]) => [key, text, rows.filter((o) => kindOf(o.type) === key).length]).filter((k) => k[2]);
      return h('div', { class: 'columns' }, [
        h('div', null, [
          pane('What it is', null, [
            !entry.time && entry.busy ? loading('Reading the device.') : facts([['Name', title(id)], ['Number', known.object ? known.object.split(',')[1] : d.instance === undefined ? (/^[0-9]+$/.test(id) ? id : '') : d.instance],
              ['Address', address(d.address) || (/^[0-9]+$/.test(id) ? '' : id)], ...IDENTITY.map(([k, text]) => [text, values[k]])]),
            known.object ? h('p', null, [h('a', { href: points + '/' + encodeURIComponent(known.object) }, 'All properties of the device object')]) : null
          ]),
          pane('What it has', rows.length ? count(rows.length, 'object', 'objects') + '. Choose a kind to see its points.' : null, [
            kinds.length ? h('div', { class: 'kinds' }, kinds.map(([key, text, n]) => chip(text + ' ' + n, null, () => { showKind(key); go('device', id, 'points'); })))
              : h('p', { class: 'muted' }, entry.busy ? 'Reading the objects.' : 'No object was read.')
          ])
        ]),
        h('div', null, [
          pane('Needs attention', null, [
            a.busy && !a.events ? h('p', { class: 'muted' }, 'Reading the alarms.') : null,
            list.length ? h('ul', { class: 'attention' }, list) : entry.time && !a.busy ? h('p', null, [state('ok', 'No alarm, no fault and no override.')]) : null,
            a.error ? h('p', { class: 'muted' }, 'The alarms were not read: ' + message(typeof a.error === 'string' ? a.error : a.error.kind || JSON.stringify(a.error)) + '.') : null
          ]),
          pane('Answer time', 'Five requests, one after the other. Reads only.', [
            h('div', { class: 'actions line' }, [button('Measure', () => ping(id), { id: 'ping', loading: Boolean(p && p.busy) }),
              p && !p.busy && !p.error ? state(p.answered === p.sent ? 'ok' : p.answered ? 'warning' : 'error', p.answered + ' of ' + p.sent + ' answered' + (p.answered ? ', ' + ms(p.averageMicros) + ' mean, ' + ms(p.maxMicros) + ' at most' : '')) : null]),
            p && p.error ? h('div', null, [h('p', null, [state('error', message(p.error))]), todo(p.error)]) : null
          ]),
          pane('Clock', 'Compare the clock of the device with this computer.', [
            h('div', { class: 'actions line' }, [button('Check the clock', () => clock(id), { id: 'clock', loading: Boolean(c && c.busy) }),
              c && !c.busy && !c.error ? state(Math.abs(c.driftMs || 0) > 60000 ? 'warning' : 'ok', 'The difference is ' + drift(c.driftMs)) : null,
              c && !c.busy && !c.error && !store.info.readOnly ? button('Set the clock…', () => propose('time-sync', { devices: [id] }, 'Send the time of this computer?', () => clock(id)), { id: 'set-clock' }) : null]),
            c && c.error ? h('div', null, [h('p', null, [state('error', message(typeof c.error === 'string' ? c.error : c.error.kind || JSON.stringify(c.error)))]), todo(JSON.stringify(c.error))]) : null
          ])
        ])
      ]);
    };
  }
};

function close() {
  store.route = { ...store.route, device: null };
  go('site', 'devices');
}

function scoped(id, view, tab) {
  store.chosen = [id];
  go(view, tab);
}

export const Device = {
  setup() {
    const live = Vue.ref(false);
    let timer = null;
    Vue.watch(() => store.route.device, (d) => {
      if (d && !store.objects[d]) {
        loadObjects(d);
      }
    }, { immediate: true });
    // The identity comes from the device object: the header and the overview use it.
    Vue.watch(() => [store.route.device, (store.objects[store.route.device] || {}).time], ([d, t]) => {
      if (d && t && !(identity[d] && identity[d].values)) {
        loadIdentity(d);
      }
    }, { immediate: true });
    Vue.watch(live, (on) => {
      clearInterval(timer);
      timer = on ? setInterval(() => loadObjects(store.route.device, true), LIVE) : null;
    });
    Vue.onBeforeUnmount(() => clearInterval(timer));
    const again = (id) => {
      delete identity[id];
      loadObjects(id);
    };
    return () => {
      const id = store.route.device;
      const d = store.devices[id] || {};
      const entry = store.objects[id] || {};
      const tab = store.route.tab;
      const stale = entry.time && store.now - entry.time > 60000;
      const known = (identity[id] || {}).values || {};
      const made = product(id) || [known['vendor-name'], known['model-name']].filter(Boolean).join(' ');
      const lead = [made, /^[0-9]+$/.test(id) ? 'device ' + show(id) : show(id), /^[0-9]+$/.test(id) ? address(d.address) : ''].filter(Boolean).join(' · ');
      const body = tab === 'points' ? h(Points, { device: id, key: id }) : tab === 'alarms' ? h(DeviceAlarms, { device: id, key: id }) : tab === 'schedules' ? h(Schedules, { device: id, key: id })
        : tab === 'trends' ? h(Trends, { device: id, key: id }) : tab === 'checks' ? h(DeviceChecks, { device: id, key: id }) : tab === 'maintenance' ? h(Maintenance, { device: id, key: id })
          : h(Overview, { device: id, key: id });
      return h('div', null, [
        heading(title(id), lead, [
          entry.busy && !entry.time ? state('busy', 'asked') : entry.error && !entry.time ? state('error', 'no answer') : entry.time ? state('ok', 'answers') : null,
          entry.time ? h('span', { class: stale ? 'stale' : 'muted' }, (stale ? 'old values, read ' : 'read ') + age(entry.time, store.now)) : null,
          h(C.VSwitch, { id: 'live', modelValue: live.value, 'onUpdate:modelValue': (v) => { live.value = v; }, label: 'Live', color: 'primary', density: 'compact', hideDetails: true }), h('span', { class: 'muted every' }, 'every 10 s'),
          button('Read again', () => again(id), { id: 'refresh', loading: Boolean(entry.busy && !entry.quiet) }),
          more('More', [['Take a snapshot of this device', () => scoped(id, 'compare', 'snapshots')], ['Export its points as EDE files', () => scoped(id, 'compare', 'ede')],
            ['Changes sent to this device', () => { store.changesOf = id; go('changes', 'record'); }], ['Close the device', close]])
        ]),
        entry.error && !entry.time ? h(C.VAlert, { type: 'error', density: 'compact', variant: 'tonal', class: 'mb-3', role: 'alert' }, () => [h('p', null, 'The device did not give its objects. ' + message(entry.error)), todo(entry.error)])
          : entry.rows && entry.rows.length && (entry.error || entry.partial) ? h(C.VAlert, { type: entry.error ? 'error' : 'warning', density: 'compact', variant: 'tonal', class: 'mb-3' },
            () => [h('p', null, (entry.error ? 'The last reading failed; these values are older. ' : 'Some values are missing. ') + message(entry.error || entry.partial)), todo(entry.error || entry.partial)]) : null,
        tabs('device', tab, (t) => go('device', id, t)),
        body
      ]);
    };
  }
};
