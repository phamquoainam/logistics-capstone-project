import { financeUuid } from './finance-charges-data';

export type JournalTarget = Readonly<{ stationId: string; stationName: string; timeZone: string }>;

// Isolated host configuration supplies display context only. The server checks the path independently.
function configuredTarget(): JournalTarget | null {
  if (import.meta.env.VITE_CASHIER_JOURNAL !== 'TEST' || window.location.protocol !== 'https:') return null;
  const stationId = import.meta.env.VITE_CASHIER_STATION_ID;
  const stationName = import.meta.env.VITE_CASHIER_STATION_NAME?.trim();
  const timeZone = import.meta.env.VITE_CASHIER_TIME_ZONE;
  if (!financeUuid(stationId) || !stationName || stationName.length > 100 || !timeZone) return null;
  try { new Intl.DateTimeFormat('vi-VN', { timeZone }); } catch { return null; }
  return Object.freeze({ stationId, stationName, timeZone });
}

export const journalTarget = configuredTarget();
