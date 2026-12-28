// The dialogs before a change: the whole plan, what to type for a change that is hard to take back, and a password.

import { message, plain, show, words } from './format.js';
import { C, button, commandLine, h, state, table } from './parts.js';
import { answer, cancelPlan, sendPlan, store } from './store.js';
import { tree } from './results.js';

const typed = Vue.ref('');
const secret = Vue.ref('');

// True when each request of the plan is a write with the value now and the new value.
const valued = (p) => (p.requests || []).length > 0 && p.requests.every((r) => 'after' in r);

function requests(p) {
  const all = p.requests || [];
  if (all.length < 1) {
    return null;
  }
  const values = valued(p);
  const more = p.total > all.length ? ' The first ' + all.length + ' of ' + p.total + ' are below.' : '';
  if (values) {
    return table(p.total + (p.total === 1 ? ' write.' : ' writes.') + more, ['Device', 'What', 'Priority', 'Value now', 'New value'], all.map((r) => [r.device, r.target, plain(r.priority) || 'none',
      r.before === null ? h('span', { class: 'muted' }, 'not known') : plain(r.before), h('strong', null, plain(r.after))]));
  }
  const everyone = all.some((r) => r.device === null);
  return h('div', null, [table(p.total + (p.total === 1 ? ' request.' : ' requests.') + more, ['Device', 'Request', 'Details'], all.map((r) => [
    r.device === null ? r.target : r.device, r.text, r.fields ? h('div', null, Object.entries(r.fields).filter(([, v]) => v !== null).map(([k, v]) => h('div', { key: k }, [h('span', { class: 'muted' }, words(k) + ': '), typeof v === 'object' ? tree(v, 0) : k === 'password' && /^prompt/.test(v) ? 'the page asks for it' : plain(v)])))
      : 'after' in r ? plain(r.before) + ' → ' + plain(r.after) : ''])),
  everyone ? state('warning', 'No device answers this request: there is no value before, and no undo.') : null]);
}

function focusFirst() {
  const b = document.getElementById('typed') || document.getElementById('password') || document.getElementById('cancel');
  if (b) {
    b.focus();
  }
}

// One dialog for a plan and for a question of a job.
export const Confirm = {
  setup() {
    const no = () => {
      if (store.sending) {
        return;
      }
      if (store.plan) {
        cancelPlan();
      } else {
        answer(false);
      }
    };
    const yes = () => {
      const p = store.plan || store.ask;
      if (store.sending || (p.type && typed.value.trim() !== p.type)) {
        return;
      }
      if (store.plan) {
        sendPlan(typed.value.trim());
      } else if (p.kind === 'password') {
        const s = secret.value;
        secret.value = '';
        answer(true, s);
      } else {
        answer(true, typed.value.trim());
      }
    };
    Vue.watch(() => [store.plan, store.ask], () => {
      typed.value = '';
      secret.value = '';
      Vue.nextTick(focusFirst);
    });
    return () => {
      const p = store.plan || store.ask;
      const said = p && p.question ? p.question.replace(/\. Send\?$/, '') : '';
      return h(C.VDialog, { modelValue: Boolean(p), 'onUpdate:modelValue': (v) => { if (!v) { no(); } }, width: 760, scrollable: true, persistent: store.sending, onAfterEnter: focusFirst },
        () => p ? h(C.VCard, { id: 'plan', role: 'alertdialog', 'aria-labelledby': 'plan-title', 'aria-describedby': 'question' }, () => h('form', { onSubmit: (e) => { e.preventDefault(); yes(); } }, [
          h(C.VCardTitle, { id: 'plan-title' }, () => p.kind === 'password' ? 'Password' : p.title || 'Go on with this plan?'),
          h(C.VCardText, { class: 'plan-text' }, () => p.kind === 'password' ? [
            h('p', { id: 'question', class: 'question' }, 'Give ' + show(p.question.replace(/ \(Enter for none\)$/, '')) + '. Leave it empty to send no password.'),
            h('p', { class: 'muted' }, 'BACnet/IP sends it in clear text. bacnet ui does not keep it.'),
            h(C.VTextField, { id: 'password', type: 'password', label: 'Password', modelValue: secret.value, 'onUpdate:modelValue': (v) => { secret.value = v || ''; }, maxlength: 20, autocomplete: 'off', density: 'compact', variant: 'outlined', hideDetails: true })
          ] : [
            h('p', { id: 'question', class: 'question' }, /[{[]"|\{"/.test(said) ? 'Look at the list, then confirm.' : show(said + (/[?.]$/.test(said) ? '' : '.'))),
            requests(p),
            store.plan ? h('p', { class: 'muted' }, valued(p) ? 'Nothing is sent if the value changed after this question.' : 'Nothing is sent if this plan is not the same when you confirm.') : h('p', { class: 'muted' }, 'The task waits ' + store.info.planMinutes + ' minutes for you; then the answer is no.'),
            store.jobs[p.job] && (store.notes[p.job] || []).some((l) => /^warning/.test(l)) ? h('div', null, store.notes[p.job].filter((l) => /^warning/.test(l)).map((l, i) => h('p', { key: i }, [state('warning', message(l))]))) : null,
            p.type ? h(C.VTextField, { id: 'typed', label: 'Type ' + show(p.type) + ' to go on', modelValue: typed.value, 'onUpdate:modelValue': (v) => { typed.value = v || ''; }, autocomplete: 'off', density: 'compact', variant: 'outlined', hideDetails: true }) : null,
            commandLine(p.command)
          ]),
          h(C.VCardActions, null, () => [h(C.VSpacer), button('Cancel', no, { id: 'cancel', variant: 'text', disabled: store.sending }),
            button(p.kind === 'password' ? 'Go on' : 'Send', null, { id: 'send', type: 'submit', variant: 'flat', color: 'primary', loading: store.sending, disabled: Boolean(p.type) && typed.value.trim() !== p.type })])
        ])) : null);
    };
  }
};
