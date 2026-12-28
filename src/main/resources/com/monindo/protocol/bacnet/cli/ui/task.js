// One task of the person: the fields that the context does not know, the button, and the result in place.

import * as api from './api.js';
import { collect, field, label } from './fields.js';
import { message } from './format.js';
import { C, button, failed, h, locked, primary, state } from './parts.js';
import { Output, documentOf, lines } from './results.js';
import { notify, propose, store } from './store.js';

const ACTIONS = { read: 'Run', change: 'Review the change…', dialog: 'Review the change…', service: 'Start', local: 'Run' };

// `name` is the operation. `preset` has what the context knows: the person does not see these arguments. `first`
// names the fields that show at once; the other ones are under "More options". `meta` has the words of the fields.
// A detached task shows no result here: the view that started it shows the task in its own list. An inline task has
// its few fields and its button in one line. A task that runs by itself has a plain button: its result is the content.
export const Task = {
  props: {
    name: String, preset: Object, first: Array, meta: Object, defaults: Object, submit: String, title: String, warning: String, auto: Boolean, quiet: Boolean,
    action: Function, view: Function, sentence: Function, live: Object, onEnded: Function, onStarted: Function, detached: Boolean, inline: Boolean
  },
  setup(props) {
    const key = props.name + JSON.stringify(props.preset || {});
    if (!store.forms[key]) {
      store.forms[key] = { values: { ...(props.defaults || {}) }, job: null, sent: null, busy: false };
    }
    const form = store.forms[key]; // read it again: the store gives the reactive form
    const op = store.operations[props.name];
    if (!op) {
      return () => failed('This task is not known', props.name);
    }
    const scoped = op.args.some((a) => a.name === 'all') && !(props.preset && 'devices' in props.preset);
    const run = async () => {
      const args = collect(op, form.values, props.preset);
      const missing = op.args.filter((a) => a.required && !(a.name in args));
      if (missing.length) {
        notify('Give: ' + missing.map((a) => label(a, (props.meta || {})[a.name])).join(', ') + '.', true);
        return;
      }
      if (scoped && !args.all && !(args.devices || []).length) {
        notify('Choose the devices, or every device that answers.', true);
        return;
      }
      if (op.mode === 'change') {
        await propose(props.name, args, props.title || 'Send this change?', async (r) => {
          form.sent = Vue.markRaw(r);
          if (props.onEnded) {
            await props.onEnded(r);
          }
        }, true);
        return;
      }
      form.busy = true;
      const job = await api.start(props.name, args);
      form.busy = false;
      if (job.error) {
        notify(message(job.error), true);
        return;
      }
      if (props.onStarted) {
        props.onStarted(job);
      }
      if (props.detached) {
        return;
      }
      form.job = job.id;
      const last = await api.end(job.id);
      if (op.mode === 'local' || op.mode === 'read') {
        api.refresh();
      }
      if (props.onEnded) {
        props.onEnded(last);
      }
    };
    if (props.auto && !form.job) {
      run();
    }
    return () => {
      const meta = props.meta || {};
      const ctx = { device: props.preset && props.preset.device };
      const shown = op.args.filter((a) => !(props.preset && a.name in props.preset) && !(scoped && (a.name === 'all')) && !(meta[a.name] && meta[a.name].hide));
      const first = shown.filter((a) => a.required || (props.first || []).includes(a.name)).sort((a, b) => order(props.first, a) - order(props.first, b));
      const rest = shown.filter((a) => !first.includes(a));
      const j = form.job && store.jobs[form.job];
      const changes = op.mode === 'change' || op.mode === 'dialog';
      const one = (a) => field(op, a, form.values, props.name + '-' + a.name, meta[a.name], ctx);
      const options = rest.length ? h('details', { class: 'more-options' }, [h('summary', null, 'More options'), h('div', { class: 'fields' }, rest.map(one))]) : null;
      return h('div', { class: 'task' }, [
        props.warning ? h(C.VAlert, { type: 'warning', density: 'compact', variant: 'tonal', class: 'mb-3' }, () => props.warning) : null,
        changes && store.info.readOnly ? locked() : h('form', {
          class: 'operation' + (first.length ? props.inline ? ' inline' : '' : ' bare'), 'data-operation': props.name, novalidate: true, onSubmit: (e) => { e.preventDefault(); run(); }
        }, [
          first.length ? h('div', { class: 'fields' }, first.map(one)) : null,
          first.length && !props.inline ? options : null,
          h('div', { class: 'actions line' }, [(props.auto || changes || /…$/.test(props.submit || '') ? button : primary)(props.submit || ACTIONS[op.mode], null, {
            type: 'submit', class: 'run', loading: form.busy || (op.mode === 'change' && store.planning) || Boolean(j && !j.ended && op.mode !== 'service' && !op.lines)
          })]),
          first.length && !props.inline ? null : options
        ]),
        form.job ? h(Output, { job: form.job, key: form.job, action: props.action, view: props.view, sentence: props.sentence, live: props.live, quiet: props.quiet, again: run }) : null,
        form.sent ? h('div', { class: 'output' }, [h('p', { class: 'sentence', role: 'status' }, [state(form.sent.code === 0 ? 'ok' : 'error', form.sent.code === 0 ? 'Sent. The device accepted the change. Changes has the record.' : 'The change was not done.')]),
          form.sent.error ? h('pre', { class: 'log' }, lines(message(form.sent.error))) : null, ...documentOf(form.sent.result)]) : null
      ]);
    };
  }
};

// The fields that show at once keep the order of the task; required ones without a place come first.
function order(first, a) {
  const i = (first || []).indexOf(a.name);
  return i < 0 ? -1 : i;
}
