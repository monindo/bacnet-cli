// A line of values over time, drawn from the records of a log or of a watch.

import { show } from './format.js';
import { h } from './parts.js';

export function chart(records, name) {
  const points = [];
  for (const r of records) {
    const v = r.value && typeof r.value === 'object' ? r.value.value : r.value;
    const t = Date.parse(r.time);
    if (typeof v === 'number' && Number.isFinite(v) && Number.isFinite(t)) {
      points.push([t, v]);
    }
  }
  if (points.length < 2) {
    return h('p', { class: 'muted' }, 'No line: fewer than two numbers.');
  }
  let lo = Infinity;
  let hi = -Infinity;
  for (const p of points) {
    lo = Math.min(lo, p[1]);
    hi = Math.max(hi, p[1]);
  }
  const same = hi === lo;
  const t0 = points[0][0];
  const span = points[points.length - 1][0] - t0 || 1;
  const x = (t) => 44 + (t - t0) / span * 546;
  const y = (v) => same ? 90 : 165 - (v - lo) / (hi - lo) * 150;
  const clock = (t) => new Date(t).toLocaleTimeString();
  return h('svg', { class: 'chart', viewBox: '0 0 600 196', role: 'img', 'aria-label': 'Values of ' + show(name) + ' over time, from ' + lo + ' to ' + hi }, [
    h('path', { class: 'axis', d: 'M44 15V165H590' }), h('text', { x: 38, y: 20 }, hi.toPrecision(4)), same ? null : h('text', { x: 38, y: 165 }, lo.toPrecision(4)),
    h('text', { class: 'start', x: 44, y: 182 }, clock(t0)), h('text', { x: 590, y: 182 }, clock(t0 + span)),
    h('polyline', { points: points.map((p) => x(p[0]).toFixed(1) + ',' + y(p[1]).toFixed(1)).join(' ') })
  ]);
}

// The last values as a small line, for a row of a table.
export function spark(values) {
  const list = values.filter((v) => typeof v === 'number' && Number.isFinite(v)).slice(-60);
  if (list.length < 2) {
    return h('span', { class: 'muted' }, '');
  }
  const lo = Math.min(...list);
  const hi = Math.max(...list);
  const y = (v) => hi === lo ? 9 : 16 - (v - lo) / (hi - lo) * 14;
  return h('svg', { class: 'spark', viewBox: '0 0 120 18', role: 'img', 'aria-label': 'The last ' + list.length + ' values, from ' + lo + ' to ' + hi }, [
    h('polyline', { points: list.map((v, i) => (i / (list.length - 1) * 118 + 1).toFixed(1) + ',' + y(v).toFixed(1)).join(' ') })]);
}
