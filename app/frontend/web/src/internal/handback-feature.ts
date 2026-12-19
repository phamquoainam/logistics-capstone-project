export const showStationHandbacks = (environment?: string) =>
  environment === 'TEST' && import.meta.env.VITE_STATION_HANDBACK_ENABLED === 'true';
