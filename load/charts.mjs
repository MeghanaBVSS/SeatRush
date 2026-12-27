// Draws docs/performance/results.svg from the committed result files: node load/charts.mjs
import { readFileSync, writeFileSync } from 'node:fs';

const dir = new URL('../docs/performance/', import.meta.url);
const stages = [100, 500, 1000, 2500, 5000, 10000];
const runs = stages.map((n) => JSON.parse(readFileSync(new URL(`result-${n}.json`, dir), 'utf8')));
const value = (run, metric, key) => run.k6[metric]?.values[key] ?? 0;
const number = (n) => Math.round(n).toLocaleString('en-US');
const time = (ms) => (ms >= 1000 ? `${(ms / 1000).toFixed(1)} s` : `${ms.toFixed(ms < 10 ? 1 : 0)} ms`);

const panels = [
  { title: 'Seats sold', note: 'of 100, none twice', values: runs.map((r) => value(r, 'tickets_sold', 'count')), label: number },
  { title: 'Requests per second', note: 'average over the run', values: runs.map((r) => value(r, 'http_reqs', 'rate')), label: number },
  { title: 'Latency, 95th percentile', note: 'logarithmic scale', values: runs.map((r) => value(r, 'http_req_duration', 'p(95)')), label: time, log: true },
  { title: 'Told to retry', note: 'share of requests, server full', values: runs.map((r) => (100 * value(r, 'asked_to_retry', 'count')) / value(r, 'http_reqs', 'count')), label: (v) => `${v.toFixed(0)}%` },
];

const W = 1200, H = 720, PAD = 48, GAP = 56, HEAD = 104;
const width = (W - 2 * PAD - GAP) / 2, height = (H - HEAD - PAD - GAP) / 2;
const plot = height - 92; // room for the title above and the labels below
const slot = width / stages.length, bar = 44;

const panel = ({ title, note, values, label, log }, i) => {
  const x = PAD + (i % 2) * (width + GAP), y = HEAD + Math.floor(i / 2) * (height + GAP);
  const top = Math.max(...values) || 1;
  const size = (v) => (v <= 0 ? 0 : Math.max(3, plot * (log ? Math.log10(1 + v) / Math.log10(1 + top) : v / top)));
  const base = y + height - 26;
  const bars = values.map((v, n) => {
    const h = size(v), cx = x + slot * (n + 0.5), r = Math.min(4, h);
    const shape = h ? `<path fill="#739a10" d="M${cx - bar / 2} ${base}v${-(h - r)}q0 ${-r} ${r} ${-r}h${bar - 2 * r}q${r} 0 ${r} ${r}v${h - r}z"/>` : '';
    return `${shape}<text class="value" x="${cx}" y="${base - h - 8}">${label(v)}</text><text class="axis" x="${cx}" y="${base + 20}">${number(stages[n])}</text>`;
  });
  return `<text class="title" x="${x}" y="${y + 14}">${title} <tspan class="note">${note}</tspan></text><path stroke="#d6d4c8" d="M${x} ${base + 0.5}h${width}"/>${bars.join('')}`;
};

const table = stages.map((n, i) => `${number(n)} customers: ${panels.map((p) => `${p.title.toLowerCase()} ${p.label(p.values[i])}`).join(', ')}`).join('. ');
writeFileSync(new URL('results.svg', dir), `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${W} ${H}" role="img" aria-labelledby="t d">
<title id="t">Load test results by number of customers</title><desc id="d">${table}.</desc>
<style>text{font-family:system-ui,-apple-system,"Segoe UI",sans-serif;fill:#1b1c17}.head{font-size:26px;font-weight:650}.title{font-size:18px;font-weight:600}.note{font-size:14px;font-weight:400;fill:#63645a}.value{font-size:15px;font-weight:600;text-anchor:middle}.axis{font-size:14px;fill:#63645a;text-anchor:middle}</style>
<rect width="${W}" height="${H}" fill="#f7f5ec"/>
<text class="head" x="${PAD}" y="52">100 seats, up to 10,000 customers</text>
<text class="note" x="${PAD}" y="76">Customers at once along the bottom. One backend, on the same 4-processor machine as the load generator.</text>
${panels.map(panel).join('\n')}
</svg>
`);
