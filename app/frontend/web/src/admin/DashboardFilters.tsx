import { useId, useState, type ReactNode } from 'react';
import { daysBefore } from './data';

const presets = [1, 7, 30, 90];

export default function DashboardFilters({ today, from, to, custom, problem, apply, children }: {
  today: string;
  from: string;
  to: string;
  custom: boolean;
  problem: boolean;
  apply: (start: string) => void;
  children: ReactNode;
}) {
  const id = useId();
  const [manual, setManual] = useState<{ key: string; expanded: boolean }>();
  const active = to === today ? presets.find(days => from === daysBefore(today, days - 1)) : undefined;
  const key = [from, to, custom, problem].join('/');
  const expanded = manual?.key === key ? manual.expanded : !active || custom || problem;
  return <>
    <div className="ap-presets" role="group" aria-label="Khoảng thời gian">
      {presets.map(days => <button type="button" key={days} className={days === active ? 'active' : ''}
        aria-pressed={days === active} onClick={() => {
          setManual(undefined);
          apply(daysBefore(today, days - 1));
        }}>{days === 1 ? 'Hôm nay' : days + ' ngày'}</button>)}
    </div>
    <button type="button" className="ap-expand-filters" aria-controls={id} aria-expanded={expanded}
      onClick={() => setManual({ key, expanded: !expanded })}>Bộ lọc chi tiết</button>
    <div className="ap-custom-filters" id={id}>{children}</div>
  </>;
}
