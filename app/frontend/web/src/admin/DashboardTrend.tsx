import { useEffect, useRef, useState } from 'react';
import { axisLabel, chartAxis, chartPercent } from '../customer/chart-math';
import { displayDate, displayNumber } from './data';
import type { SectionV2 } from './v2-data';

type Props = {
  points: SectionV2['series'];
  metric: string;
  title: string;
  color?: string;
  choose?: (metric: string, start: string, end: string) => void;
};

export default function DashboardTrend({ points, metric, title, color = 'var(--ap-ink)', choose }: Props) {
  const container = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  useEffect(() => {
    const chart = container.current;
    if (!chart) return;
    const observer = new ResizeObserver(([entry]) => setWidth(entry.contentRect.width));
    observer.observe(chart);
    return () => observer.disconnect();
  }, []);
  const unit = metric.endsWith('FEES') ? 'VND' : metric === 'PARCELS' ? 'kiện' : metric.startsWith('APPLICATION') ? 'hồ sơ' : 'vận đơn';
  const series = points.filter(point => point.metric === metric).map(point => {
    // Source intervals end at the start of the next day. Filters include both dates.
    const end = new Date(Date.parse(point.to) - 86400000).toISOString().slice(0, 10);
    const interval = displayDate(point.from) + (point.from === end ? '' : ' – ' + displayDate(end));
    return { ...point, end, interval, amount: displayNumber(point.value) + ' ' + unit };
  });
  const axis = chartAxis(series.map(point => point.value));
  const labels = axis.ticks.map(axisLabel);
  const left = Math.max(36, 12 + Math.max(...labels.map(label => label.length)) * 8);
  const plot = Math.max(0, width - left - 24);
  const bucket = series.length ? plot / series.length : 0;
  const dates = [...new Set([0, Math.floor((series.length - 1) / 2), series.length - 1])];
  return <div className="ap-chart" ref={container}>
    <svg role={choose ? 'group' : 'img'} aria-label={title}>
      {plot > 0 && <>
        {labels.map((label, index) => <g key={index}>
          <line x1={left} x2={left + plot} y1={15 + index * 39} y2={15 + index * 39} stroke="var(--ap-border)" strokeDasharray="3 5" />
          <text x={left - 8} y={19 + index * 39} textAnchor="end">{label}</text>
        </g>)}
        {series.map((point, index) => {
          const height = chartPercent(point.value, axis.maximum) * 1.56;
          const bar = Math.min(64, bucket * .7);
          const label = point.interval + ' · ' + point.amount;
          const select = () => choose?.(metric, point.from, point.end);
          return <g key={point.from} role={choose ? 'button' : undefined} tabIndex={choose ? 0 : undefined}
            aria-label={label} onClick={select} onKeyDown={event => {
              if (choose && (event.key === 'Enter' || event.key === ' ')) { event.preventDefault(); select(); }
            }}>
            <title>{label}</title>
            <rect x={left + index * bucket} y="15" width={bucket} height="156" fill="transparent" />
            <rect x={left + (index + .5) * bucket - bar / 2} y={171 - height} width={bar} height={height} rx="3" fill={color} />
          </g>;
        })}
        {series.length > 0 && dates.map(index => <text key={index} x={left + (index + .5) * bucket} y="198" textAnchor="middle">
          {displayDate(series[index].from).slice(0, 5)}
        </text>)}
      </>}
    </svg>
    <details>
      <summary>Số liệu theo kỳ · {unit}</summary>
      <div className="ap-table-scroll">
        <table aria-label={title}><thead><tr><th>Kỳ</th><th>Số liệu</th></tr></thead>
          <tbody>{series.map(point => <tr key={point.from}>
            <th scope="row">{choose ? <button type="button" className="ap-text-button"
              onClick={() => choose(metric, point.from, point.end)}>{point.interval}</button> : point.interval}</th>
            <td>{point.amount}</td>
          </tr>)}</tbody>
        </table>
      </div>
    </details>
  </div>;
}
