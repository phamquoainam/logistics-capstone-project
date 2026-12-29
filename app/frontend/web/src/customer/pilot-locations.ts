// Display aliases for the synthetic pilot only. Codes remain the only API identifiers.
const areas = new Map([
  ['SIM-A1', 'Bến Nam · An Phú'],
  ['SIM-A2', 'Đông Cảng · Bình Hải'],
  ['SIM-A3', 'Chợ Mới · An Phú'],
  ['SIM-B1', 'Cửa Bắc · Bắc Minh'],
]);

export function areaName(code: string, fallback = code) {
  return areas.get(code) ?? fallback;
}

export function counterName(code: string) {
  const name = areas.get(code.replace(/^SIM-DROP-/, 'SIM-'));
  return name && code.startsWith('SIM-DROP-') ? 'Bưu cục ' + name + ' (' + code + ')' : code;
}

export function routeName(origin: string, destination: string) {
  return areaName(origin) + ' → ' + areaName(destination);
}

export function bookedService(version: string) {
  switch (version) {
    case 'ARGO-ROAD-TARIFF-1': return 'ROAD_STANDARD';
    case 'ARGO-ROAD-ECO-1': return 'ROAD_ECO';
    case 'ARGO-ROAD-EXPRESS-1': return 'ROAD_EXPRESS';
    default: {
      const service = /^ARGO-ROAD-(STANDARD|ECO|EXPRESS)-[0-9A-F]{8}(-[0-9A-F]{4}){3}-[0-9A-F]{12}$/.exec(version);
      return service ? ('ROAD_' + service[1]) as keyof typeof roadServices : undefined;
    }
  }
}

export function serviceLabel(code?: string) {
  if (!code || !Object.hasOwn(roadServices, code)) return 'Chưa xác định dịch vụ';
  return code === 'ROAD_STANDARD' ? 'Đường bộ tiêu chuẩn' : roadServices[code as keyof typeof roadServices];
}

export const roadServices = {
  ROAD_STANDARD: 'STANDARD · Tiêu chuẩn',
  ROAD_ECO: 'ECO · Tiết kiệm',
  ROAD_EXPRESS: 'EXPRESS · Nhanh',
} as const;
