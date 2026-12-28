// The settings of this session and of this computer: profiles, agents, the terminal, and what this program is.

import * as api from './api.js';
import { message, plain, show } from './format.js';
import { C, button, copyLine, empty, facts, failed, h, loading, page, pane, primary, table } from './parts.js';
import { notify, store } from './store.js';
import { Task } from './task.js';
import { About } from './view-about.js';

const line = { density: 'compact', variant: 'outlined', hideDetails: true };

const Session = {
  setup() {
    const s = Vue.reactive({ ...store.info.settings });
    const save = async () => {
      const r = await api.settings({
        timeout: s.timeout ? String(s.timeout).trim() : null, retries: s.retries === null || s.retries === '' || s.retries === undefined ? null : Number(s.retries),
        refresh: Boolean(s.refresh), anomalyReports: Boolean(s.anomalyReports), verbose: Boolean(s.verbose)
      });
      if (r.error) {
        notify(message(r.error), true);
        return;
      }
      await api.refresh();
      notify('The next tasks use these settings.');
    };
    const flag = (name, label, hint) => h('div', { class: 'field wide' }, [h(C.VCheckbox, { id: 'set-' + name, modelValue: Boolean(s[name]), 'onUpdate:modelValue': (v) => { s[name] = v; }, label: label, density: 'compact', hideDetails: true }),
      h('p', { class: 'hint' }, hint)]);
    return () => h('div', null, [
      pane('How the page asks', 'These settings are for this run of the program only. A slow network needs a longer wait.', [
        h('form', { id: 'settings', onSubmit: (e) => { e.preventDefault(); save(); } }, [
          h('div', { class: 'fields' }, [
            h('div', { class: 'field' }, [h(C.VCombobox, { ...line, id: 'set-timeout', label: 'Wait for an answer', items: ['500ms', '1s', '3s', '10s'], placeholder: 'as the site profile, else 3s', modelValue: s.timeout || '', 'onUpdate:modelValue': (v) => { s.timeout = v; } }),
              h('p', { class: 'hint' }, 'From 100ms to 60s. A device behind a slow link needs more.')]),
            h('div', { class: 'field' }, [h(C.VTextField, { ...line, id: 'set-retries', label: 'Ask again', type: 'number', min: 0, max: 10, modelValue: s.retries === null || s.retries === undefined ? '' : s.retries, 'onUpdate:modelValue': (v) => { s.retries = v; } }),
              h('p', { class: 'hint' }, 'How many more times after no answer, 0 to 10.')]),
            flag('refresh', 'Always ask the network', 'Without it, the page uses what it learned about a device for some minutes.'),
            flag('anomalyReports', 'Report each answer that is against the protocol', 'The report is in the notes of the task. You can send it to the makers of this program.'),
            flag('verbose', 'Write each request in the notes of the task', 'To see what goes on the network.')]),
          h('div', { class: 'actions line' }, [primary('Use these settings', null, { type: 'submit', id: 'set-save' })])])]),
      pane('Fixed at the start of the program', 'To change these, stop the program and start it again with other options or another site profile.', [
        facts([['Site profile', store.info.site || 'none'], ['Address of this computer', store.info.client || 'not chosen'], ['Options of the start', store.info.options.join(' ') || 'none'],
          ['Changes', store.info.readOnly ? 'refused: ' + store.info.readOnly : 'each one asks for your confirmation'],
          ['Configurations to publish', store.info.configurations.join(', ') || 'none'], ['Files that stay', store.info.keptDirectory]])]),
      (store.info.kept || []).length ? pane('Files that the page kept', null, [table('', ['Kind', 'Name', 'Files'], store.info.kept.map((k) => [k.area, k.name, (k.files || []).join(', ')]))]) : null
    ]);
  }
};

const NETWORK = {
  name: { label: 'Name of the site', hint: 'Letters, digits, dots and dashes, such as plant-a.' },
  bind: { label: 'Address of this computer', hint: 'The IP address of the network interface on the BACnet network, such as 192.0.2.10.' },
  port: { label: 'UDP port', hint: 'Empty: 47808.' }, broadcast: { label: 'Broadcast address', hint: 'Of that network interface, such as 192.0.2.255. Empty: found from the address.' },
  bbmd: { label: 'Register at this BBMD', hint: 'For a computer that is not on the network of the devices.', term: 'foreign' }, ttl: { label: 'Register again every this many seconds' },
  timeout: { label: 'Wait for an answer', presets: ['1s', '3s', '10s'], hint: 'Empty: 3s.' }, retries: { label: 'Ask again', hint: 'How many more times after no answer.' },
  readOnly: { label: 'Refuse every change on this site' }, defaultPriority: { label: 'Priority of the writes', pick: 'priority', hint: 'Used when a write gives none.' }, force: { label: 'Replace a profile that has this name' }
};

const Profiles = {
  setup() {
    const data = Vue.shallowRef(null);
    const error = Vue.ref(null);
    const asks = Vue.ref(null);
    const open = Vue.ref(null);
    const load = async () => {
      const r = await api.run('site-list', {});
      data.value = r.result;
      error.value = r.result ? null : r.error;
    };
    const act = async (operation, name) => {
      asks.value = null;
      const r = await api.run(operation, { name: name });
      notify(r.code === 0 ? (operation === 'site-use' ? 'The next start of the program uses this site.' : 'The profile is removed.') : message(r.error), r.code !== 0);
      await load();
    };
    const name = (s) => typeof s === 'string' ? s : s.name || s.site;
    load();
    return () => h('div', null, [
      pane('Site profiles', 'A profile holds the network settings of one site. This page keeps the site of its start.', [
        error.value ? failed('The profiles cannot be read', error.value, load) : !data.value ? loading('Reading the profiles.')
          : !data.value.sites.length ? empty('No profile yet', 'With a profile, the program needs no network options at its start. Add one below.')
            : table('', ['Name', '', ''], data.value.sites.map((s) => [h('strong', null, show(name(s))), name(s) === data.value.default ? 'used when no site is named' : name(s) === store.info.site ? 'the site of this page' : '',
              h('span', { class: 'actions' }, asks.value === name(s) ? ['Remove the profile?', button('Remove', () => act('site-remove', name(s)), { color: 'error' }), button('Keep', () => { asks.value = null; })]
                : [button('Show', () => { open.value = name(s); }), name(s) === data.value.default ? null : button('Use by default', () => act('site-use', name(s))), button('Remove…', () => { asks.value = name(s); })])]))
      ], { actions: [button('Read again', load)] }),
      open.value ? pane(show(open.value), null, [h(Task, { key: open.value, name: 'site-show', preset: { name: open.value }, auto: true, quiet: true, submit: 'Read again' })]) : null,
      pane('Add a profile', 'Give the network settings of the site. The page then lists it above.', [
        h(Task, { name: 'site-add', preset: {}, first: ['name', 'bind', 'broadcast', 'readOnly'], submit: 'Add the profile', onEnded: load, meta: NETWORK }),
        h('p', { class: 'muted' }, 'A profile of a Secure Connect network names certificate files of this computer. Make it in a terminal:'), copyLine('bacnet site add NAME --sc-profile FILE')])
    ]);
  }
};

const SKILL = {
  skills: { label: 'Skills', hint: 'Their names, one on each line. Empty: all.' }, agent: { label: 'Agent', titles: { auto: 'The agents found', claude: 'Claude', generic: 'Other agents' }, hint: 'Empty: the agents found in the project or the home directory.' },
  scope: { label: 'Where', titles: { project: 'The project of the working directory', user: 'The home directory' }, hint: 'Empty: the project.' },
  force: { label: 'Also replace the files that you changed' }
};

const Agents = {
  setup() {
    const site = store.info.site ? '--site ' + store.info.site + ' ' : '';
    const writes = Vue.ref(false);
    const confirmed = Vue.ref(true);
    const skills = Vue.shallowRef(null);
    const shown = Vue.ref(null);
    const load = async () => {
      const r = await api.run('skills-list', {});
      skills.value = r.result;
    };
    load();
    return () => {
      const mcp = site + 'mcp' + (writes.value ? ' --allow-write' + (confirmed.value ? ' --validate-each-write' : '') : '');
      return h('div', null, [
        pane('Let an AI agent use the devices', 'An agent starts this program by itself and uses its tools. This page does not start it.', [
          store.info.site ? null : h('p', { class: 'muted' }, 'Make a site profile first, so that the agent needs no network settings.'),
          h(C.VCheckbox, { id: 'agent-writes', modelValue: writes.value, 'onUpdate:modelValue': (v) => { writes.value = v; }, label: 'The agent may write', density: 'compact', hideDetails: true }),
          h('p', { class: 'hint' }, 'Only to the objects and at the priorities that the site profile names for agents. Without this, every tool reads only.'),
          writes.value ? h(C.VCheckbox, { id: 'agent-confirm', modelValue: confirmed.value, 'onUpdate:modelValue': (v) => { confirmed.value = v; }, label: 'A person confirms each write in the application of the agent', density: 'compact', hideDetails: true }) : null,
          h('h3', null, 'The command that the agent starts'), copyLine('bacnet ' + mcp),
          h('h3', null, 'For Claude Code'), copyLine('claude mcp add --scope project bacnet -- bacnet ' + mcp),
          h('h3', null, 'For most other agents'), h('pre', { class: 'log' }, JSON.stringify({ mcpServers: { bacnet: { type: 'stdio', command: 'bacnet', args: mcp.split(' ') } } }, null, 2))]),
        pane('Skills', 'A skill teaches an agent how to do one kind of work with this program. Installing writes files in the skills directory of the agent.', [
          !skills.value ? loading('Reading the skills.') : table('', ['Skill', 'What it teaches', ''], (skills.value.skills || []).map((s) => [h('strong', { class: 'mono' }, show(s.name)), h('span', { class: 'text' }, show(String(s.description).split('. ')[0] + '.')),
            button('Read', () => { shown.value = s.name; }, { size: 'x-small' })])),
          shown.value ? h(Task, { key: shown.value, name: 'skills-show', preset: { skill: shown.value }, auto: true, quiet: true, submit: 'Read again', meta: { file: { label: 'Another file of the skill', hint: 'Such as references/objects.md. Empty: the main file.' } } }) : null,
          h('details', { class: 'edit', open: true }, [h('summary', null, 'Install'), h(Task, { name: 'skills-install', preset: {}, first: ['agent', 'scope'], submit: 'Review the files…', title: 'Install these skills?', onEnded: load, meta: SKILL })]),
          h('details', { class: 'edit' }, [h('summary', null, 'Update to this version'), h(Task, { name: 'skills-update', preset: {}, first: ['agent', 'scope'], submit: 'Review the files…', title: 'Update these skills?', onEnded: load, meta: SKILL })]),
          h('details', { class: 'edit' }, [h('summary', null, 'Remove'), h(Task, { name: 'skills-remove', preset: {}, first: ['agent', 'scope'], submit: 'Review the files…', title: 'Remove these skills?', onEnded: load, meta: SKILL })]),
          skills.value && (skills.value.installed || skills.value.agents) ? h('details', { class: 'edit' }, [h('summary', null, 'Where the skills are now'), h(Task, { name: 'skills-list', preset: {}, auto: true, quiet: true, submit: 'Read again' })]) : null
        ])
      ]);
    };
  }
};

const Shell = {
  setup() {
    const part = Vue.ref('commands');
    const text = Vue.shallowRef(null);
    const error = Vue.ref(null);
    const filter = Vue.ref('');
    const load = async () => {
      text.value = null;
      const job = await api.start('describe', { page: part.value });
      if (job.error) {
        error.value = job.error;
        return;
      }
      await api.end(job.id);
      const r = await api.output(job.id);
      error.value = r.error || null;
      text.value = r.text || null;
    };
    load();
    return () => {
      const parts = (text.value || '').split(/^## /m).slice(1).map((p) => [p.slice(0, p.indexOf('\n')).replace(/`/g, ''), p.slice(p.indexOf('\n') + 1).trim()]);
      const f = filter.value.trim().toLowerCase();
      const hits = f ? parts.filter((p) => (p[0] + p[1]).toLowerCase().includes(f)) : parts;
      return h('div', null, [
        pane('The same work in a terminal', 'Each result of this page has a line "Command line": the same task as a command, to copy into a script.', [
          h('p', { class: 'muted' }, 'To make the shell complete the commands, the site names and the devices, add its script to the start file of the shell.'),
          h(Task, { name: 'completion', preset: {}, first: ['shell'], submit: 'Write the script', quiet: true, meta: { shell: { label: 'Shell', titles: { bash: 'bash', zsh: 'zsh', fish: 'fish', powershell: 'PowerShell' }, hint: '' } } })]),
        pane('Reference of the commands', 'What each command of this version does, its limits and its short names.', [
          h('div', { class: 'toolbar' }, [
            h(C.VSelect, { ...line, modelValue: part.value, 'onUpdate:modelValue': (v) => { part.value = v; load(); }, items: [{ title: 'Commands', value: 'commands' }, { title: 'Limits', value: 'limits' }, { title: 'Short names', value: 'names' }], label: 'Part', class: 'short' }),
            h(C.VTextField, { ...line, id: 'filter', class: 'medium', label: 'Search ( / )', modelValue: filter.value, 'onUpdate:modelValue': (v) => { filter.value = v || ''; }, clearable: true })]),
          error.value ? failed('The reference cannot be read', error.value, load) : !text.value ? loading('Reading the reference.')
            : h('div', null, hits.length ? hits.slice(0, 200).map((p) => h('details', { key: p[0], class: 'edit', open: hits.length === 1 }, [h('summary', null, plain(p[0])), h('pre', { class: 'log' }, p[1])])) : [empty('No match', 'No part of the reference has this text.')])])
      ]);
    };
  }
};

const TABS = { session: Session, profiles: Profiles, agents: Agents, shell: Shell, about: About };

export const Settings = {
  setup() {
    return () => page('settings', 'How this page works on this computer.', h(TABS[store.route.tab] || Session, { key: store.route.tab }));
  }
};
