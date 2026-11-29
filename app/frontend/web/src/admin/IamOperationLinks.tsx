import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { adminSession } from './session';
import { parseIamDelivery } from './iam-operations-data';

/** Current D7 reader establishes ordinary-target eligibility; never infer Root from a username. */
export default function IamOperationLinks({ target }: { target: string }) {
  const [state, setState] = useState('loading');
  useEffect(() => {
    let active = true; setState('loading');
    void adminSession.iamOperationsRead(target, 'delivery', new URLSearchParams(), value => parseIamDelivery(value, target)).then(() => { if (active) setState('available'); }).catch(() => { if (active) setState('unavailable'); });
    return () => { active = false; };
  }, [target]);
  return state === 'available' ? <p className="ap-work-links"><Link to={'/admin/platform/iam-invitations?accountId=' + target}>Trạng thái lời mời</Link><Link to={'/admin/audit/iam?accountId=' + target}>Thao tác của tôi trên tài khoản này</Link></p> : <p>{state === 'loading' ? 'Đang kiểm tra nguồn hoạt động IAM…' : 'Liên kết hoạt động IAM chưa khả dụng cho tài khoản này.'}</p>;
}
