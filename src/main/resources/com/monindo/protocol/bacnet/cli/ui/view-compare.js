// Compare the site with itself at another time, or with its documents.

import { h, page, pane, worded } from './parts.js';
import { store } from './store.js';
import { Task } from './task.js';

const SET = { label: 'Files of the set', hint: 'The four files of one set: the points, the state texts, the units and the object types. Upload them, or pick the files of an export.', match: /\.csv$/i };

const TABS = {
  snapshots: () => h('div', null, [
    pane([worded('Take a snapshot', 'snapshot')], 'Read every property of every object of the devices into one file. Reads only; a large device takes minutes.', [
      h(Task, { name: 'snapshot', preset: {}, first: ['devices'], submit: 'Take a snapshot', meta: { maxObjects: { hint: 'A device with more objects fails. Empty: 10000.' } } })]),
    pane('Compare', 'See what was added, removed or changed between two snapshots, or between a snapshot and the devices now. Reads only.', [
      h(Task, { name: 'diff', preset: {}, first: ['before', 'after', 'live'], submit: 'Compare', meta: {
        before: { label: 'First snapshot', hint: 'A snapshot of this page, or a file that you upload.', match: /\.json$/i }, after: { label: 'Second snapshot', hint: 'Not with the box below.', match: /\.json$/i },
        live: { label: 'Compare with the devices now', hint: 'Reads the devices of the first snapshot again.' },
        ignore: { label: 'Properties to leave out', hint: 'Values that always move, one on each line. The date and the time of the device are always left out.', example: 'present-value' } } })])
  ]),
  ede: () => h('div', null, [
    pane([worded('Export the points', 'ede')], 'Read the objects of the devices and write them as an EDE set. Reads only.', [
      h(Task, { name: 'ede-export', preset: {}, first: ['devices', 'prefix'], submit: 'Export', defaults: { prefix: 'Site' }, meta: { maxPoints: { label: 'Most objects of one device', hint: 'A device with more fails. Empty: 10000.' } } })]),
    pane('Check a set', 'Read an EDE set and list each row or column that is wrong or that a simulation does not keep. Works on files only.', [
      h(Task, { name: 'ede-check', preset: {}, first: ['files', 'prefix'], submit: 'Check the set', meta: { files: SET } })]),
    pane('Compare two sets', 'See the points that were added, removed or changed between two EDE sets. Works on files only.', [
      h(Task, { name: 'ede-diff', preset: {}, first: ['before', 'after'], submit: 'Compare', meta: { before: { ...SET, label: 'First set' }, after: { ...SET, label: 'Second set' } } })])
  ])
};

export const Compare = {
  setup() {
    return () => page('compare', 'Keep the state of the site in files, and see what changed.', (TABS[store.route.tab] || TABS.snapshots)());
  }
};
