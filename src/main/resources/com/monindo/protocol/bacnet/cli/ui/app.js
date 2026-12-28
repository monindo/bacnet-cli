// The frame of the page: the bar, the rail, the view, the help panel and the dialog of a change.

import { connect } from './api.js';
import { brand, themes } from './brand.js';
import { show } from './format.js';
import * as icons from './icons.js';
import { Confirm } from './dialogs.js';
import { HelpPanel } from './help-panel.js';
import { SECTIONS, VIEWS } from './nav.js';
import { Palette } from './palette.js';
import { C, button, h, icon, iconButton, state } from './parts.js';
import { go, openView, remember, running, store, title, toggleHelp } from './store.js';
import { Activity } from './view-activity.js';
import { Alarms } from './view-alarms.js';
import { Changes } from './view-changes.js';
import { Checks } from './view-checks.js';
import { Commission } from './view-commission.js';
import { Compare } from './view-compare.js';
import { Device } from './view-device.js';
import { Network } from './view-network.js';
import { Settings } from './view-settings.js';
import { Simulate } from './view-simulate.js';
import { Site } from './view-site.js';
import { Watch } from './view-watch.js';

const THEME = 'bacnet-ui-theme';
const PAGES = {
  site: Site, device: Device, watch: Watch, alarms: Alarms, checks: Checks, compare: Compare, commission: Commission, network: Network,
  simulate: Simulate, changes: Changes, settings: Settings, activity: Activity
};

function health() {
  const entry = store.objects[store.route.device] || {};
  return entry.busy && !entry.time ? state('busy', 'asked') : entry.error ? state('error', 'no answer') : entry.time ? state('ok', 'answers') : null;
}

const item = (v) => h(C.VListItem, {
  key: v, id: 'nav-' + v, title: VIEWS[v].title, subtitle: v === 'device' ? title(store.route.device) : undefined, prependIcon: icons[VIEWS[v].icon],
  active: store.route.view === v, color: 'primary', onClick: () => openView(v)
});

const App = {
  setup() {
    const theme = Vuetify.useTheme();
    const toggle = () => {
      const next = theme.global.current.value.dark ? 'light' : 'dark';
      theme.change(next);
      remember(THEME, next);
    };
    Vue.watchEffect(() => {
      const r = store.route;
      document.title = (r.view === 'device' ? title(r.device) : VIEWS[r.view].title) + ' · ' + brand.tool + ' · ' + brand.vendor;
    });
    return () => h(C.VApp, null, () => !store.info ? h('div', { class: 'first' }, [
      h('p', { class: 'wordmark' }, [h('strong', null, brand.vendor), ' ' + brand.tool]), h('p', { role: 'status' }, store.failure ? show(store.failure) : 'Starting…')
    ]) : [
      h(C.VAppBar, { flat: true, border: 'b', height: 48 }, () => [
        h('span', { class: 'brand' }, [h('strong', null, brand.vendor), ' ' + brand.tool]),
        store.route.device ? h('button', { class: 'current', id: 'current', type: 'button', title: 'Open the device', onClick: () => openView('device') }, [h('span', { class: 'name' }, title(store.route.device)), health()])
          : h('button', { class: 'current none', id: 'current', type: 'button', onClick: () => { store.palette = true; } }, 'No device open'),
        h(C.VSpacer),
        h('span', { class: ['lock', { on: store.info.readOnly }], id: 'lock', title: store.info.readOnly ? show(store.info.readOnly) : 'The page shows each change and waits for your answer before it sends it.' }, [icon(store.info.readOnly ? 'lockOutline' : 'pencilOutline', { size: 'x-small' }), store.info.readOnly ? 'read-only' : 'changes ask first']),
        h(C.VBtn, { id: 'activity', size: 'small', variant: store.route.view === 'activity' ? 'tonal' : 'text', prependIcon: icons.progressClock, onClick: () => go('activity') }, () => ['Activity', running().length ? h('span', { class: 'badge', 'aria-label': running().length + ' running' }, String(running().length)) : null]),
        h(C.VBtn, { id: 'search', size: 'small', variant: 'text', prependIcon: icons.magnify, title: 'Search (Ctrl+K)', onClick: () => { store.palette = true; } }, () => 'Search'),
        iconButton('helpCircleOutline', 'Help (?)', () => toggleHelp(), { id: 'help-button', 'aria-pressed': String(store.help), active: store.help }),
        iconButton('themeLightDark', 'Change between light and dark', toggle, { id: 'theme' })
      ]),
      h(C.VNavigationDrawer, { permanent: true, width: 208 }, {
        default: () => h(C.VList, { density: 'compact', nav: true, 'aria-label': 'Views' }, () => SECTIONS.flatMap(([name, views]) => [
          h(C.VListSubheader, { key: name }, () => name), ...views.filter((v) => v !== 'device' || store.route.device).map(item)
        ])),
        append: () => h('div', { class: 'rail-foot' }, [h('p', null, brand.vendor + ' ' + brand.tool + ' ' + store.info.version), h('p', null, brand.licence)])
      }),
      h(C.VMain, null, () => h('div', { class: store.help ? 'frame helped' : 'frame' }, [
        h('div', { class: 'content' }, [
          store.connected ? null : h(C.VAlert, { type: 'error', density: 'compact', class: 'mb-3' }, () => 'No connection to the program. Look at its terminal: it can have stopped. The page tries again.'),
          h(PAGES[store.route.view], { key: store.route.view }),
          h('p', { class: 'print-foot' }, brand.vendor + ' ' + brand.tool + ' ' + store.info.version + ' · ' + brand.licence + ' · ' + new Date().toLocaleDateString('sv'))
        ]),
        store.help ? h(HelpPanel) : null
      ])),
      h(Confirm), h(Palette),
      h(C.VSnackbar, { modelValue: Boolean(store.notice), 'onUpdate:modelValue': () => { store.notice = null; }, timeout: store.notice && store.notice.error ? -1 : 4000, location: 'bottom', key: store.notice ? store.notice.key : 0 }, {
        default: () => h('span', { id: 'notice', role: store.notice && store.notice.error ? 'alert' : 'status' }, store.notice ? show(store.notice.text) : ''),
        actions: () => button('Close', () => { store.notice = null; }, { variant: 'text' })
      })
    ]);
  }
};

const typing = (at) => at instanceof HTMLInputElement || at instanceof HTMLTextAreaElement || at instanceof HTMLSelectElement || (at && at.isContentEditable);

document.addEventListener('keydown', (e) => {
  const at = e.target;
  const quiet = !store.plan && !store.ask;
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k' && quiet && store.info) {
    e.preventDefault();
    store.palette = !store.palette;
    return;
  }
  if (typing(at) || !quiet || store.palette || e.ctrlKey || e.metaKey || e.altKey) {
    return;
  }
  if (e.key === '/') {
    const f = document.getElementById('filter');
    if (f) {
      e.preventDefault();
      f.focus();
    }
  } else if (e.key === '?') {
    e.preventDefault();
    toggleHelp();
  } else if (e.key === 'Escape' && store.route.view === 'device' && store.route.object && !document.querySelector('.v-overlay--active')) {
    go('device', store.route.device, store.route.tab);
  }
});

window.addEventListener('beforeunload', (e) => {
  if (running().length) {
    e.preventDefault();
  }
});

function chosen() {
  try {
    const t = localStorage.getItem(THEME);
    if (t === 'light' || t === 'dark') {
      return t;
    }
  } catch (e) {
    // No storage: the theme of the system.
  }
  return matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

const Svg = (p) => h(p.tag, null, [h('svg', { class: 'v-icon__svg', viewBox: '0 0 24 24', role: 'img', 'aria-hidden': 'true' }, [h('path', { d: p.icon })])]);
Svg.props = ['icon', 'tag'];

const ALIASES = {
  collapse: 'chevronUp', expand: 'chevronDown', complete: 'checkCircle', cancel: 'close', close: 'close', delete: 'close', clear: 'close', success: 'checkCircle',
  info: 'informationOutline', warning: 'alert', error: 'alertCircle', prev: 'chevronLeft', next: 'chevronRight', checkboxOn: 'checkboxMarked',
  checkboxOff: 'checkboxBlankOutline', checkboxIndeterminate: 'minusBox', radioOn: 'radioboxMarked', radioOff: 'radioboxBlank', sortAsc: 'arrowUp', sortDesc: 'arrowDown',
  menu: 'menuDown', subgroup: 'menuDown', dropdown: 'menuDown', plus: 'plus', treeviewCollapse: 'chevronDown', treeviewExpand: 'chevronRight'
};

const app = Vue.createApp(App);
app.use(Vuetify.createVuetify({
  icons: { defaultSet: 'svg', aliases: Object.fromEntries(Object.entries(ALIASES).map(([k, v]) => [k, icons[v]])), sets: { svg: { component: Svg } } },
  theme: { cspNonce: document.querySelector('meta[name=style-nonce]').content, defaultTheme: chosen(), themes: themes }
}));
app.mount('#app');
connect();
