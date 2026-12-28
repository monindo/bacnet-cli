// The requests of the page. An operation that reads is a job: its events come on one stream, then its result.

import { store } from './store.js';

const MOST_LINES = 10000;
const waiting = new Map();
const lines = new Map();
const dropped = new Map();
const ticking = new Set();
let source = null;
let last = 0;

async function request(path, body) {
  let r;
  try {
    r = await fetch(path, body === undefined ? { credentials: 'same-origin' } : {
      method: 'POST', credentials: 'same-origin', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
    });
  } catch (e) {
    store.connected = false;
    return { error: 'No answer from bacnet ui. Look at its terminal: it can have stopped.' };
  }
  const text = await r.text();
  let data;
  try {
    data = JSON.parse(text);
  } catch (e) {
    data = { error: text || 'The server answered HTTP ' + r.status + '.' };
  }
  if (!r.ok && (!data || !data.error)) {
    return { error: 'The server answered HTTP ' + r.status + '.' };
  }
  return data;
}

function ended(job) {
  const w = waiting.get(job.id);
  if (w) {
    waiting.delete(job.id);
    w(job);
  }
}

// The lines of a job of events: the last ones only. The views look at store.ticks, which changes four times a second at most.
function line(job, text) {
  let value = text;
  if (text.startsWith('{')) {
    try {
      value = JSON.parse(text);
    } catch (e) {
      value = text;
    }
  }
  const all = lines.get(job) || [];
  if (!all.length) {
    lines.set(job, all);
  }
  all.push(value);
  if (all.length > MOST_LINES + 1000) {
    dropped.set(job, (dropped.get(job) || 0) + all.length - MOST_LINES);
    all.splice(0, all.length - MOST_LINES);
  }
  if (!ticking.has(job)) {
    ticking.add(job);
    setTimeout(() => {
      ticking.delete(job);
      store.ticks[job] = (store.ticks[job] || 0) + 1;
    }, 250);
  }
}

export const linesOf = (job) => lines.get(job) || [];

// How many lines of a job the page forgot: the first line of linesOf has this number.
export const firstOf = (job) => dropped.get(job) || 0;

function receive(e) {
  last = Number(e.lastEventId);
  const m = JSON.parse(e.data);
  if (m.type === 'note') {
    const lines = store.notes[m.job] || (store.notes[m.job] = []);
    lines.push(m.data);
    if (lines.length > 500) {
      lines.splice(0, lines.length - 500);
    }
    return;
  }
  if (m.type === 'line') {
    line(m.job, m.data);
    return;
  }
  if (m.type === 'progress') {
    if (store.jobs[m.job]) {
      store.jobs[m.job].progress = m.data;
    }
    return;
  }
  store.jobs[m.job] = m.data;
  if (m.type === 'end') {
    ended(m.data);
  }
}

export async function connect() {
  const info = await request('/api/info');
  if (info.error) {
    store.failure = info.error;
    return;
  }
  const list = await request('/api/jobs');
  for (const j of list.jobs || []) {
    store.jobs[j.id] = j;
  }
  // After a reload, the notes and the lines of the jobs that run come again.
  last = Math.min(list.lastEvent || 0, ...(list.jobs || []).filter((j) => !j.ended && j.first).map((j) => j.first - 1));
  store.operations = Vue.markRaw(await request('/api/operations'));
  store.info = info;
  listen();
}

function listen() {
  source = new EventSource('/api/events?after=' + last);
  source.onopen = () => { store.connected = true; };
  source.onmessage = receive;
  source.onerror = () => {
    store.connected = false;
    if (source.readyState === EventSource.CLOSED) {
      setTimeout(listen, 5000);
    }
  };
}

// Starts an operation. Gives the job, or {error}.
export async function start(operation, args, format) {
  const job = await request('/api/jobs', { operation: operation, arguments: args, ...(format ? { format: format } : {}) });
  if (!job.error && !store.jobs[job.id]) {
    store.jobs[job.id] = job;
  }
  return job;
}

export function end(id) {
  const known = store.jobs[id];
  return known && known.ended ? Promise.resolve(known) : new Promise((resolve) => {
    const before = waiting.get(id);
    waiting.set(id, (job) => {
      if (before) {
        before(job);
      }
      resolve(job);
    });
  });
}

// The output of a job that ended: a document, or a text.
export async function output(id) {
  const job = store.jobs[id];
  if (job && job.format === 'json') {
    const r = await request('/api/result/' + id);
    return r && r.error && !r.schema ? { error: r.error } : { document: r };
  }
  try {
    const r = await fetch('/api/result/' + id, { credentials: 'same-origin' });
    return r.ok ? { text: await r.text() } : { error: 'The result is not kept any more: run it again.' };
  } catch (e) {
    return { error: 'No answer from bacnet ui.' };
  }
}

// Sends the content of a file. Gives {file, name}: the file is a reference, and never a path.
export async function upload(name, content) {
  try {
    const r = await fetch('/api/files/' + encodeURIComponent(name.replace(/[^\p{L}\p{N} ._()+-]/gu, '_').replace(/^[ .()+-]+/, '')), {
      method: 'PUT', credentials: 'same-origin', headers: { 'Content-Type': 'application/octet-stream' }, body: content
    });
    return await r.json();
  } catch (e) {
    return { error: 'The file was not sent.' };
  }
}

export const refresh = async () => {
  const info = await request('/api/info');
  if (!info.error) {
    store.info = info;
  }
};

export const question = (job) => request('/api/ask/' + job);
export const answer = (job, ask, yes, typed) => request('/api/answer', { job: job, ask: ask, yes: yes, typed: typed });
export const settings = (s) => request('/api/settings', s);

export async function password(job, ask, text) {
  try {
    const r = await fetch('/api/password/' + job + '/' + ask, {
      method: 'POST', credentials: 'same-origin', headers: { 'Content-Type': 'application/octet-stream' }, body: new TextEncoder().encode(text)
    });
    return await r.json();
  } catch (e) {
    return { error: 'No answer from bacnet ui.' };
  }
}

// Runs an operation that reads. Gives {code, result, error, job}.
export async function run(operation, args) {
  const job = await start(operation, args);
  if (job.error) {
    return { code: -1, result: null, error: job.error };
  }
  const last = await end(job.id);
  if (last.state === 'stopped') {
    return { code: last.code, result: null, error: 'Stopped.', job: last };
  }
  const result = await request('/api/result/' + job.id);
  const notes = (store.notes[job.id] || []).filter((l) => /^(bacnet: |warning: )/.test(l));
  return {
    code: last.code, job: last, result: result && result.error && !result.schema ? null : result,
    error: last.code === 0 ? null : notes.join('\n') || 'The command ended with code ' + last.code + '.'
  };
}

export function stop(job) {
  return request('/api/stop', { job: job });
}

export function plan(operation, args) {
  return request('/api/plan', { operation: operation, arguments: args });
}

export function send(id, typed) {
  return request('/api/send', { plan: id, typed: typed });
}

export function cancel(id) {
  return request('/api/cancel', { plan: id });
}
