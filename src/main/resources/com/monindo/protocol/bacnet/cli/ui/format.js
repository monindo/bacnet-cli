// Values of the command as text. Text of a device is data: show() makes hidden characters visible.

const HIDDEN = /[\u0000-\u001f\u007f-\u009f\u00ad\u061c\u200b-\u200f\u2028-\u202e\u2060-\u206f\ufeff\ufff9-\ufffb]/g;

// Control, zero-width and direction marks change how a name reads: they become codes such as <U+202E>.
export function show(text) {
  return text === null || text === undefined ? ''
    : String(text).replace(HIDDEN, (c) => '\u27e8U+' + c.charCodeAt(0).toString(16).toUpperCase().padStart(4, '0') + '\u27e9');
}

const two = (n) => n === null || n === undefined ? '*' : String(n).padStart(2, '0');

// A time of the protocol; a part that the device leaves open is a star.
export const clock = (t) => two(t.hour) + ':' + two(t.minute) + (t.second ? ':' + two(t.second) : '');
export const date = (d) => (d.year === null || d.year === undefined ? '*' : d.year) + '-' + two(d.month) + '-' + two(d.day);

// An instant that the command writes: to the second.
export function instant(t) {
  const m = /^(\d{4}-\d\d-\d\d)T(\d\d:\d\d:\d\d)[.\d]*(Z?)$/.exec(String(t));
  return m ? m[1] + ' ' + m[2] + (m[3] ? ' UTC' : '') : show(t);
}

// The JSON form of a value: {type, value}.
export function plain(v) {
  if (v === null || v === undefined) {
    return '';
  }
  if (typeof v !== 'object') {
    return show(v);
  }
  if (Array.isArray(v)) {
    return '[' + v.slice(0, 20).map(plain).join(', ') + (v.length > 20 ? ', … ' + (v.length - 20) + ' more' : '') + ']';
  }
  if (v.type === 'null') {
    return 'null';
  }
  if ('hour' in v && 'minute' in v) {
    return clock(v);
  }
  if ('year' in v && 'month' in v && 'day' in v) {
    return date(v);
  }
  if ('type' in v && 'value' in v) {
    return plain(v.value);
  }
  if ('type' in v && 'instance' in v) {
    return show(v.type + ',' + v.instance);
  }
  const text = JSON.stringify(v);
  return show(text.length > 300 ? text.slice(0, 300) + '…' : text);
}

export function failure(e) {
  return e && typeof e === 'object' && 'class' in e ? show(e.class + ': ' + e.code) : plain(e);
}

const FLAGS = ['in-alarm', 'fault', 'overridden', 'out-of-service'];

export function flags(v) {
  const bits = v && typeof v.value === 'string' ? v.value : '';
  return FLAGS.filter((name, i) => bits[i] === '1');
}

export function address(a) {
  if (!a || typeof a !== 'object') {
    return '';
  }
  const host = a.ip ? (String(a.ip).includes(':') ? '[' + a.ip + ']' : a.ip) + (a.port && a.port !== 47808 ? ':' + a.port : '')
    : a.sc ? 'SC ' + a.sc : a.link ? 'link ' + a.link : '';
  return show(host + (a.network ? ' network ' + a.network + ' MAC ' + a.mac : ''));
}

export function count(n, one, many) {
  return n.toLocaleString('en').replace(/,/g, '\u202f') + ' ' + (n === 1 ? one : many);
}

export function age(time, now) {
  const s = Math.max(0, Math.round((now - time) / 1000));
  return s < 60 ? s + ' s ago' : s < 3600 ? Math.floor(s / 60) + ' min ago' : Math.floor(s / 3600) + ' h ago';
}

// maxObjects, no-cov: words that a person reads.
export function words(name) {
  const s = String(name).replace(/([a-z])([A-Z])/g, '$1 $2').replace(/[-_]/g, ' ').toLowerCase();
  return show(s.charAt(0).toUpperCase() + s.slice(1));
}

// The options of a terminal in the words of the page.
const OPTIONS = {
  bind: 'the address of this computer', port: 'the UDP port', broadcast: 'the broadcast address', bbmd: 'a BBMD', 'read-only': 'the read-only lock', timeout: 'the timeout',
  retries: 'the retries', site: 'the site profile', priority: 'a priority', yes: 'a confirmation', 'allow-write': 'the addresses that may write', 'dry-run': 'a trial'
};

// A text of the command for a person at this page: no option of a terminal, no name of a command.
export function plainly(text) {
  return String(text || '').replace(/,? or run 'bacnet doctor'/g, ', or run the check of this network in Checks').replace(/'bacnet ([a-z -]+)'/g, '$1')
    .replace(/Give --yes to[^.]*\./g, '').replace(/--([a-z][a-z-]*)/g, (m, o) => OPTIONS[o] || '\u201c' + o.replace(/-/g, ' ') + '\u201d').replace(/Ctrl\+C/g, 'Stop');
}

// A message of the command, without the name of the program and the hint for a terminal.
export function message(text) {
  return show(plainly(String(text || '').split('\n').filter((l) => l && !/^Run 'bacnet/.test(l)).join(' ').replace(/^bacnet: /, '')));
}
