'use strict';

// The page of bacnet ui. Text from devices is data: it goes into the page as text nodes only.

const state = { info: null, device: null, object: null, objects: [], busy: 0, live: null, plan: null };

function el(tag, attrs, ...children) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (k === 'class') {
      e.className = v;
    } else if (k.startsWith('on')) {
      e.addEventListener(k.slice(2), v);
    } else if (v !== null && v !== undefined && v !== false) {
      e.setAttribute(k, v === true ? '' : String(v));
    }
  }
  for (const c of children) {
    if (c !== null && c !== undefined) {
      e.append(c instanceof Node ? c : String(c));
    }
  }
  return e;
}

function svg(tag, attrs, text) {
  const e = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [k, v] of Object.entries(attrs)) {
    e.setAttribute(k, String(v));
  }
  if (text !== undefined) {
    e.textContent = String(text);
  }
  return e;
}

function status(text, error) {
  const s = document.getElementById('status');
  s.textContent = text || '';
  s.className = error ? 'error' : '';
}

async function post(path, body) {
  state.busy++;
  try {
    const r = await fetch(path, {
      method: 'POST', credentials: 'same-origin', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    });
    let data;
    try {
      data = await r.json();
    } catch (e) {
      data = { error: 'the server answered HTTP ' + r.status };
    }
    if (!r.ok && !data.error) {
      data.error = 'the server answered HTTP ' + r.status;
    }
    return data;
  } catch (e) {
    return { error: 'no answer from bacnet ui: is it still running?' };
  } finally {
    state.busy--;
  }
}

async function call(tool, args) {
  const data = await post('/api/call', { tool: tool, arguments: args });
  if (data.error && (data.code === undefined || data.code !== 0)) {
    status(data.error, true);
  }
  return data;
}

// The JSON form of a value of the CLI: {type, value}.
function plain(v) {
  if (v === null || v === undefined) {
    return '';
  }
  if (typeof v !== 'object') {
    return String(v);
  }
  if (Array.isArray(v)) {
    const items = v.slice(0, 20).map(plain);
    return '[' + items.join(', ') + (v.length > 20 ? ', … ' + (v.length - 20) + ' more' : '') + ']';
  }
  if ('type' in v && 'value' in v) {
    if (v.type === 'null') {
      return 'null';
    }
    return plain(v.value);
  }
  if ('type' in v && 'instance' in v) {
    return v.type + ',' + v.instance;
  }
  const text = JSON.stringify(v);
  return text.length > 300 ? text.slice(0, 300) + '…' : text;
}

// The error of a device: {class, code}.
function failure(e) {
  return e && typeof e === 'object' && 'class' in e ? 'error ' + e.class + ':' + e.code : plain(e);
}

const FLAGS = ['in-alarm', 'fault', 'overridden', 'out-of-service'];

function flags(v) {
  const bits = v && typeof v.value === 'string' ? v.value : '';
  const set = FLAGS.filter((name, i) => bits[i] === '1');
  return set.join(', ');
}

function address(a) {
  if (!a || typeof a !== 'object') {
    return '';
  }
  const parts = [];
  if (a.network !== undefined && a.network !== null) {
    parts.push('network ' + a.network);
  }
  for (const k of ['ip', 'host', 'link', 'mac', 'vmac']) {
    if (a[k] !== undefined && a[k] !== null) {
      parts.push(String(a[k]));
    }
  }
  return parts.length ? parts.join(' ') : JSON.stringify(a);
}

// Devices.

function showDevices(devices) {
  const list = document.getElementById('device-list');
  list.replaceChildren();
  for (const d of devices) {
    const li = el('li', {
      role: 'option', tabindex: 0, 'aria-selected': String(state.device === String(d.instance)),
      onclick: () => selectDevice(String(d.instance)),
      onkeydown: (e) => { if (e.key === 'Enter') { selectDevice(String(d.instance)); } }
    }, 'Device ' + d.instance, el('span', { class: 'sub' },
      [address(d.address), d.vendorId !== undefined ? 'vendor ' + d.vendorId : null].filter(Boolean).join(' · ')));
    li.dataset.instance = String(d.instance);
    list.append(li);
  }
}

const known = new Map();

async function discover(e) {
  e.preventDefault();
  status('Discovering…');
  const data = await call('discover', { wait: document.getElementById('wait').value });
  if (data.result && data.result.devices) {
    for (const d of data.result.devices) {
      known.set(String(d.instance), d);
    }
    showDevices([...known.values()]);
    const n = data.result.devices.length;
    status(n + (n === 1 ? ' device answered.' : ' devices answered.'));
  }
}

function addDevice(e) {
  e.preventDefault();
  const v = document.getElementById('add-device').value.trim();
  if (!v) {
    return;
  }
  if (!known.has(v)) {
    known.set(v, { instance: v });
  }
  showDevices([...known.values()]);
  selectDevice(v);
}

async function selectDevice(instance) {
  state.device = instance;
  state.object = null;
  for (const li of document.querySelectorAll('#device-list li')) {
    li.setAttribute('aria-selected', String(li.dataset.instance === instance));
  }
  document.getElementById('objects-title').textContent = 'Objects of device ' + instance;
  document.getElementById('refresh').disabled = false;
  document.getElementById('alarms').disabled = false;
  document.getElementById('detail-title').textContent = 'Object';
  document.getElementById('detail-body').replaceChildren(el('p', { class: 'muted' }, 'Select an object.'));
  await loadObjects();
}

// Objects.

async function loadObjects(quiet) {
  if (!state.device) {
    return;
  }
  const device = state.device;
  if (!quiet) {
    status('Reading the objects of device ' + device + '…');
  }
  const data = await call('list_objects', { device: device, values: true });
  if (device !== state.device || !data.result) {
    return;
  }
  state.objects = data.result.objects || [];
  showObjects();
  if (!quiet) {
    status(state.objects.length + (state.objects.length === 1 ? ' object' : ' objects')
      + (data.result.truncated ? ', the list is cut' : '') + '.');
  }
}

function showObjects() {
  const filter = document.getElementById('filter').value.trim().toLowerCase();
  const body = document.querySelector('#object-table tbody');
  body.replaceChildren();
  for (const o of state.objects) {
    const name = o.name === null || o.name === undefined ? '' : String(o.name);
    if (filter && !(o.object.toLowerCase().includes(filter) || name.toLowerCase().includes(filter))) {
      continue;
    }
    const reliability = o.reliabilityText || plain(o.reliability);
    const st = [flags(o.statusFlags), reliability && reliability !== 'no-fault-detected' && reliability !== '0'
      ? reliability : ''].filter(Boolean).join('; ');
    body.append(el('tr', {
      class: 'pick', tabindex: 0, 'aria-selected': String(o.object === state.object),
      onclick: () => selectObject(o.object, name),
      onkeydown: (e) => { if (e.key === 'Enter') { selectObject(o.object, name); } }
    }, el('td', {}, o.object), el('td', {}, name), el('td', { class: 'num' }, o.presentValueText ?? plain(o.presentValue)),
    el('td', { class: st ? 'error' : '' }, st)));
  }
}

function setLive(on) {
  if (state.live) {
    clearInterval(state.live);
    state.live = null;
  }
  if (on) {
    state.live = setInterval(() => {
      if (state.busy === 0 && state.device) {
        loadObjects(true);
      }
    }, 10000);
  }
}

// One object.

function section(title, ...children) {
  return el('div', {}, el('h3', {}, title), ...children);
}

function table(caption, headers, rows) {
  return el('table', { class: 'striped' }, el('caption', { class: 'muted' }, caption),
    el('thead', {}, el('tr', {}, ...headers.map((h) => el('th', { scope: 'col' }, h)))),
    el('tbody', {}, ...rows.map((r) => el('tr', {}, ...r.map((c) => c instanceof Node ? el('td', {}, c)
      : el('td', {}, c))))));
}

async function selectObject(object, name) {
  state.object = object;
  for (const tr of document.querySelectorAll('#object-table tbody tr')) {
    tr.setAttribute('aria-selected', String(tr.firstChild.textContent === object));
  }
  document.getElementById('detail-title').textContent = object + (name ? ' — ' + name : '');
  const body = document.getElementById('detail-body');
  body.replaceChildren(el('p', { class: 'muted' }, 'Reading…'));
  const device = state.device;
  const data = await call('describe_object', { device: device, object: object });
  if (state.object !== object || state.device !== device) {
    return;
  }
  body.replaceChildren();
  if (!data.result) {
    body.append(el('p', { class: 'error' }, data.error || 'no result'));
    return;
  }
  const results = data.result.results || [];
  const commandable = results.some((r) => r.property === 'priority-array' && !r.error);
  const type = object.split(',')[0];
  if (commandable) {
    const holder = el('div');
    body.append(holder);
    await showPriority(holder, device, object);
  }
  if (type === 'trend-log' || type === 'trend-log-multiple') {
    body.append(trendSection(device, object));
  }
  body.append(section('Properties', table('Every property of ' + object, ['Property', 'Value'],
    results.map((r) => [r.property + (r.index !== null && r.index !== undefined ? '[' + r.index + ']' : ''),
      r.error ? el('span', { class: 'error' }, failure(r.error)) : r.text ?? plain(r.value)]))));
  status(results.length + (results.length === 1 ? ' property' : ' properties') + ' of ' + object + '.');
}

async function showPriority(holder, device, object) {
  const data = await call('priority', { device: device, object: object });
  holder.replaceChildren();
  if (!data.result) {
    holder.append(section('Priority array', el('p', { class: 'error' }, data.error || 'no result')));
    return;
  }
  const r = data.result;
  const writable = !state.info.readOnly;
  const rows = (r.slots || []).filter((s) => s.value !== null).map((s) => [String(s.priority), plain(s.value),
    writable ? el('button', { type: 'button', onclick: () => plan('relinquish', device, object, null, s.priority) },
      'Relinquish') : '']);
  const parts = [
    el('p', {}, 'Relinquish default: ' + plain(r.relinquishDefault)
      + (r.currentCommandPriority !== null && r.currentCommandPriority !== undefined
        ? ' · in control: priority ' + plain(r.currentCommandPriority) : '')),
    rows.length ? table('The priorities that hold a command', ['Priority', 'Value', ''], rows)
      : el('p', { class: 'muted' }, 'No priority holds a command.')
  ];
  if (writable) {
    parts.push(writeForm(device, object));
  }
  holder.append(section('Priority array', ...parts));
}

function writeForm(device, object) {
  const value = el('input', { placeholder: 'Value: 21.5, active, null', 'aria-label': 'Value to write',
    maxlength: 200, required: true });
  const priority = el('select', { 'aria-label': 'Write priority', required: true },
    el('option', { value: '' }, 'Priority…'),
    ...Array.from({ length: 16 }, (_, i) => el('option', { value: String(i + 1) }, String(i + 1))));
  return el('form', {
    class: 'row', onsubmit: (e) => {
      e.preventDefault();
      if (!priority.value) {
        status('Choose a write priority: the CLI never chooses one for you.', true);
        return;
      }
      plan('write', device, object, value.value.trim(), Number(priority.value));
    }
  }, value, priority, el('button', { type: 'submit' }, 'Write…'));
}

function trendSection(device, object) {
  const out = el('div');
  const last = el('select', { 'aria-label': 'Number of records' },
    ...[100, 500, 2000].map((n) => el('option', { value: String(n) }, 'last ' + n)));
  return section('Trend', el('div', { class: 'row' }, last, el('button', {
    type: 'button', onclick: async () => {
      out.replaceChildren(el('p', { class: 'muted' }, 'Reading…'));
      const data = await call('trend', { device: device, object: object, last: Number(last.value) });
      out.replaceChildren();
      if (!data.result) {
        out.append(el('p', { class: 'error' }, data.error || 'no result'));
        return;
      }
      const records = data.result.records || [];
      out.append(chart(records));
      out.append(table(records.length + (records.length === 1 ? ' record' : ' records')
        + (records.length > 500 ? ', the last 500 below' : ''), ['Time', 'Value', 'Flags'],
        records.slice(-500).reverse().map((x) => [String(x.time), plain(x.value),
          Array.isArray(x.flags) ? x.flags.join(', ') : plain(x.flags)])));
    }
  }, 'Read')), out);
}

function chart(records) {
  const points = [];
  for (const r of records) {
    const v = r.value && typeof r.value === 'object' ? r.value.value : r.value;
    const t = Date.parse(r.time);
    if (typeof v === 'number' && Number.isFinite(v) && Number.isFinite(t)) {
      points.push([t, v]);
    }
  }
  const s = svg('svg', { class: 'chart', viewBox: '0 0 600 180', role: 'img',
    'aria-label': 'Values of the trend log over time' });
  if (points.length < 2) {
    s.append(svg('text', { x: 10, y: 20 }, 'No numeric values to draw.'));
    return s;
  }
  const t0 = points[0][0];
  const t1 = points[points.length - 1][0];
  let lo = Math.min(...points.map((p) => p[1]));
  let hi = Math.max(...points.map((p) => p[1]));
  if (hi === lo) {
    hi += 1;
    lo -= 1;
  }
  const x = (t) => 40 + (t1 === t0 ? 0 : (t - t0) / (t1 - t0)) * 550;
  const y = (v) => 165 - (v - lo) / (hi - lo) * 150;
  s.append(svg('line', { x1: 40, y1: 165, x2: 590, y2: 165 }), svg('line', { x1: 40, y1: 15, x2: 40, y2: 165 }));
  s.append(svg('text', { x: 2, y: 20 }, hi.toPrecision(4)), svg('text', { x: 2, y: 165 }, lo.toPrecision(4)));
  s.append(svg('polyline', { points: points.map((p) => x(p[0]).toFixed(1) + ',' + y(p[1]).toFixed(1)).join(' ') }));
  return s;
}

async function alarms() {
  if (!state.device) {
    return;
  }
  state.object = null;
  document.getElementById('detail-title').textContent = 'Alarms of device ' + state.device;
  const body = document.getElementById('detail-body');
  body.replaceChildren(el('p', { class: 'muted' }, 'Reading…'));
  const data = await call('alarms', { device: state.device });
  body.replaceChildren();
  const d = data.result && data.result.devices ? data.result.devices[0] : null;
  if (!d) {
    body.append(el('p', { class: 'error' }, data.error || 'no result'));
    return;
  }
  if (d.error) {
    body.append(el('p', { class: 'error' }, failure(d.error)));
    return;
  }
  const events = d.events || [];
  body.append(events.length ? table(events.length + (events.length === 1 ? ' active event' : ' active events')
    + (d.method ? ', ' + d.method : ''),
    ['Object', 'Event state', 'Not acknowledged'],
    events.map((e) => [e.object, String(e.eventState), plain(e.unacknowledged)]))
    : el('p', {}, 'No active alarm or event.'));
}

// Changes: a plan, the confirmation of the person, then the send of that plan only.

async function plan(tool, device, object, value, priority) {
  const args = { device: device, object: object, priority: priority };
  if (tool === 'write') {
    args.value = value;
  }
  status('Reading the value before…');
  const data = await post('/api/plan', { tool: tool, arguments: args });
  if (!data.plan) {
    status(data.error || 'the change was refused', true);
    return;
  }
  state.plan = { id: data.plan, device: device, object: object, question: data.question };
  document.getElementById('question').textContent = data.question;
  status('');
  document.getElementById('confirm').showModal();
}

async function send() {
  const p = state.plan;
  state.plan = null;
  document.getElementById('confirm').close();
  if (!p) {
    return;
  }
  status('Sending…');
  const data = await post('/api/send', { plan: p.id });
  if (state.device === p.device) {
    await loadObjects(true);
    if (state.object === p.object) {
      const row = state.objects.find((o) => o.object === p.object);
      await selectObject(p.object, row && row.name ? String(row.name) : '');
    }
  }
  if (data.code === 0) {
    status('Sent: ' + p.question.replace(/\. Send\?$/, '') + '.');
  } else {
    status(data.error || 'the change failed', true);
  }
}

async function cancel() {
  const p = state.plan;
  state.plan = null;
  document.getElementById('confirm').close();
  if (p) {
    await post('/api/cancel', { plan: p.id });
  }
  status('Not sent.');
}

async function start() {
  const r = await fetch('/api/info', { credentials: 'same-origin' });
  if (!r.ok) {
    status('Open the address that bacnet ui printed.', true);
    return;
  }
  state.info = await r.json();
  document.getElementById('site').textContent = state.info.site ? 'site ' + state.info.site : 'no site profile';
  document.getElementById('version').textContent = 'bacnet ' + state.info.version;
  if (state.info.readOnly) {
    const lock = document.getElementById('lock');
    lock.textContent = 'Read-only: ' + state.info.readOnly;
    lock.hidden = false;
  }
  document.getElementById('discover-form').addEventListener('submit', discover);
  document.getElementById('add-form').addEventListener('submit', addDevice);
  document.getElementById('filter').addEventListener('input', showObjects);
  document.getElementById('refresh').addEventListener('click', () => loadObjects(false));
  document.getElementById('live').addEventListener('change', (e) => setLive(e.target.checked));
  document.getElementById('alarms').addEventListener('click', alarms);
  document.getElementById('send').addEventListener('click', send);
  document.getElementById('cancel').addEventListener('click', cancel);
  document.getElementById('confirm').addEventListener('cancel', (e) => { e.preventDefault(); cancel(); });
}

start();
