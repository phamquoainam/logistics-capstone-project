import { useSearchParams } from 'react-router-dom';
import { SupportDesk } from './SupportDesk';

export function OrganizationSupportDesk({ subject }: { subject: { accountId: string } }) {
  const [params, setParams] = useSearchParams();
  const organization = params.get('organization') ?? '';
  const valid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(organization) && organization !== '00000000-0000-0000-0000-000000000000';
  if (valid) return <SupportDesk key={subject.accountId + organization} account={subject.accountId} organization={organization} />;
  return <section className="sd">
    <h1>Hỗ trợ doanh nghiệp</h1>
    <form className="sd-panel sd-org" onSubmit={e => {
      e.preventDefault();
      setParams({ organization: String(new FormData(e.currentTarget).get('organization')).trim(), view: params.get('view') ?? 'inbox' });
    }}>
      <label>Mã doanh nghiệp được phân công
        <input required name="organization" autoComplete="off" defaultValue={organization} maxLength={36} />
      </label>
      {organization && <p role="alert">Mã doanh nghiệp không hợp lệ.</p>}
      <button className="sd-primary">Mở hàng đợi doanh nghiệp</button>
    </form>
  </section>;
}
