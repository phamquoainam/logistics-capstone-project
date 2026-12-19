// Reconstruct every reported trip independently from the roads (Dijkstra).
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import assert from 'node:assert/strict';
import './dataset.mjs';
const out = resolve(process.argv[2]);
const data = resolve(import.meta.dirname, '../../datasets/rq4');
const rows = path => readFileSync(path,'utf8').trimEnd().split(/\r?\n/).slice(1).map(s => s.split(','));
const write = (name, lines) => writeFileSync(resolve(out,name), lines.join('\n')+'\n', {flag:'wx'});
const roads = Array.from({length:81}, () => []);
for (const line of rows(resolve(data,'roads.csv'))) {
  const [i,j,m,t] = line.map(Number);
  roads[i].push({j,m,t});
}
function shortest(source) {
  const cost = roads.map(() => [Infinity, Infinity]);
  const less = ([m,t],[d,s]) => m < d || (m === d && t < s);
  cost[source] = [0,0];
  const todo = new Set(roads.keys());
  while (todo.size) {
    const i = [...todo].reduce((a,b) => less(cost[a], cost[b]) ? a : b);
    todo.delete(i);
    for (const {j,m,t} of roads[i]) {
      const candidate = [cost[i][0]+m, cost[i][1]+t];
      if (less(candidate, cost[j])) cost[j] = candidate;
    }
  }
  return cost;
}
const matrix = roads.map((_,i) => shortest(i));
const cases = new Map();
for (const [id,index,...values] of rows(resolve(data,'tasks.csv'))) {
  if (!cases.has(id)) cases.set(id, []);
  const stops = cases.get(id);
  assert.equal(+index, stops.length);
  stops.push(values.map(Number));
}
const methods = ['original','nearest','ortools'];
const groups = new Map();
for (const id of cases.keys()) for (const method of methods) groups.set(id+'/'+method, []);
const seen = new Set();
for (const run of [1,2]) {
  for (const row of rows(resolve(out,'raw-'+run+'.csv'))) {
    const [vm,id,round,method,status,reason,m,d,e,ns,route] = row;
    const key = [vm,id,round,method].join('/');
    assert(row.length === 11 && +vm === run && /^[1-7]$/.test(round) && !seen.has(key),key);
    seen.add(key);
    const stops = cases.get(id);
    const n = stops.length-1;
    assert(n <= 50 && Number.isSafeInteger(+ns) && +ns > 0,key);
    if (!route) {
      assert.equal(reason,status);
      assert.equal(m+d+e,'');
      assert(['INFEASIBLE_CAPACITY','INFEASIBLE_WINDOW','MISSING_PATH','STOP_LIMIT',
        'ROUTING_FAIL_TIMEOUT','ROUTING_INFEASIBLE','ROUTING_FAIL','ROUTING_NOT_SOLVED'].includes(status),key);
    } else {
      const sequence = route.split(' ').map(Number);
      if (method === 'ortools') assert(['ROUTING_SUCCESS','ROUTING_OPTIMAL',
        'ROUTING_PARTIAL_SUCCESS_LOCAL_OPTIMUM_NOT_REACHED'].includes(status),key);
      else assert.equal(status,'CANDIDATE');
      const remaining = new Set(stops.keys());
      remaining.delete(0);
      assert.equal(sequence.length,n);
      let from = 40, distance = 0, drive = 0, end = 0, load = 0, late = false;
      for (const [i,index] of [...sequence,0].entries()) {
        if (i < n) {
          if (method === 'original') assert.equal(index,i+1);
          if (method === 'nearest') {
            const dist = j => matrix[from][stops[j][0]][0];
            assert.equal(index,[...remaining].sort((a,b) => dist(a)-dist(b) || a-b)[0]);
          }
          assert(remaining.delete(index),key);
        }
        const [to,weight,open,close,service] = stops[index];
        const [meters,seconds] = matrix[from][to];
        assert(Number.isFinite(meters),key);
        distance += meters;
        drive += seconds;
        end = Math.max(end+seconds,open);
        if (end > close) late = true;
        end += service;
        load += weight;
        from = to;
      }
      assert(load <= 4*n && !remaining.size && from === 40,key);
      assert.deepEqual([+m,+d,+e,reason],[distance,drive,end,late ? 'LATE' : 'VALID'],key);
    }
    groups.get(id+'/'+method).push({reason,m:+m,d:+d,e:+e,ns:+ns});
  }
}
const fields = ['m','d','e','ns'];
function stats(items, field) {
  if (!items.length) return ['','',''];
  const values = items.map(r => r[field]).sort((a,b) => a-b);
  const k = Math.floor(values.length/2);
  return [(values[k]+values[values.length-1-k])/2, values[0], values.at(-1)];
}
const header = ['case','method','valid','total','valid_percent','failures',
  ...['meters','drive_s','elapsed_s','compute_ns'].flatMap(f => ['median','min','max'].map(k => f+'_'+k))];
const summary = [header.join(',')];
const chart = [];
for (const [key,group] of groups) {
  assert.equal(group.length,14);
  const valid = group.filter(r => r.reason === 'VALID');
  const errors = {};
  for (const {reason} of group) if (reason !== 'VALID') errors[reason] = (errors[reason] ?? 0)+1;
  const failures = Object.entries(errors).map(([k,n]) => k+'='+n).join(' ');
  const metrics = fields.flatMap(f => stats(f === 'ns' ? group : valid,f));
  summary.push([...key.split('/'),valid.length,group.length,(100*valid.length/group.length).toFixed(2),
    failures,...metrics].join(','));
  chart.push({m:metrics[0],valid:valid.length});
}
write('summary.csv',summary);

const colors = ['#536479','#1157a6','#d65100'];
const limit = Math.max(10, Math.ceil(Math.max(...chart.map(r => r.m))/10000)*10);
const svg = [
  '<svg xmlns="http://www.w3.org/2000/svg" width="980" height="942" viewBox="0 0 980 942" role="img" aria-labelledby="title desc">',
  '<title id="title">Quãng đường trung vị của các tuyến hợp lệ</title>',
  '<desc id="desc">So sánh ba phương pháp trên chín bộ nhiệm vụ TEST. Số lượt hợp lệ trên 14 nằm ở cột phải.</desc>',
  '<rect width="980" height="942" fill="white"/>',
  '<g font-family="Segoe UI, Arial, sans-serif" font-size="15" fill="#17365d">',
  '<text x="26" y="36" font-size="23" font-weight="700">Quãng đường trung vị của các tuyến hợp lệ (km)</text>',
  '<text x="26" y="65">Dữ liệu tổng hợp · 2 lần chạy × 7 lượt · Tính cả đường về trạm</text>',
  '<text x="882" y="95" text-anchor="middle" font-weight="600">Hợp lệ</text>'
];
for (let i=0; i<=4; i++) {
  const x = 298 + 120*i;
  svg.push(`<text x="${x}" y="95" text-anchor="middle">${i*limit/4}</text>`,
    `<path d="M${x} 104v790" stroke="#dce4ed"/>`);
}
[...cases.keys()].forEach((id,k) => {
  const y = 106 + k*88;
  const [mode,n] = id.split('-');
  const label = {standard:'Tiêu chuẩn',early:'Hẹn sớm',waves:'Theo đợt'}[mode];
  svg.push(`<path d="M26 ${y}H950" stroke="#dce4ed"/>`,
    `<text x="26" y="${y+36}" font-weight="700">${n} điểm</text><text x="26" y="${y+57}">${label}</text>`);
  ['Thứ tự gốc','Gần nhất','OR-Tools'].forEach((name,i) => {
    const {m,valid} = chart[3*k+i];
    const width = 480*m/1000/limit, top = y+10+i*25;
    svg.push(`<text x="152" y="${top+13}">${name}</text>`,
      `<rect x="298" y="${top}" width="${width}" height="15" fill="${colors[i]}"/>`,
      `<text x="${307+width}" y="${top+13}">${valid ? (m/1000).toFixed(2).replace('.',',') : '—'}</text>`,
      `<text x="882" y="${top+13}" text-anchor="middle">${valid}/14</text>`);
  });
});
svg.push('<text x="26" y="925">Dấu — cho biết không có tuyến hợp lệ. Xem nguyên nhân từng lượt trong CSV.</text></g></svg>');
write('distance.svg',svg);
console.log(seen.size+' observations checked, '+groups.size+' groups');
