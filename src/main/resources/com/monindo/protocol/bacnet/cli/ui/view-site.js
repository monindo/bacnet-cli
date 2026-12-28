// The site: the devices of the network, its routers, and a report of the whole.

import { run } from './api.js';
import { address, count, message, plain, show } from './format.js';
import { magnify } from './icons.js';
import { C, button, commandLine, empty, failed, h, loading, page, pane, pick, primary, todo } from './parts.js';
import { download } from './results.js';
import { go, openDevice, product, store } from './store.js';
import { Task } from './task.js';

const options = Vue.reactive({ wait: '3s', deep: true, network: '', range: '' });
const added = Vue.ref('');
const filter = Vue.ref('');
const error = Vue.ref(null);

const args = () => ({ wait: options.wait, deep: options.deep, ...(String(options.network).trim() ? { network: Number(options.network) } : {}), ...(options.range.trim() ? { range: options.range.trim() } : {}) });

async function discover() {
  store.discovering = true;
  error.value = null;
  const r = await run('discover', args());
  store.discovering = false;
  if (!r.result) {
    error.value = r.error;
    return;
  }
  store.discovered = { time: Date.now(), count: r.result.devices.length, partial: r.error, command: r.job.command, args: r.job.arguments };
  for (const d of r.result.devices) {
    store.devices[String(d.instance)] = { ...(store.devices[String(d.instance)] || {}), ...d, id: String(d.instance) };
  }
}

function add() {
  const id = added.value.trim();
  if (id) {
    added.value = '';
    openDevice(id);
  }
}

const HEADERS = [{ title: 'Number', key: 'id', width: 110 }, { title: 'Name', key: 'name' }, { title: 'Product', key: 'product' },
  { title: 'Address', key: 'address' }, { title: 'Firmware', key: 'firmware' }];

function row(d) {
  const p = d.properties || {};
  return { id: d.id, name: d.title || plain(p['object-name']), address: address(d.address), firmware: plain(p['firmware-revision']), product: product(d.id), sort: /^[0-9]+$/.test(d.id) ? Number(d.id) : Infinity };
}

const line = { density: 'compact', variant: 'outlined', hideDetails: true };

// What this session uses on the network: it is fixed at the start of the program.
const session = () => h('p', { class: 'muted' }, ['This computer asks from ' + show(store.info.client || 'an address that it chose') + '. ',
  h('a', { href: '#/checks/network' }, 'Check this network'), ' when a device that you expect is not here.']);

const Devices = {
  setup() {
    const rows = Vue.computed(() => {
      const f = filter.value.trim().toLowerCase();
      const all = Object.values(store.devices).map(row).sort((a, b) => a.sort - b.sort);
      return f ? all.filter((d) => (d.id + ' ' + d.name + ' ' + d.product + ' ' + d.address).toLowerCase().includes(f)) : all;
    });
    return () => {
      const known = Object.keys(store.devices).length;
      const chosen = store.chosen.filter((d) => store.devices[d]);
      return h('div', null, [
        h('div', { class: 'toolbar' }, [
          h('details', { class: 'inline-more' }, [h('summary', null, 'Options of the search'), h('div', { class: 'toolbar' }, [
            h(C.VSelect, { ...line, id: 'wait', modelValue: options.wait, 'onUpdate:modelValue': (v) => { options.wait = v; }, items: ['2s', '3s', '5s', '10s', '30s'], label: 'Wait for answers', class: 'short' }),
            h(C.VTextField, { ...line, id: 'range', modelValue: options.range, 'onUpdate:modelValue': (v) => { options.range = v || ''; }, label: 'Only these numbers', placeholder: '1000-1999', class: 'medium' }),
            h(C.VTextField, { ...line, id: 'network', type: 'number', min: 1, max: 65534, modelValue: options.network, 'onUpdate:modelValue': (v) => { options.network = v || ''; }, label: 'Only this network number', class: 'medium' }),
            h(C.VCheckbox, { id: 'deep', modelValue: options.deep, 'onUpdate:modelValue': (v) => { options.deep = v; }, label: 'Read names and products', density: 'compact', hideDetails: true })])]),
          h('span', { class: 'grow' }),
          h('form', { class: 'toolbar open-by', onSubmit: (e) => { e.preventDefault(); add(); } }, [
            h(C.VTextField, { ...line, id: 'add-device', modelValue: added.value, 'onUpdate:modelValue': (v) => { added.value = v || ''; }, label: 'Open by number or address', placeholder: '1001 or 192.0.2.10', maxlength: 200, class: 'medium' }),
            button('Open', null, { type: 'submit', id: 'open-device' })])
        ]),
        error.value ? h('div', { class: 'pane' }, [failed('The discovery failed', error.value, discover)]) : null,
        store.discovered && store.discovered.partial ? h(C.VAlert, { type: 'warning', density: 'compact', variant: 'tonal', class: 'mb-3' }, () => [h('p', null, message(store.discovered.partial)), todo(store.discovered.partial)]) : null,
        chosen.length ? h('div', { class: 'chosen', role: 'status' }, [h('strong', null, count(chosen.length, 'device chosen', 'devices chosen')),
          button('Read their alarms', () => go('alarms', 'active')), button('Check their health', () => go('checks', 'health')), button('Check their clocks', () => go('checks', 'clocks')),
          button('Take a snapshot', () => go('compare', 'snapshots')), button('Clear', () => { store.chosen = []; }, { variant: 'text' })]) : null,
        h('div', { class: 'pane' }, [known ? h('div', null, [
          h('div', { class: 'filter' }, [
            h(C.VTextField, { id: 'filter', modelValue: filter.value, 'onUpdate:modelValue': (v) => { filter.value = v || ''; }, placeholder: 'Filter by number, name, product or address ( / )', 'aria-label': 'Filter the devices', prependInnerIcon: magnify, density: 'compact', variant: 'plain', hideDetails: true, clearable: true }),
            h('span', { class: 'muted' }, rows.value.length === known ? count(known, 'device', 'devices') : rows.value.length + ' of ' + known)]),
          h(C.VDataTableVirtual, {
            id: 'devices', items: rows.value, headers: HEADERS, itemValue: 'id', density: 'compact', fixedHeader: true, height: rows.value.length > 16 ? 'calc(100vh - 372px)' : undefined, hover: true,
            showSelect: true, modelValue: store.chosen, 'onUpdate:modelValue': (v) => { store.chosen = v; },
            rowProps: pick((d) => openDevice(d.id), (d) => d.id === store.route.device)
          }, {
            'item.id': ({ item }) => h('span', { class: 'mono' }, item.id),
            'item.name': ({ item }) => h('div', { class: 'name', title: item.name }, item.name || h('span', { class: 'muted' }, 'not read')),
            'item.product': ({ item }) => h('div', { class: 'name', title: item.product }, item.product),
            'item.address': ({ item }) => h('span', { class: 'mono' }, item.address),
            'no-data': () => empty('No match', 'No device has this text.')
          })
        ]) : store.discovering ? loading('Asking the network. The answers come during ' + options.wait + '.')
          : store.discovered ? empty('No device answered', 'The question went to the broadcast address of this session and nothing came back. Wait longer, or check the network settings.',
            h('div', { class: 'actions' }, [button('Check this network', () => go('checks', 'network')), button('Try again', discover)]))
            : empty('Find the devices of this network', 'One broadcast question asks every device for its number. Each device answers; nothing changes in a device.', primary('Find devices', discover, { id: 'discover-first' }))]),
        h('div', { class: 'under' }, [session(), store.discovered && known ? button('Save CSV', () => download('discover', store.discovered.args, 'csv')) : null]),
        store.discovered ? commandLine(store.discovered.command) : null
      ]);
    };
  }
};

const Networks = () => h('div', null, [
  pane('Routers and networks', 'Ask which routers are on this network, and which networks are behind each one. Reads only.', [
    h(Task, { name: 'routers', preset: {}, first: ['wait'], submit: 'Find the routers', defaults: { wait: '3s' } })]),
  pane('Find a point by its name', 'Ask every device which one has an object with this name. Reads only.', [
    h(Task, { name: 'who-has', preset: {}, first: ['name', 'wait'], submit: 'Find', defaults: { wait: '3s' }, meta: {
      name: { label: 'Name or identifier of the object', hint: 'The whole name, such as Room 101 temperature, or an identifier such as analog-input,1.' } } })])
]);

const Report = () => pane('Report of the site', 'Read the devices, their vendors and the routers, and list what looks wrong. Reads only.', [
  h(Task, { name: 'survey', preset: {}, first: ['deep', 'wait'], submit: 'Make the report', defaults: { deep: true, wait: '3s' }, meta: {
    deep: { label: 'Read the name and the product of each device', hint: 'One more request for each device: slower on a large site.' } } })]);

export const Site = {
  setup() {
    return () => page('site', 'The devices of this network. Finding them reads only.',
      store.route.tab === 'networks' ? Networks() : store.route.tab === 'report' ? Report() : h(Devices),
      store.route.tab === 'devices' ? [primary('Find devices', discover, { id: 'discover', loading: store.discovering })] : []);
  }
};
