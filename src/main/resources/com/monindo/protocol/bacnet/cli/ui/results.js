// The result of a task, in place: one sentence that carries the result, then the data, then what can be saved.

import * as api from './api.js';
import { address, count, failure, instant, message, plain, show, words } from './format.js';
import { C, button, commandLine, h, state, table, todo } from './parts.js';
import { notify, openDevice, store } from './store.js';

const MOST_SMALL = 100;
const MOST_LINES = 500;
const seen = new Map();

const CODES = { 1: 'internal error', 2: 'not valid', 3: 'no answer', 4: 'the device refused', 5: 'stopped by a safety rule', 6: 'partial result' };

// The state of a task in a few words.
export function result(j) {
  return j.state === 'running' ? state('busy', j.asks ? 'waits for you' : 'runs') : j.state === 'stopping' ? state('busy', 'stops') : j.state === 'stopped' ? state('quiet', 'stopped')
    : j.code === 0 ? state('ok', 'ended') : state(j.code === 6 ? 'warning' : 'error', CODES[j.code] || 'code ' + j.code);
}

// ---- A document of the command: its fields, then a table for each list.

const isValue = (v) => v && typeof v === 'object' && !Array.isArray(v) && (('type' in v && ('value' in v || 'instance' in v)) || 'ip' in v || 'class' in v);
const isScalar = (v) => v === null || typeof v !== 'object' || isValue(v) || (Array.isArray(v) && v.every((x) => x === null || typeof x !== 'object' || isValue(x)));

function cell(key, v) {
  if (v === null || v === undefined || v === '') {
    return '';
  }
  if (v === true || v === false) {
    return v ? 'yes' : 'no';
  }
  if (typeof v === 'object' && 'ip' in v) {
    return address(v);
  }
  if (typeof v === 'object' && 'class' in v && 'code' in v) {
    return state('error', v.class + ': ' + v.code);
  }
  if ((key === 'status' || key === 'outcome') && ['ok', 'warning', 'error', 'pass', 'fail', 'skip'].includes(v)) {
    return verdict(v);
  }
  if (Array.isArray(v) && v.every((x) => x === null || typeof x !== 'object' || isValue(x))) {
    return v.length > 20 ? tree(v, 0) : v.map(plain).join(', ');
  }
  return typeof v === 'string' ? instant(v) : isScalar(v) ? plain(v) : tree(v, 0);
}

const VERDICTS = { ok: ['ok', 'passed'], pass: ['ok', 'passed'], warning: ['warning', 'look at it'], warn: ['warning', 'look at it'], fail: ['error', 'failed'], error: ['error', 'failed'], skip: ['quiet', 'not checked'], info: ['quiet', 'noted'] };

export const verdict = (v) => state((VERDICTS[v] || ['quiet'])[0], (VERDICTS[v] || [0, show(v)])[1]);

// A list or a structure opens as a tree; its size on the screen is bounded.
export function tree(v, depth) {
  const inner = v && typeof v === 'object' && 'type' in v && 'value' in v ? v.value : v;
  if (!inner || typeof inner !== 'object' || depth > 6 || ('type' in inner && 'instance' in inner)) {
    return h('span', { class: 'text' }, plain(v));
  }
  const all = Object.entries(inner);
  const list = Array.isArray(inner);
  return h('details', null, [h('summary', null, list ? count(all.length, 'item', 'items') : count(all.length, 'field', 'fields')),
    h('ul', null, all.slice(0, 100).map(([k, x]) => h('li', { key: k }, [h('span', { class: 'muted' }, (list ? Number(k) + 1 : show(k)) + ': '), tree(x, depth + 1)]))),
    all.length > 100 ? h('p', { class: 'muted' }, (all.length - 100) + ' more') : null]);
}

// A field of the command gets its words; a name from a device stays as it is.
const name = (k) => /^[a-z][a-z0-9]*([A-Z][a-z0-9]*)*$/.test(k) ? words(k) : show(k);

const text = (v) => typeof v === 'string' ? instant(v) : typeof v === 'object' && v !== null && 'class' in v ? v.class + ': ' + v.code : plain(v);

// The rows of a list of objects. A long list is a virtual table: only the rows on the screen are in the page.
export function rows(caption, list, action) {
  const keys = [...new Set(list.slice(0, 200).flatMap((x) => Object.keys(x)))].filter((k) => k !== 'schema' && list.some((x) => x[k] !== null && x[k] !== undefined));
  const heads = keys.map(name);
  if (list.length <= MOST_SMALL) {
    return table(caption, action ? [...heads, ''] : heads, list.map((x) => [...keys.map((k) => cell(k, x[k])), ...(action ? [action(x) || ''] : [])]));
  }
  return h('div', null, [caption ? h('p', { class: 'muted' }, caption) : null, h(C.VDataTableVirtual, {
    items: list.map((x, i) => ({ row: i, ...Object.fromEntries(keys.map((k, n) => ['c' + n, isScalar(x[k]) ? text(x[k]) : JSON.stringify(x[k]).slice(0, 200)])) })),
    headers: [...keys.map((k, n) => ({ title: name(k), key: 'c' + n })), ...(action ? [{ title: '', key: 'action', sortable: false }] : [])],
    itemValue: 'row', density: 'compact', fixedHeader: true, height: 420
  }, {
    ...Object.fromEntries(keys.map((k, n) => ['item.c' + n, ({ item }) => h('div', { class: 'name', title: show(item['c' + n]) }, show(item['c' + n]))])),
    ...(action ? { 'item.action': ({ item }) => action(list[item.row]) } : {})
  })]);
}

export function documentOf(d, action, depth) {
  if (d === null || d === undefined) {
    return [];
  }
  if (Array.isArray(d)) {
    return [d.length && !isScalar(d) ? rows(count(d.length, 'row', 'rows'), d, action) : h('p', null, cell('', d) || 'None.')];
  }
  if (isScalar(d)) {
    return [h('p', { class: 'text' }, cell('', d))];
  }
  const all = Object.entries(d).filter(([k]) => k !== 'schema');
  const fields = all.filter(([, v]) => isScalar(v) && !(Array.isArray(v) && !v.length));
  return [
    fields.length ? table('', ['', ''], fields.map(([k, v]) => [name(k), cell(k, v)])) : null,
    ...all.filter(([, v]) => !isScalar(v) || (Array.isArray(v) && !v.length)).map(([k, v]) => h('section', { key: k }, Array.isArray(v)
      ? [h('h3', null, name(k)), v.length ? rows(count(v.length, 'row', 'rows'), v, action) : h('p', { class: 'muted' }, 'None.')]
      : [h('h3', null, name(k)), ...(depth > 3 ? [tree(v, 0)] : documentOf(v, null, (depth || 0) + 1))]))
  ];
}

// ---- What each task says first, and how its data shows. A sentence is [state or null, text].

export const ms = (micros) => micros === null || micros === undefined ? '' : (micros / 1000).toFixed(micros < 10000 ? 1 : 0) + ' ms';
export const drift = (n) => n === null || n === undefined ? '' : Math.abs(n) < 1000 ? n + ' ms' : (n / 1000).toFixed(1) + ' s';
const open = (device, object) => button('Open', () => openDevice(device, object ? 'points' : 'overview', object), { size: 'x-small' });
export const errors = (list) => (list || []).length ? table('Not read', ['Device', 'Why'], list.map((e) => [e.device, failure(e.error || e)])) : null;

export const SENTENCE = {
  ping: (d) => [d.answered === d.sent ? 'ok' : d.answered ? 'warning' : 'error', d.answered + ' of ' + d.sent + ' answered' + (d.answered ? ', ' + ms(d.averageMicros) + ' mean, ' + ms(d.maxMicros) + ' at most' : '')],
  routers: (d) => [null, count((d.routers || []).length, 'router answered', 'routers answered') + (d.localNetwork ? '. This network has the number ' + d.localNetwork : '')],
  doctor: (d) => {
    const bad = (d.checks || []).filter((c) => c.status === 'fail' || c.status === 'error').length;
    return [bad ? 'error' : 'ok', bad ? count(bad, 'check', 'checks') + ' of ' + d.checks.length + ' found a problem' : 'Nothing wrong was found in ' + count(d.checks.length, 'check', 'checks')];
  },
  'who-has': (d) => [null, count((d.answers || []).length, 'device has it', 'devices have it')],
  'audit-health': (d) => [(d.findings || []).length ? 'warning' : 'ok', count((d.devices || []).length, 'device', 'devices') + ' checked, ' + ((d.findings || []).length ? count(d.findings.length, 'finding', 'findings') : 'nothing out of limits')],
  'time-check': (d) => {
    const read = (d.devices || []).filter((x) => !x.error);
    const worst = read.reduce((m, x) => Math.max(m, Math.abs(x.driftMs || 0)), 0);
    return [read.length < (d.devices || []).length || worst > 60000 ? 'warning' : 'ok', count(read.length, 'clock', 'clocks') + ' read' + (read.length ? ', the largest difference is ' + drift(worst) : '')];
  },
  'audit-overrides': (d) => [d.flagged ? 'warning' : (d.findings || []).length ? null : 'ok', (d.findings || []).length ? count(d.findings.length, 'command or override', 'commands and overrides') + ' in ' + count(d.objects, 'object', 'objects')
    + (d.flagged ? ', ' + d.flagged + ' to look at' : '') : 'No command and no override in ' + count(d.objects, 'object', 'objects')],
  survey: (d) => [(d.findings || []).length ? 'warning' : 'ok', count((d.devices || []).length, 'device', 'devices') + ', ' + count((d.routers || []).length, 'router', 'routers') + ', '
    + ((d.findings || []).length ? count(d.findings.length, 'finding', 'findings') : 'no finding')],
  probe: (d) => checks(d),
  'probe-write': (d) => checks(d),
  diff: (d) => [d.equal ? 'ok' : 'warning', d.equal ? 'No difference' : 'The two are different'],
  trend: (d) => [null, count((d.records || []).length, 'record', 'records')],
  'event-log': (d) => [null, count((d.records || []).length, 'record', 'records')],
  enrollments: (d) => [null, count((d.enrollments || []).length, 'object reports', 'objects report') + ' events'],
  'audit-query': (d) => [null, count((d.records || d.entries || []).length, 'record', 'records')]
};

function checks(d) {
  const all = d.checks || [];
  const bad = all.filter((c) => c.outcome === 'fail').length;
  const warned = all.filter((c) => c.outcome === 'warn' || c.outcome === 'warning').length;
  return [bad ? 'error' : warned ? 'warning' : 'ok', count(all.length, 'check', 'checks') + ': ' + (bad ? bad + ' failed' : 'none failed') + (warned ? ', ' + warned + ' to look at' : '')];
}

function finding(f) {
  return typeof f === 'string' ? show(f) : [f.device === undefined || f.device === null ? '' : 'Device ' + f.device + ': ', words(f.check || f.kind || f.code || ''), f.detail || f.text || f.message ? ' — ' + message(f.detail || f.text || f.message) : ''].join('');
}

export const findings = (list, title) => (list || []).length ? h('section', null, [h('h3', null, title || 'To look at'), h('ul', { class: 'findings' }, list.map((f, i) => h('li', { key: i }, [state('warning', ''), h('span', { class: 'text' }, finding(f))])))]) : null;

// The release of a command that stays: the views that can change devices give it.
export const RENDER = {
  ping: (d) => d.answered ? [table('', ['Fastest', 'Mean', 'Slowest'], [[ms(d.minMicros), ms(d.averageMicros), ms(d.maxMicros)]])] : [],
  routers: (d) => [(d.routers || []).length ? rows('', d.routers) : h('p', { class: 'muted' }, 'No router answered. A site with one network has none.'), findings(d.warnings)],
  doctor: (d) => [table('', ['Check', 'Result', 'What was found', 'What to correct'], (d.checks || []).map((c) => [words(c.check), verdict(c.status), message(c.detail), message(c.fix)]))],
  'who-has': (d) => (d.answers || []).length ? [table('', ['Device', 'Address', 'Object', 'Name', ''], d.answers.map((a) => [a.device, address(a.address), a.object, a.name, open(a.device, a.object)]))] : [],
  'audit-health': (d) => [table('', ['Device', 'Answer time', 'Clock difference', 'Objects', 'Largest message', 'Problem', ''], (d.devices || []).map((x) => [x.device, x.responseMs === null ? '' : x.responseMs + ' ms', drift(x.driftMs),
    plain(x.objects), x.maxApdu ? x.maxApdu + ' octets' : '', x.error ? state('error', message(x.error)) : '', open(x.device)])), findings(d.findings)],
  'time-check': (d) => [table('', ['Device', 'Time of the device', 'Difference', 'Offset from UTC', ''], (d.devices || []).map((x) => x.error ? [x.device, state('error', failure(x.error)), '', '', '']
    : [x.device, instant(x.deviceTime), drift(x.driftMs), x.utcOffset === null || x.utcOffset === undefined ? '' : x.utcOffset + ' min' + (x.zoneAssumed ? ' (assumed)' : ''), '']))],
  survey: (d) => [(d.devices || []).length ? table('', ['Device', 'Name', 'Vendor', 'Model', 'Firmware', 'Address', ''], d.devices.map((x) => [x.device, x.name, x.vendor, x.model, x.firmware, x.address, open(x.device)])) : null,
    (d.routers || []).length ? rows('Routers', d.routers) : null, findings(d.findings), findings(d.warnings, 'Notes')],
  probe: (d) => probe(d),
  'probe-write': (d) => probe(d)
};

function probe(d) {
  const peer = d.peer || {};
  return [peer.deviceInstance === undefined ? null : h('p', { class: 'muted' }, ['Device ' + show(peer.deviceInstance), peer.vendorName, peer.modelName, peer.firmwareRevision].filter(Boolean).map(show).join(' · ')),
    table('', ['Check', 'Result', 'What a device must do', 'What was found'], (d.checks || []).map((c) => [words(c.check), verdict(c.outcome), show(c.expected),
      (c.findings || []).length ? h('ul', { class: 'plain-list' }, c.findings.map((f, i) => h('li', { key: i, class: 'text' }, finding(f)))) : ''])),
    h('p', { class: 'muted' }, 'The report holds names and addresses of the site. Look at it before you share it.')];
}

// ---- The result of a task.

const size = (n) => n < 1024 ? n + ' octets' : n < 1048576 ? (n / 1024).toFixed(1) + ' KiB' : (n / 1048576).toFixed(1) + ' MiB';

// Runs a task again for another form of its result, and saves it.
export async function download(operation, args, format) {
  const job = await api.start(operation, args, format);
  if (job.error) {
    notify(message(job.error), true);
    return;
  }
  const done = await api.end(job.id);
  if (done.code !== 0 && done.code !== 6) {
    notify('The file was not made: look at the task ' + done.id + ' in Activity.', true);
    return;
  }
  const a = document.createElement('a');
  a.href = '/api/result/' + job.id + '?download';
  a.download = '';
  a.click();
}

const SAVES = { html: 'report', md: 'text', xml: 'JUnit' };
const save = (href, text) => h(C.VBtn, { size: 'small', variant: 'outlined', href: href, download: '' }, () => text);
const saveName = (f) => 'Save ' + (SAVES[String(f.name).split('.').pop()] || show(f.name)) + ' (' + size(f.size) + ')';

// The events of a task, as they come: the last ones, the newest first.
export const Lines = {
  props: { job: String },
  setup(props) {
    return () => {
      const n = store.ticks[props.job];
      const all = api.linesOf(props.job);
      if (!n || !all.length) {
        return h('p', { class: 'muted' }, 'Nothing yet.');
      }
      const last = all.slice(-MOST_LINES);
      if (last.every((x) => typeof x === 'object')) {
        return rows(count(all.length, 'event', 'events') + (all.length > MOST_LINES ? ', the last ' + MOST_LINES + ' below' : '') + ', the newest first', last.reverse());
      }
      return h('pre', { class: 'log' }, last.map((x) => typeof x === 'object' ? JSON.stringify(x) : show(x)).join('\n'));
    };
  }
};

// A text of many lines: each line is shown as data, and the text has a limit.
export function lines(t) {
  const all = t.split('\n');
  return all.slice(0, 5000).map(show).join('\n') + (all.length > 5000 ? '\n… ' + (all.length - 5000) + ' more lines: save the text' : '');
}

export const Output = {
  props: { job: String, action: Function, view: Function, sentence: Function, plain: Boolean, live: Object, quiet: Boolean, again: Function },
  setup(props) {
    const data = Vue.shallowRef(seen.get(props.job) || null);
    const load = async () => {
      const j = store.jobs[props.job];
      if (!j || !j.ended || data.value || j.lines) {
        return;
      }
      const r = await api.output(props.job);
      data.value = Vue.markRaw(r);
      seen.set(props.job, data.value);
      if (seen.size > 8) {
        seen.delete(seen.keys().next().value);
      }
    };
    Vue.watch(() => (store.jobs[props.job] || {}).ended, load, { immediate: true });
    return () => {
      const j = store.jobs[props.job];
      if (!j) {
        return h('p', { class: 'muted' }, 'This task is not in the list any more. Run it again.');
      }
      const op = store.operations[j.operation] || {};
      const notes = store.notes[j.id] || [];
      const d = data.value;
      const bad = j.ended && j.code !== 0 && j.state !== 'stopped';
      const said = notes.filter((l) => /^(bacnet: |warning: |refused)/.test(l)).join('\n');
      const doc = d && d.document;
      const sentence = doc && !Array.isArray(doc) ? (props.sentence || SENTENCE[j.operation]) : null;
      const first = sentence ? sentence(doc, j) : null;
      const view = props.view || RENDER[j.operation];
      const files = j.files || [];
      return h('div', { class: 'output', 'data-job': j.id, 'data-state': j.ended ? 'ended' : j.state, 'data-code': j.ended ? j.code : null }, [
        !j.ended ? h('div', { class: 'actions line' }, [result(j), j.state === 'running' ? button('Stop', () => api.stop(j.id), { class: 'stop' }) : null]) : j.state === 'stopped' ? h('div', { class: 'actions line' }, [result(j)]) : null,
        j.progress && !j.ended ? h('div', { role: 'status' }, [h('p', { class: 'muted' }, show(j.progress.what) + ' ' + (j.progress.done + 1) + ' of ' + j.progress.total),
          h(C.VProgressLinear, { modelValue: 100 * j.progress.done / Math.max(1, j.progress.total), color: 'primary', height: 4, 'aria-label': 'Progress' })])
          : !j.ended && !j.lines && !j.asks ? h(C.VProgressLinear, { indeterminate: true, color: 'primary', height: 2, 'aria-label': 'The task runs' }) : null,
        bad ? h(C.VAlert, { type: j.code === 6 ? 'warning' : 'error', density: 'compact', variant: 'tonal', role: 'alert' }, () => [
          h('p', null, message(said) || (CODES[j.code] ? 'The task ended: ' + CODES[j.code] + '.' : 'The task ended with code ' + j.code + '.')), todo(said || CODES[j.code])]) : null,
        first ? h('p', { class: 'sentence', role: 'status' }, [first[0] ? state(first[0], first[1]) : h('strong', null, first[1])]) : null,
        j.lines ? h(props.live || Lines, { job: j.id }) : null,
        d && d.error ? h('p', { class: 'muted' }, show(d.error)) : null,
        d && d.text ? h('pre', { class: 'log' }, lines(d.text)) : null,
        ...(doc ? view ? view(doc, j, props.action, props.again) : documentOf(doc, props.action) : []),
        j.ended && !bad && d && !d.document && !d.text && !files.length ? h('p', { class: 'muted' }, 'The task ended and gave no data.') : null,
        j.ended && !j.lines && (files.length || (d && (d.document || d.text)) || (op.formats || []).length) ? h('div', { class: 'actions line saves' }, [
          ...files.map((f, i) => save('/api/files/' + j.id + '/' + i, saveName(f))),
          d && (d.document || d.text) ? save('/api/result/' + j.id + '?download', 'Save ' + (j.format ? j.format.toUpperCase() : 'text')) : null,
          ...(!bad ? op.formats || [] : []).map((f) => button('Save ' + f.toUpperCase(), () => download(j.operation, j.arguments, f)))
        ]) : j.ended && j.lines ? h('div', { class: 'actions line saves' }, [save('/api/result/' + j.id + '?download', 'Save the events')]) : null,
        notes.length && !props.quiet ? h('details', { class: 'notes' }, [h('summary', null, 'Notes of the task (' + notes.length + ')'), h('pre', null, notes.slice(-200).map(show).join('\n'))]) : null,
        commandLine(j.command)
      ]);
    };
  }
};
