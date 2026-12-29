import { useId, type ReactNode, type RefObject } from 'react';

type Kind = 'SEAL' | 'PARCEL';
type Props = {
  field: RefObject<HTMLInputElement | null>;
  kind: Kind;
  onKind?: (kind: Kind) => void;
  mismatch?: string;
  value: string;
  onValue: (value: string) => void;
  locked: boolean;
  valid: boolean;
  onScan: () => void;
  maxLength: number;
  warning?: ReactNode;
};

export function LinehaulScanForm({ field, kind, onKind, mismatch, value, onValue, locked, valid, onScan, maxLength, warning }: Props) {
  const hint = useId();
  return <form className="si-filters" onSubmit={event => {
    event.preventDefault();
    if (!locked && valid) onScan();
  }}>
    {onKind && <label>Loại mã
      <select disabled={locked} value={kind} onChange={event => {
        onKind(event.target.value as Kind);
        onValue('');
      }}>
        <option value="SEAL">Niêm phong</option>
        <option value="PARCEL">Kiện hàng</option>
      </select>
    </label>}
    <label className="st-scan-value">Mã quét
      <input ref={field} className="ops-scan-input" enterKeyHint="go" autoCapitalize="none" aria-invalid={mismatch ? true : undefined} aria-describedby={value ? hint : warning ? 'receiving-scan-warning' : undefined}
        disabled={locked} value={value} onChange={event => onValue(event.target.value)}
        maxLength={maxLength} autoComplete="off" spellCheck={false} required />
    </label>
    <button className="cp-primary" disabled={locked || !valid}>Đối chiếu mã đã quét</button>
    {value && <>
      <button type="button" disabled={locked} onClick={() => {
        onValue('');
        field.current?.focus();
      }}>Xóa mã đang nhập</button>
      <p id={hint} className="st-scan-hint">
        {mismatch ?? (valid ? 'Mã đang nhập chưa được đối chiếu. Bấm Enter để đối chiếu hoặc xóa mã để tiếp tục.' : 'Mã đang nhập chưa được đối chiếu. Kiểm tra loại mã và nội dung hoặc xóa mã để tiếp tục.')}
      </p>
    </>}
    {warning}
  </form>;
}
