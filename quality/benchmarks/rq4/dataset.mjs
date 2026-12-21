// Seeded TEST graph. Stops name road nodes, never real addresses.
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { createHash } from 'node:crypto';
const root = resolve(import.meta.dirname, '../../datasets/rq4');
const seed = 20261219;
let state = seed;
function draw(limit) {
  state = (Math.imul(1664525, state) + 1013904223) >>> 0;
  return Math.floor(state * limit / 4294967296);
}
const manifest = [];
function publish(name, rows) {
  const bytes = rows.map(row => row.join(',')).join('\n') + '\n';
  if (process.argv[2] === '--generate') writeFileSync(resolve(root, name), bytes, { flag: 'wx' });
  if (readFileSync(resolve(root, name), 'utf8').replaceAll('\r\n', '\n') !== bytes)
    throw Error('Dataset differs from fixed seed: ' + name);
  manifest.push(createHash('sha256').update(bytes).digest('hex') + '  ' + name);
}
if (process.argv[2] === '--generate') mkdirSync(root, { recursive: true });
const roads = [['from','to','meters','seconds']];
function arc(from, to) {
  const meters = 150 + draw(401);
  roads.push([from, to, meters, Math.ceil(meters * 3.6 / (18 + draw(23))) + draw(16)]);
}
for (let node = 0; node < 81; node++) {
  const x = node % 9, y = Math.floor(node / 9);
  if (x < 8) {
    if (y % 2 === 0 || y % 3 === 0) arc(node, node + 1);
    if (y % 2 === 1 || y % 3 === 0 || y === 8) arc(node + 1, node);
  }
  if (y < 8) {
    if (x % 2 === 1 || x % 3 === 0 || x === 8) arc(node, node + 9);
    if (x % 2 === 0 || x % 3 === 0) arc(node + 9, node);
  }
}
publish('roads.csv', roads);
const tasks = [['case','order','node','load','open_s','close_s','service_s']];
for (const n of [10,25,50]) {
  const pool = Array.from({length:81}, (_, i) => i).filter(i => i !== 40);
  const stops = Array.from({length:n}, () => [
    pool.splice(draw(pool.length), 1)[0], 1 + draw(5), 60 + draw(121)
  ]);
  // Same jobs and original order for all three window profiles at this size.
  for (const mode of ['standard','early','waves']) {
    const id = mode + '-' + n;
    tasks.push([id,0,40,0,0,28800,0]);
    stops.forEach(([node,load,service], i) => {
      const open = mode === 'waves' && i % 3 === 1 ? 5400 : 0;
      const close = mode === 'early' && i === n-1 ? 1800 :
        mode === 'waves' && i % 3 === 2 ? 9000 : 28800;
      tasks.push([id,i+1,node,load,open,close,service]);
    });
  }
}
publish('tasks.csv', tasks);
console.log(manifest.join('\n'));
