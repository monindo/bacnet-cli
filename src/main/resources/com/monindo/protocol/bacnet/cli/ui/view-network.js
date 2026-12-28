// The parts of the network that carry the messages: the broadcast tables of BBMDs, and the authorization server.

import { run } from './api.js';
import { message, plain, show, words } from './format.js';
import { C, button, commandLine, failed, h, loading, locked, page, pane, primary, state, table, worded } from './parts.js';
import { propose, store } from './store.js';
import { Task } from './task.js';

const tables = Vue.reactive({ bbmd: '', data: null, error: null, busy: false, command: null });
const ENTRIES = { label: 'BBMDs', hint: 'The address of each one, one on each line. A mask after a space when it is not 255.255.255.255.', example: '192.0.2.1', wide: true };

async function read() {
  const bbmd = tables.bbmd.trim();
  if (!bbmd) {
    return;
  }
  tables.busy = true;
  const r = await run('bbmd-show', { bbmd: bbmd });
  tables.busy = false;
  tables.data = r.result;
  tables.error = r.result ? null : r.error;
  tables.command = r.job ? r.job.command : null;
}

const Tables = {
  setup() {
    return () => {
      const d = tables.data;
      const bbmd = d ? String(d.bbmd) : tables.bbmd.trim();
      const edit = !store.info.readOnly;
      const foreign = d ? d.fdt || [] : [];
      const keys = foreign.length ? Object.keys(foreign[0]) : [];
      return h('div', null, [
        pane([worded('Broadcast tables', 'bbmd')], 'Read the tables of a BBMD: the other BBMDs that it forwards to, and the foreign devices that registered. Reads only.', [
          h('form', { class: 'toolbar', onSubmit: (e) => { e.preventDefault(); read(); } }, [
            h(C.VCombobox, { id: 'bbmd', class: 'medium', label: 'Address of the BBMD', modelValue: tables.bbmd, 'onUpdate:modelValue': (v) => { tables.bbmd = String(v || ''); }, placeholder: '192.0.2.1',
              items: store.info.bbmd ? [String(store.info.bbmd)] : [], density: 'compact', variant: 'outlined', hideDetails: true }),
            primary('Read the tables', null, { type: 'submit', id: 'bbmd-read', loading: tables.busy, disabled: !tables.bbmd.trim() })]),
          h('p', { class: 'hint' }, 'With its UDP port when it is not 47808, such as 192.0.2.1:47809.'),
          tables.error && !d ? failed('The BBMD gave no table', tables.error, read) : tables.busy && !d ? loading('Reading the tables.') : null,
          d ? h('div', null, [
            h('h3', null, 'It forwards broadcasts to'),
            d.bdtError ? h('p', null, [state('error', message(d.bdtError))]) : (d.bdt || []).length ? table('', ['BBMD', 'Mask', ''], d.bdt.map((x) => [h('span', { class: 'mono' }, show(x.address)), h('span', { class: 'mono' }, show(x.mask)),
              edit ? button('Remove…', () => propose('bbmd-remove', { bbmd: bbmd, entries: [String(x.address)] }, 'Remove this BBMD from the table?', read), { size: 'x-small' }) : '']))
              : h('p', { class: 'muted' }, 'The table is empty: this BBMD forwards to no other one.'),
            h('h3', null, [worded('Foreign devices that registered', 'foreign')]),
            d.fdtError ? h('p', null, [state('error', message(d.fdtError))]) : foreign.length ? table('', [...keys.map(words), ''], foreign.map((x) => [...keys.map((k) => plain(x[k])),
              edit ? button('Remove…', () => propose('bbmd-unregister', { bbmd: bbmd, foreign: String(x.address) }, 'Remove this foreign device?', read), { size: 'x-small' }) : '']))
              : h('p', { class: 'muted' }, 'No foreign device is registered now.'),
            commandLine(tables.command)
          ]) : null
        ]),
        d && !edit ? h('div', { class: 'pane pad' }, [locked()]) : null,
        d && edit ? pane('Change the table', 'The page reads the table, then writes all of it. A change that somebody else makes in between is lost.', [
          h('details', { class: 'edit', open: true }, [h('summary', null, 'Add BBMDs'),
            h(Task, { key: 'add' + bbmd, name: 'bbmd-add', preset: { bbmd: bbmd }, first: ['entries'], submit: 'Review the change…', title: 'Add these BBMDs to the table?', onEnded: read, meta: { entries: ENTRIES } })]),
          h('details', { class: 'edit' }, [h('summary', null, 'Replace the whole table'),
            h(Task, { key: 'set' + bbmd, name: 'bbmd-set', preset: { bbmd: bbmd }, first: ['entries'], submit: 'Review the change…', title: 'Replace the whole table?', onEnded: read,
              warning: 'Give each BBMD of the network, this one too. A table that is wrong stops the broadcasts between the networks.', meta: { entries: ENTRIES } })])
        ]) : null
      ]);
    };
  }
};

const Authorization = () => pane('Ask for an access token', 'Ask the authorization server of the network for a token, and check that a device can accept it. It changes nothing on the network.', [
  h(Task, { name: 'auth-token', preset: {}, first: ['device', 'client', 'audience', 'verifyFrom'], submit: 'Ask for a token', meta: {
    device: { label: 'Authorization server', hint: 'The device that gives the tokens.' }, client: { label: 'Number of the device that will use the token', hint: '0 to 4194303.' },
    audience: { label: 'Who the token is for', hint: 'The numbers of the devices, one on each line. -1 is every device.', example: '1001' },
    verifyFrom: { label: 'Check with the key that this device trusts', pick: 'device', hint: 'A device that the token is for. This shows that the device can accept the token.' },
    verifyWith: { label: 'Or check with this public key', hint: 'The public key of the authorization server, as a file.' },
    scopeBit: { label: 'Standard scopes', hint: 'Their bit numbers, 0 to 23, one on each line. Empty: none.' }, extendedScope: { label: 'Scopes of a vendor', hint: 'One on each line.' } } })]);

export const Network = {
  setup() {
    return () => page('network', 'The parts that carry the messages between the networks of a site.', store.route.tab === 'authorization' ? Authorization() : h(Tables));
  }
};
