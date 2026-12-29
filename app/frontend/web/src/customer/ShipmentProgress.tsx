import type { ReactNode } from 'react';

const labels = ['Tạo đơn', 'Tiếp nhận', 'Vận chuyển', 'Giao hàng'];

export function ShipmentProgress({ title, subtitle, confirmed, children }: {
  title: ReactNode; subtitle: ReactNode; confirmed: number; children?: ReactNode;
}) {
  return <div className="pc-progress">
    <div className="pc-illustrated"><div><h2>{title}</h2><p>{subtitle}</p></div>
      <img alt="" src={confirmed < 2 ? '/media/argo/parcel.png' : '/media/argo/van.svg'} />
    </div>
    <div className="pc-milestones" role="list" aria-label="Các mốc được xác nhận">
      {labels.map((label, i) => <div key={label} role="listitem" data-confirmed={i < confirmed}>
        <span aria-hidden="true">{i < confirmed ? '✓' : i + 1}</span>{label}
        <span className="ps-visually-hidden">{i < confirmed ? ' đã ghi nhận' : ' chưa xác nhận'}</span>
      </div>)}
    </div>
    {children}
  </div>;
}
