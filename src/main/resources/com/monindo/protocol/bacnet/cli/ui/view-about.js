// What this program is, its version, and the other software in the page.

import * as api from './api.js';
import { brand } from './brand.js';
import { facts, h, pane, table } from './parts.js';
import { store } from './store.js';

export const About = {
  setup() {
    const more = Vue.shallowRef([]);
    api.run('version').then((r) => {
      if (r.result) {
        more.value = [...Object.entries(r.result.libraries || {}), ['Runs with', r.result.runtime]];
      }
    });
    return () => h('div', { class: 'about' }, [
      pane([h('span', { class: 'wordmark' }, [h('strong', null, brand.vendor), ' ' + brand.tool])], 'A workbench for ' + brand.protocol + ' devices: find, read, command and check them.', [
        facts([['Version', store.info.version], ...more.value, ['Web', brand.web], ['Licence', brand.licence]])]),
      pane('Other software in this page', null, [table('', ['Name', 'Version', 'Licence'], [
        ['Vue', '3.5.48', 'MIT'], ['Vuetify', '4.4.2', 'MIT'], ['Material Design Icons', '7.4.47', 'Apache-2.0']])]),
      h('p', { class: 'muted' }, brand.copyright + '. The licence texts are in META-INF of the jar.'), h('p', { class: 'muted' }, brand.notice)
    ]);
  }
};
