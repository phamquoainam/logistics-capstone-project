import type { PublicDecision } from '../customer/public-network';
import type { Site } from './CarrierSites';
import type { PickupDay } from './network-data';

type Link = Site['outgoing'][number];
type State = 'READY' | 'MISSING' | 'BLOCKED' | 'UNKNOWN';
export type Check = { title: string; state: State; note: string };
export type Inspection = { destination: Site; coverage?: PublicDecision };

function result(title: string, state: State, note: string): Check { return { title, state, note }; }

export function locationChecks(site: Site): Check[] {
  const complete = [site.name, site.code, site.locationText, site.areaCode, site.timezone].every(value => value.trim());
  const days = site.operatingHours && Object.values(site.operatingHours).filter(periods => periods.length).length;
  const active = site.state === 'ACTIVE' && site.capabilities.includes('SITE_READ');
  const station = site.type === 'STATION';
  const handling = site.capabilities.includes(station ? 'STATION_INTAKE' : 'LINEHAUL_RECEIVING');
  return [
    result('Thông tin điểm', !complete ? 'MISSING' : active ? 'READY' : 'BLOCKED',
      !complete ? 'Thiếu thông tin địa điểm.' : active ? site.code + ' · Phiên bản ' + site.version : 'Điểm đã ngừng hoạt động hoặc chưa cho phép đọc.'),
    result('Giờ hoạt động', days === undefined ? 'UNKNOWN' : days ? 'READY' : 'MISSING',
      days === undefined ? 'Chưa đọc được lịch tuần.' : days ? days + ' ngày mỗi tuần · ' + site.timezone : 'Chưa có giờ mở cửa.'),
    result(station ? 'Nhận hàng tại quầy' : 'Nhận hàng liên trạm', !active ? 'BLOCKED' : handling ? 'READY' : 'MISSING',
      !active ? 'Điểm chưa hoạt động.' : handling ? 'Đã bật chức năng tiếp nhận.' : 'Chưa bật chức năng tiếp nhận.'),
  ];
}

export function routeChecks(site: Site, link?: Link, check?: Inspection): Check[] {
  const target = check?.destination, fact = check?.coverage;
  const usable = site.state === 'ACTIVE' && site.capabilities.includes('SITE_READ');
  const connected = target && target.id === link?.toSiteId && target.state === 'ACTIVE'
    && target.capabilities.includes('SITE_READ');
  const exact = connected && fact?.available && fact.originSiteId === site.id && fact.destinationSiteId === target.id
    && fact.linkId === link?.id && fact.linkVersion === link.version && fact.serviceCode === link.serviceCode
    && fact.datasetVersion === link.datasetVersion;
  const route = !usable ? 'BLOCKED' : !link ? 'MISSING' : !target ? 'UNKNOWN' : connected ? 'READY' : 'BLOCKED';
  const coverage = !link || route === 'BLOCKED' ? 'BLOCKED' : !fact || fact.reasonCode === 'NETWORK_CONFIGURATION_UNAVAILABLE' ? 'UNKNOWN'
    : fact.reasonCode === 'NOT_COVERED' ? 'MISSING' : exact ? 'READY' : 'BLOCKED';
  const tariff = coverage === 'UNKNOWN' ? 'UNKNOWN' : coverage !== 'READY' ? 'BLOCKED'
    : fact?.quoteEligible ? 'READY' : 'MISSING';
  return [
    result('Tuyến đi', route, !usable ? 'Kiểm tra trạng thái điểm đi.' : !link ? 'Chưa có tuyến đi hiệu lực.'
      : !target ? 'Cần kiểm tra điểm đến.' : connected ? target.name + ' · ' + target.code : 'Điểm đến chưa đủ điều kiện.'),
    result('Vùng phục vụ', coverage, coverage === 'READY' ? site.areaCode + ' → ' + target?.areaCode
      : coverage === 'UNKNOWN' ? 'Chưa có kết quả đối chiếu.' : coverage === 'MISSING' ? 'Chưa có vùng công bố trên tuyến.'
      : 'Kiểm tra đúng hai điểm, dịch vụ và phiên bản liên kết.'),
    result('Dịch vụ và giá hiệu lực', tariff, tariff === 'READY' ? link?.serviceCode + ' · Có giá công bố.'
      : tariff === 'MISSING' ? 'Chưa có giá công bố.' : 'Chưa xác minh được giá cho tuyến này.'),
  ];
}

export function pickupCheck(site: Site, link: Link | undefined, day: PickupDay | undefined, now: number): Check {
  const title = 'Lịch lấy và sức chứa';
  if (site.state !== 'ACTIVE' || !site.capabilities.includes('SITE_READ'))
    return result(title, 'BLOCKED', 'Điểm chưa hoạt động hoặc chưa cho phép đọc.');
  if (!link) return result(title, 'BLOCKED', 'Cần tuyến và dịch vụ trước khi mở lịch.');
  if (!day) return result(title, 'UNKNOWN', 'Mở lịch theo ngày để kiểm tra sức chứa.');
  if (day.stationId !== site.id || day.stationVersion !== site.version || day.zoneId !== site.timezone)
    return result(title, 'UNKNOWN', 'Mở lại điểm để cập nhật phiên bản hoặc múi giờ.');
  if (day.closed) return result(title, 'BLOCKED', day.date + ' · Ngừng nhận lấy hàng.');
  const slots = day.slots.filter(s => s.datasetVersion === link.datasetVersion && s.serviceCode === link.serviceCode
    && s.areaCode === site.areaCode);
  if (!slots.length) return result(title, 'MISSING', day.date + ' · Chưa có khung cho dịch vụ đã chọn.');
  const free = slots.filter(s => Date.parse(s.startsAt) > now && s.capacity > s.booked);
  return free.length ? result(title, 'READY', day.date + ' · ' + free.length + ' khung tương lai còn chỗ.')
    : result(title, 'BLOCKED', day.date + ' · Các khung đã bắt đầu hoặc hết chỗ.');
}
