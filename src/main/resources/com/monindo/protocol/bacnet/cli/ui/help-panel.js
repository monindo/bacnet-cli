// The help panel: it stays open beside the work and follows the view and the tab.

import { KEYS, KINDS, failures, helpOf } from './help.js';
import { VIEWS, tabTitle } from './nav.js';
import { h, iconButton } from './parts.js';
import { store, toggleHelp } from './store.js';

const part = (title, items) => items && items.length ? h('section', { key: title }, [h('h3', null, title), h('ul', null, items)]) : null;

export const HelpPanel = {
  setup() {
    return () => {
      const { view, tab } = store.route;
      const key = tab ? view + '/' + tab : view;
      const help = helpOf(view, tab);
      const fails = failures(key);
      return h('aside', { class: 'help', id: 'help', 'aria-label': 'Help' }, [
        h('div', { class: 'help-head' }, [
          h('div', null, [h('p', { class: 'muted' }, 'Help'), h('h2', null, VIEWS[view].title + (tab ? ' · ' + tabTitle(view, tab) : ''))]),
          iconButton('close', 'Close the help', () => toggleHelp(false), { id: 'help-close' })
        ]),
        !help ? h('p', { class: 'muted' }, 'No help for this view yet.') : h('div', { class: 'help-body' }, [
          part('What you see', (help.see || []).map((t, i) => h('li', { key: i }, t))),
          part('What you can do', (help.can || []).map(([kind, name, t], i) => h('li', { key: i, class: 'can' }, [
            h('p', null, [h('strong', null, name), ' ', h('span', { class: 'kind ' + kind }, KINDS[kind])]), h('p', null, t)]))),
          part('Good to know', (help.know || []).map((t, i) => h('li', { key: i }, t))),
          part('When it fails', fails.map(([what, fix], i) => h('li', { key: i }, [h('strong', null, what + '. '), fix]))),
          part('Keys', KEYS.map(([key, what], i) => h('li', { key: i, class: 'key' }, [h('kbd', null, key), ' ' + what])))
        ]),
        h('p', { class: 'muted help-foot' }, 'An (i) beside a word explains it.')
      ]);
    };
  }
};
