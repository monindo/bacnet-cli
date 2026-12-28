// Go to a view, a device or a point with the keyboard: Ctrl+K, or Cmd+K on macOS.

import { magnify } from './icons.js';
import { TERMS } from './help.js';
import { VIEWS } from './nav.js';
import { C, h } from './parts.js';
import { go, openDevice, store, title, toggleHelp } from './store.js';

const query = Vue.ref('');
const at = Vue.ref(0);

// Each place of the page, the devices that are known, and the objects of the open device. A text that no place has
// opens a device with this number or address.
function places() {
  const id = store.route.device;
  const objects = id ? ((store.objects[id] || {}).rows || []) : [];
  return [
    ...Object.entries(VIEWS).filter(([v]) => v !== 'device').flatMap(([v, x]) => x.tabs.length ? x.tabs.map(([t, text]) => [x.title + ' · ' + text, () => go(v, t)]) : [[x.title, () => go(v)]]),
    ...Object.keys(store.devices).map((d) => ['Device ' + d + ' · ' + title(d), () => openDevice(d)]),
    ...(id ? VIEWS.device.tabs.map(([t, text]) => [title(id) + ' · ' + text, () => go('device', id, t)]) : []),
    ...objects.slice(0, 20000).map((o) => [o.object + ' · ' + o.name, () => go('device', id, 'points', o.object)]),
    ...Object.values(TERMS).map(([name]) => ['Help · ' + name, () => toggleHelp(true)])
  ];
}

export const Palette = {
  setup() {
    const all = Vue.shallowRef([]);
    Vue.watch(() => store.palette, (on) => {
      if (on) {
        query.value = '';
        at.value = 0;
        all.value = places();
        setTimeout(focus, 0);
      }
    });
    const focus = () => {
      const t = document.getElementById('palette-text');
      if (t) {
        t.focus();
      }
    };
    const hits = Vue.computed(() => {
      const parts = query.value.toLowerCase().split(/\s+/).filter(Boolean);
      return all.value.filter(([text]) => { const s = text.toLowerCase(); return parts.every((p) => s.includes(p)); }).slice(0, 12);
    });
    const open = (x) => {
      store.palette = false;
      if (x) {
        x[1]();
      } else if (/^[0-9][0-9.:]*$/.test(query.value.trim())) {
        openDevice(query.value.trim());
      }
    };
    const key = (e) => {
      const step = e.key === 'ArrowDown' ? 1 : e.key === 'ArrowUp' ? -1 : 0;
      if (step) {
        e.preventDefault();
        at.value = Math.max(0, Math.min(hits.value.length - 1, at.value + step));
      } else if (e.key === 'Enter') {
        e.preventDefault();
        open(hits.value[at.value]);
      }
    };
    return () => h(C.VDialog, { modelValue: store.palette, 'onUpdate:modelValue': (v) => { store.palette = v; }, width: 560, onAfterEnter: focus }, () => h(C.VCard, { id: 'palette', role: 'dialog', 'aria-label': 'Go to' }, () => [
      h(C.VTextField, {
        id: 'palette-text', autofocus: true, prependInnerIcon: magnify, placeholder: 'Go to a view, a device or a point', 'aria-label': 'Go to', modelValue: query.value, 'onUpdate:modelValue': (v) => { query.value = v || ''; at.value = 0; },
        onKeydown: key, variant: 'solo', flat: true, hideDetails: true, role: 'combobox', 'aria-expanded': 'true', 'aria-controls': 'palette-list', 'aria-activedescendant': hits.value.length ? 'place-' + at.value : undefined
      }),
      h('ul', { id: 'palette-list', role: 'listbox', 'aria-label': 'Places' }, hits.value.map((x, i) => h('li', { key: i, id: 'place-' + i, role: 'option', 'aria-selected': String(i === at.value), class: i === at.value ? 'on' : '', onClick: () => open(x) }, x[0]))),
      hits.value.length ? null : h('p', { class: 'muted no-match' }, /^[0-9][0-9.:]*$/.test(query.value.trim()) ? 'Press Enter to open the device ' + query.value.trim() + '.' : 'No match. Type a number or an address to open a device.')
    ]));
  }
};
