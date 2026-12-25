import { useState } from 'react';
import StationReturnApproval from './StationReturnApproval';
import StationReturnPlanning from './StationReturnPlanning';
import StationReturnHandover from './StationReturnHandover';

export default function StationReturns() {
  const [screen, setScreen] = useState<'approval' | 'planning' | 'handover'>('approval');
  return <><nav className="pw-actions" aria-label="Quy trình hoàn hàng">
    <button className="pw-secondary" aria-pressed={screen === 'approval'} onClick={() => setScreen('approval')}>Duyệt hoàn</button>
    <button className="pw-secondary" aria-pressed={screen === 'planning'} onClick={() => setScreen('planning')}>Chuẩn bị chuyến hoàn</button>
    <button className="pw-secondary" aria-pressed={screen === 'handover'} onClick={() => setScreen('handover')}>Bàn giao người nhận</button>
  </nav><div hidden={screen !== 'approval'}><StationReturnApproval /></div>
    <div hidden={screen !== 'planning'}><StationReturnPlanning /></div>
    <div hidden={screen !== 'handover'}><StationReturnHandover /></div></>;
}
