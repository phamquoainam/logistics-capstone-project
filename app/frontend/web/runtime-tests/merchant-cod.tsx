// BL501 browser entry. Mount the actual fee-tab component against the isolated HTTPS host.
import { createRoot } from 'react-dom/client';
import { MemoryRouter } from 'react-router-dom';
import { customerClient } from '../src/customer/client';
import { ShipmentCodStatus } from '../src/customer/MerchantStatement';
import { showStatements } from '../src/customer/merchant-statement-target';

const root = createRoot(document.getElementById('root')!);
Object.assign(window, {
  async openStatements({ owner, organization, credentials, shipments }: {
    owner: string; organization: string; credentials: [string, string]; shipments: string[];
  }) {
    await customerClient.login(...credentials);
    if (customerClient.getSnapshot().subject?.accountId !== owner) throw new Error('OWNER');
    const context = (await customerClient.businessContexts()).find(c => c.organizationId === organization);
    if (!context || !showStatements(context) || !context.permissions.includes('shipment.draft.read')
        || !context.permissions.includes('shipment.finance.read')) throw new Error('SCOPE');
    root.render(<MemoryRouter>{shipments.map(shipment =>
      <ShipmentCodStatus key={shipment} context={context} shipment={shipment} />)}</MemoryRouter>);
  },
  async closeStatements() {
    root.unmount();
    if (customerClient.getSnapshot().status === 'authenticated') await customerClient.logout();
  },
});
