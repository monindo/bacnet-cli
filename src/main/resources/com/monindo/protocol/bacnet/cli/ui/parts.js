// Small parts that the views share. Everything is built with h(): text goes into the page as text only.

import * as icons from './icons.js';
import { message, show } from './format.js';
import { TERMS, advice } from './help.js';
import { VIEWS } from './nav.js';
import { go, notify, store } from './store.js';

export const h = Vue.h;
export const C = Vuetify.components;

export const icon = (name, props) => h(C.VIcon, { icon: icons[name], size: 'small', 'aria-hidden': 'true', ...props });

export const button = (text, onClick, props) => h(C.VBtn, { size: 'small', variant: 'outlined', onClick: onClick, ...props }, {
  default: () => text,
  loader: () => h(C.VProgressCircular, { indeterminate: true, size: 18, width: 2, 'aria-label': 'Working' })
});

// The main action of a pane or a view.
export const primary = (text, onClick, props) => button(text, onClick, { variant: 'flat', color: 'primary', ...props });

export const iconButton = (name, label, onClick, props) => h(C.VBtn, {
  icon: icons[name], size: 'small', variant: 'text', 'aria-label': label, title: label, onClick: onClick, ...props
});

const STATES = {
  ok: ['checkCircle', 'success'], warning: ['alert', 'warning'], error: ['alertCircle', 'error'],
  quiet: ['circleOutline', 'secondary'], busy: ['timerSand', 'secondary']
};

// A state always has an icon and a word.
export const state = (kind, text) => h('span', { class: 'state ' + kind }, [icon(STATES[kind][0], { color: STATES[kind][1] }), show(text)]);

// The title of a view: the thing or the task, one sentence, and the main action at the right.
export const heading = (title, lead, actions) => h('div', { class: 'heading' }, [
  h('div', { class: 'heading-text' }, [h('h1', null, title), lead ? h('p', { class: 'lead' }, lead) : null]), h('div', { class: 'actions' }, actions || [])
]);

// The tabs of a view, under its title.
export const tabs = (view, current, to) => h(C.VTabs, {
  modelValue: current, 'onUpdate:modelValue': (t) => { if (t && t !== current) { to(t); } }, density: 'compact', color: 'primary', class: 'tabs', showArrows: true
}, () => VIEWS[view].tabs.map(([id, text]) => h(C.VTab, { value: id, key: id, id: 'tab-' + id }, () => text)));

// A view of the rail with its title and its tabs. `body` gives the content of the tab.
export const page = (view, lead, body, actions) => h('div', null, [
  heading(VIEWS[view].title, lead, actions),
  VIEWS[view].tabs.length ? tabs(view, store.route.tab, (t) => go(view, t)) : null,
  body
]);

// One task: its title, one sentence, then its controls and its result.
export const pane = (title, lead, body, options) => {
  const o = options || {};
  return h('section', { class: 'pane pad' + (o.class ? ' ' + o.class : ''), id: o.id }, [
    title || lead ? h('header', { class: 'pane-head' }, [h('div', { class: 'heading-text' }, [title ? h('h2', null, title) : null, lead ? h('p', { class: 'lead' }, lead) : null]),
      o.actions ? h('div', { class: 'actions' }, o.actions) : null]) : null,
    ...(Array.isArray(body) ? body : [body])
  ]);
};

export const loading = (text) => h('div', { class: 'blank', role: 'status' }, [
  h(C.VProgressCircular, { indeterminate: true, size: 24, width: 2, color: 'primary', 'aria-label': 'Working' }), h('p', null, text)
]);

// Nothing yet: what this is, and the next action.
export const empty = (title, text, action) => h('div', { class: 'blank' }, [h('h2', null, title), h('p', { class: 'muted' }, text), action || null]);

// What to do about an error, when the help knows it.
export const todo = (error) => {
  const a = advice(error, store.route.view + (store.route.tab ? '/' + store.route.tab : ''));
  return a ? h('p', { class: 'todo' }, [h('strong', null, 'What to do. '), a]) : null;
};

export const failed = (title, error, again) => h('div', { class: 'blank', role: 'alert' }, [
  state('error', title), h('p', { class: 'error-text' }, message(error)), todo(error), again ? button('Try again', again) : null
]);

// One line that says why the change controls are absent.
export const locked = () => h('p', { class: 'muted locked' }, [icon('lockOutline'), ' Changes are refused: ' + show(store.info.readOnly) + '.']);

// A small table. A cell is text of the device, or a node.
export const table = (caption, headers, rows) => h('div', { class: 'scroll' }, [h('table', { class: 'plain' }, [
  caption ? h('caption', null, caption) : null,
  h('thead', null, [h('tr', null, headers.map((x) => h('th', { scope: 'col' }, x)))]),
  h('tbody', null, rows.map((r, i) => h('tr', { key: i }, r.map((c, k) => h('td', { key: k }, [Vue.isVNode(c) ? c : show(c)])))))
])]);

// Facts as a list of names and values.
export const facts = (list) => h('dl', { class: 'facts' }, list.filter((x) => x && x[1] !== '' && x[1] !== null && x[1] !== undefined)
  .flatMap(([k, v]) => [h('dt', { key: 'k' + k }, k), h('dd', { key: 'v' + k }, [Vue.isVNode(v) ? v : show(v)])]));

export async function copy(text) {
  try {
    await navigator.clipboard.writeText(text);
    notify('Copied.');
  } catch (e) {
    notify('The browser did not copy the text. Select it and copy it.', true);
  }
}

// The command line of a result: one folded line.
export const commandLine = (text) => text ? h('details', { class: 'command' }, [h('summary', null, 'Command line'), h('div', { class: 'command-text' }, [
  h('code', null, show(text)), iconButton('contentCopy', 'Copy the command line', () => copy(text), { size: 'x-small' })])]) : null;

// A text to copy, such as a command for a terminal.
export const copyLine = (text) => h('div', { class: 'command-text' }, [h('code', null, show(text)), iconButton('contentCopy', 'Copy', () => copy(text), { size: 'x-small' })]);

// The note of a term of the protocol: a small button that opens on a click and on focus.
export const term = (key) => {
  const [name, text] = TERMS[key];
  return h(C.VMenu, { openOnClick: true, openOnFocus: true, closeOnContentClick: false, location: 'bottom', maxWidth: 340 }, {
    activator: ({ props }) => h('button', { ...props, type: 'button', class: 'term', 'aria-label': 'What is this: ' + name }, [icon('informationOutline', { size: 'x-small' })]),
    default: () => h('div', { class: 'note', role: 'note' }, [h('strong', null, name), h('p', null, text)])
  });
};

// A word with its note.
export const worded = (text, key) => h('span', { class: 'worded' }, [text, term(key)]);

// A menu of actions on a thing: [text, action, changes] for each one.
export const more = (label, items) => h(C.VMenu, { location: 'bottom end' }, {
  activator: ({ props }) => h(C.VBtn, { ...props, size: 'small', variant: 'outlined', appendIcon: icons.menuDown, class: 'more' }, () => label),
  default: () => h(C.VList, { density: 'compact' }, () => items.filter(Boolean).map(([text, action], i) => h(C.VListItem, { key: i, title: text, onClick: action })))
});

// The properties of the rows of a virtual table: a row is a control for the keyboard too.
export const pick = (open, selected) => ({ item }) => ({
  tabindex: 0, class: selected(item) ? 'pick selected' : 'pick', 'aria-selected': String(selected(item)),
  onClick: (e) => {
    if (!e.target.closest('.v-selection-control, button, a')) {
      open(item);
    }
  },
  onKeydown: (e) => {
    const to = e.key === 'ArrowDown' ? e.currentTarget.nextElementSibling
      : e.key === 'ArrowUp' ? e.currentTarget.previousElementSibling : null;
    if (e.key === 'Enter' && e.target === e.currentTarget) {
      open(item);
    } else if (to && to.tabIndex === 0) {
      e.preventDefault();
      to.focus();
    }
  }
});

// A small button that filters a list: it says whether it is on.
export const chip = (text, on, onClick, kind) => h('button', { type: 'button', class: 'chip' + (on ? ' on' : '') + (kind ? ' ' + kind : ''), 'aria-pressed': on === null ? undefined : String(Boolean(on)), onClick: onClick }, text);

// A switch of two or three choices in one line.
export const choice = (value, items, set, label) => h(C.VBtnToggle, { modelValue: value, 'onUpdate:modelValue': (v) => { if (v !== undefined && v !== null) { set(v); } }, density: 'compact', variant: 'outlined', divided: true, mandatory: true, color: 'primary', 'aria-label': label, class: 'choice' },
  () => items.map(([v, text]) => h(C.VBtn, { value: v, key: v, size: 'small' }, () => text)));
