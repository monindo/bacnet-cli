// Devices and services that this computer runs for tests. Each one stops when you stop it or close the program.

import { copyLine, h, page, pane, worded } from './parts.js';
import { store } from './store.js';
import { Task } from './task.js';

const NETWORK = {
  bind: { label: 'Address of this computer', hint: 'The IP address of the network interface where the devices answer, such as 192.0.2.10. 127.0.0.1 is for this computer only.' },
  port: { label: 'UDP port', hint: 'A port that is free. Not the one of this page: use 47809 when the page uses 47808.' },
  broadcast: { label: 'Broadcast address', hint: 'Of the same network interface. Empty: found from the address.' },
  duration: { label: 'Stop after', hint: 'Empty: until you stop it.' }
};
const PERMIT = 'The addresses that may do it, one on each line. Empty: nobody.';

const TABS = {
  devices: () => pane('Simulate devices', 'Run the devices of an EDE set or of a snapshot on the network, for tests. They take real requests; they control nothing.', [
    h(Task, { name: 'sim', preset: {}, first: ['bind', 'port', 'ede', 'prefix', 'from', 'device'], submit: 'Start', defaults: { bind: '127.0.0.1', port: 47809 }, meta: {
      ...NETWORK, ede: { label: 'EDE set', hint: 'The four files of one set. Not with a snapshot.', match: /\.csv$/i }, prefix: { label: 'Name of the set', hint: 'The first part of the file names: Site for Site_EDE.csv.' },
      from: { label: 'Or a snapshot', hint: 'A snapshot of this page, or a file. Not with an EDE set.', match: /\.json$/i },
      generator: { label: 'Make the analog inputs move', hint: 'Empty: the values stay as the set gives them.', titles: { ramp: 'A ramp', walk: 'A random walk', sine: 'A sine', square: 'A square wave' } },
      replay: { label: 'Or play the values of a file', hint: 'A trend log saved as CSV.' }, period: { label: 'A new value every', presets: ['1s', '5s', '30s', '1m'], hint: 'Empty: 5 s.' }, seed: { label: 'Start of the random walk' },
      device: { label: 'Device of the set', pick: null, hint: 'Its number in the set. Needed when the set has several devices and no gateway.' },
      gateway: { label: 'Put every device behind a gateway with this number', hint: 'Without it, one device of the set runs.' }, network: { label: 'Network number of the gateway', hint: 'With a gateway: 1 to 65534.', term: null }, virtualNetwork: { label: 'Network number of the devices', hint: 'With a gateway: 1 to 65534.' },
      gatewayName: { label: 'Name of the gateway' }, name: { label: 'Name of the device' }, vendorId: { label: 'Vendor number of the devices', hint: 'Empty: 999.' },
      maxDevices: { label: 'Most devices of the set' }, maxObjects: { label: 'Most objects of one device' },
      allowWrite: { label: 'Who may write', hint: PERMIT, example: '192.0.2.10' }, allowAck: { label: 'Who may acknowledge alarms', hint: PERMIT }, allowRecipients: { label: 'Who may change the recipients of alarms', hint: PERMIT },
      notify: { label: 'Send the alarms to', hint: 'A recipient on each line: an address, or device:1001.' },
      keepRecipients: { label: 'Also send the alarms to the recipients of the snapshot', hint: 'They can be the real supervisors of the site: only on a separate network.' },
      acceptEvents: { label: 'Take the alarms of other devices in the logs' } } })]),
  serve: () => h('div', null, [
    pane('Check a configuration', 'Read a configuration file and say what is wrong in it. Starts nothing.', [
      h(Task, { name: 'serve-check', preset: {}, first: ['configuration'], submit: 'Check', meta: { configuration: { label: 'Configuration', hint: 'A file that was named at the start of the program.' } } })]),
    pane('Publish values as a device', 'Run the devices of a configuration file: their values come from programs, files or addresses that the file names.', [
      h(Task, { name: 'serve', preset: {}, first: ['configuration', 'bind', 'port'], submit: 'Start', meta: {
        ...NETWORK, configuration: { label: 'Configuration', hint: 'A file that was named at the start of the program.' }, bind: { ...NETWORK.bind, hint: 'Empty: the one of the file.' }, port: { ...NETWORK.port, hint: 'Empty: the one of the file.' },
        watchConfig: { label: 'Read the file again when it changes' }, metrics: { label: 'Give the counters at this address', hint: 'An address and a port of this computer, such as 127.0.0.1:9100. It has no password: use a local address.' },
        metricsAllowFrom: { label: 'Who may read the counters', hint: 'Addresses, one on each line. Needed when the address above is not local.' } } }),
      store.info.configurations.length ? null : h('div', null, [h('p', { class: 'muted' }, 'No configuration is known. The page reads no path of this computer: name the files when you start the program.'), copyLine('bacnet ui --serve-config FILE')])])
  ]),
  bbmd: () => pane([worded('Run a BBMD', 'bbmd')], 'Forward broadcasts between this network and other ones, for a test network. Nobody can change its tables from the network.', [
    h(Task, { name: 'bbmd-run', preset: {}, first: ['bind', 'port', 'peer'], submit: 'Start', meta: {
      ...NETWORK, peer: { label: 'The other BBMDs', hint: 'The address of each one, one on each line.', example: '192.0.2.1' },
      foreignDevices: { label: 'Most foreign devices', hint: '0 accepts none. Empty: 16.', term: 'foreign' }, allowForeign: { label: 'Accept foreign devices only from', hint: 'Addresses or networks, such as 192.0.2.0/24. Empty: from anybody.' },
      maxBroadcasts: { label: 'Most broadcasts forwarded each second', hint: 'Empty: 100.' } } })]),
  sc: () => h('div', null, [
    pane('Make test certificates', 'Make a certificate authority and a certificate for each node of a test network. Never use them on a site.', [
      h(Task, { name: 'sc-cert', preset: {}, first: ['set', 'names', 'days'], submit: 'Make the certificates', meta: {
        set: { label: 'Keep them under this name', hint: 'A name for this set of files, such as test-network.' },
        names: { label: 'Nodes', hint: 'One on each line: the name, then = and its addresses or host names.', example: 'hub=192.0.2.10' }, days: { label: 'Valid for this many days', hint: '1 to 825. Empty: 30.' },
        caName: { label: 'Name of the authority' } } })]),
    pane([worded('Run a hub', 'hub')], 'Run the hub of a BACnet Secure Connect test network. The nodes connect to it with their certificates.', [
      h(Task, { name: 'sc-hub', preset: {}, first: ['certificate', 'key', 'ca', 'listen'], submit: 'Start', defaults: { listen: '127.0.0.1:4443' }, meta: {
        certificate: { label: 'Certificate of the hub', match: /\.pem$/i, hint: 'From the certificates above, or a file.' }, key: { label: 'Private key of the hub', match: /\.pem$/i, hint: 'The key that goes with the certificate.' },
        ca: { label: 'Authorities of the nodes', match: /\.pem$/i, hint: 'The certificates that sign the certificates of the nodes.' },
        device: { label: 'Device number of the hub', pick: null, hint: 'Empty: 4194302.' },
        listen: { label: 'Address and port of the hub', hint: 'Such as 192.0.2.10:4443. 127.0.0.1 is for this computer only.' }, name: { label: 'Device name of the hub' }, maxConnections: { label: 'Most nodes at one time', hint: 'Empty: 100.' },
        duration: NETWORK.duration } })])
  ])
};

export const Simulate = {
  setup() {
    return () => page('simulate', 'Test devices and services that run on this computer. They stop with the program.', (TABS[store.route.tab] || TABS.devices)());
  }
};
