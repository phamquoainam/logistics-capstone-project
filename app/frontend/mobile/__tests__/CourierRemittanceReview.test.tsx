import { createCourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { CourierAuthSessionManager } from '../src/features/auth/courierAuthSession';
import { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';
import { readCourierRemittanceHistory } from '../src/features/delivery/courierRemittanceHistory';
import { bindRemittanceOriginal } from '../src/features/delivery/courierRemittanceOriginal';
import { reviewCourierRemittance, recheckCourierRemittance } from '../src/features/delivery/courierRemittanceReview';

const id = (n: number) => '00000000-0000-4000-8000-' + String(n).padStart(12, '0');
const selectionScope = { courierId: id(1), stationId: id(2), shiftId: id(3), shiftVersion: 4,
  shiftAssignmentId: id(10), shiftAssignmentVersion: 11 };
const a = { collectionId: id(4), assignmentVersion: 2, dueVnd: 125000 };
const b = { collectionId: id(5), assignmentVersion: 7, dueVnd: 50000 };
const scope = { ...selectionScope, cashierOpened: true, submitAuthorized: true,
  startsAt: '2026-12-17T12:00:00.000000002Z', endsAt: '2026-12-17T12:00:00.000000004Z' };
const selection = { ...selectionScope, items: [a, b] };
const entries = [{ collectionId: b.collectionId, declaredVnd: 75000 }, { collectionId: a.collectionId, declaredVnd: 100000 }];
const unavailable = 'REMITTANCE_REVIEW_UNAVAILABLE';

describe('FIN-03 Courier remittance review', () => {
  it('retains differences per receipt even when the totals agree', () => {
    const review = reviewCourierRemittance(scope, selection, entries);
    expect(review).toMatchObject({ dueVnd: 175000, declaredVnd: 175000, differs: true });
    expect(review.lines).toEqual([{ ...a, declaredVnd: 100000, differs: true }, { ...b, declaredVnd: 75000, differs: true }]);
    const checked = recheckCourierRemittance(review, scope, { ...selection, items: [b, a] });
    expect(checked.lines).toEqual([...review.lines].reverse());
  });

  it('uses only Finance outstanding amounts, without copying unrelated or cashier fields', () => {
    const original = { ...a, dueVnd: 25000, countedVnd: 100000, receivedVnd: 125000 };
    const input = { collectionId: a.collectionId, declaredVnd: 25000 };
    const review = reviewCourierRemittance(scope, { ...scope, items: [original] }, [input]);
    original.dueVnd = input.declaredVnd = 1;
    expect(review.lines).toEqual([{ ...a, dueVnd: 25000, declaredVnd: 25000, differs: false }]);
    expect(Object.isFrozen(review.lines[0])).toBe(true);
    expect(review.differs).toBe(false);
  });

  it.each([{ courierId: id(6) }, { stationId: id(7) }, { shiftId: id(8) }, { shiftVersion: 5 }])(
    'requires the same current Courier, Station and shift for %o', change => {
      const other = { ...scope, ...change };
      expect(() => reviewCourierRemittance(other, selection, entries)).toThrow(unavailable);
      const review = reviewCourierRemittance(scope, selection, entries);
      expect(() => recheckCourierRemittance(review, other, { ...selection, ...other })).toThrow(unavailable);
    });

  it.each([{ shiftAssignmentId: id(11) }, { shiftAssignmentVersion: 12 }])(
    'blocks a change of shift assignment alone, including a refreshed selection %o', change => {
      const review = reviewCourierRemittance(scope, selection, entries);
      const changed = { ...scope, ...change };
      const fresh = { ...selection, ...change };
      expect(review).toMatchObject(selectionScope);
      expect(review.lines[0].assignmentVersion).toBe(a.assignmentVersion);
      expect(() => reviewCourierRemittance(scope, fresh, entries)).toThrow(unavailable);
      expect(() => recheckCourierRemittance(review, scope, fresh)).toThrow(unavailable);
      expect(() => recheckCourierRemittance(review, changed, selection)).toThrow(unavailable);
      expect(() => recheckCourierRemittance(review, changed, fresh)).toThrow(unavailable);
    });

  it('refuses missing shift assignment facts even if both sources omit them', () => {
    const review = reviewCourierRemittance(scope, selection, entries);
    for (const field of ['shiftAssignmentId', 'shiftAssignmentVersion'] as const) {
      const incomplete = JSON.parse(JSON.stringify(scope));
      delete incomplete[field];
      expect(() => recheckCourierRemittance(review, incomplete, selection)).toThrow(unavailable);
      expect(() => recheckCourierRemittance(review, scope, { ...incomplete, items: selection.items })).toThrow(unavailable);
      expect(() => reviewCourierRemittance(incomplete, { ...incomplete, items: selection.items }, entries)).toThrow(unavailable);
    }
    for (const change of [{ shiftAssignmentId: '' }, { shiftAssignmentVersion: 0 },
      { shiftAssignmentVersion: Number.NaN }]) {
      expect(() => reviewCourierRemittance({ ...scope, ...change }, { ...selection, ...change }, entries)).toThrow(unavailable);
    }
  });

  it('refuses changed versions and offsetting changes to amounts after review', () => {
    const review = reviewCourierRemittance(scope, selection, entries);
    for (const items of [[{ ...a, assignmentVersion: 3 }, b], [{ ...a, dueVnd: 50000 }, { ...b, dueVnd: 125000 }],
      [a, a], [a], [a, { ...b, collectionId: id(9) }], [a, { ...b, dueVnd: 0 }]]) {
      expect(() => recheckCourierRemittance(review, scope, { ...selection, items })).toThrow(unavailable);
    }
  });

  it('rejects count, acceptance, duplicate and malformed declarations', () => {
    for (const first of [{ ...entries[0], countedVnd: 75000 }, { ...entries[0], accepted: true }, entries[1],
      ...[-1, 0.5, Infinity, Number.MAX_SAFE_INTEGER].map(declaredVnd => ({ ...entries[0], declaredVnd }))]) {
      expect(() => reviewCourierRemittance(scope, selection, [first, entries[1]])).toThrow(unavailable);
    }
    expect(() => reviewCourierRemittance(scope, { ...scope, items: [] }, [])).toThrow(unavailable);
  });
});

describe('FIN-03 original remittance arguments in the current session', () => {
  const origin = 'https://courier.example.invalid';
  const reader = { origin, courierId: scope.courierId, stationId: scope.stationId };
  const key = id(31);
  const active = () => true;
  const bind = (session = active) => bindRemittanceOriginal(origin, key,
    reviewCourierRemittance(scope, selection, entries), scope, selection, session);

  const submittedAt = '2026-12-17T12:00:00.000000002Z';
  const countedAt = '2026-12-17T12:00:00.000000003Z';
  const first = { ...entries[1], count: { receiptId: id(92), countedAt, countedVnd: 116000,
    acceptedVnd: 116000, outstandingVnd: 9000, excessVnd: 0, discrepancy: true } };
  const second = { ...entries[0], count: { receiptId: id(92), countedAt, countedVnd: 59000,
    acceptedVnd: 50000, outstandingVnd: 0, excessVnd: 9000, discrepancy: true } };
  const counted = { requestId: id(91), submittedAt, reviewed: { ...selection, items: [b, a] }, lines: [second, first] };

  const wire = { requestId: counted.requestId, submittedAt, lines: counted.lines };
  const url = origin + '/api/v1/courier/sites/' + reader.stationId + '/remittances/receipt';
  const response = (value: unknown = wire, cache = 'no-store') => ({
    url, status: 200, headers: { get: (name: string) => name === 'Cache-Control' ? cache : null },
    json: jest.fn(async () => value),
  });
  function transport(fetchImpl: jest.Mock, baseUrl = origin) {
    return createCourierNativeApiClient({ baseUrl, remittanceHistory: true, fetchImpl }).recoverRemittanceReceipt!;
  }

  async function signedIn(fetchImpl: jest.Mock, enabled = true) {
    const credentials = { accountId: scope.courierId, accessToken: 'first', refreshToken: 'initial',
      expiresAt: scope.startsAt, absoluteExpiresAt: scope.endsAt };
    const site = { id: scope.stationId, type: 'STATION' as const, version: 1, name: 'Station', code: 'ST1' };
    const api = { ...createCourierNativeApiClient({ baseUrl: origin, remittanceHistory: enabled, fetchImpl }),
      login: async () => credentials,
      refresh: jest.fn(async () => ({ ...credentials, accessToken: 'second', refreshToken: 'rotated' })),
      getMe: async () => ({ accountId: scope.courierId, securityVersion: 1, displayName: 'Courier' }),
      getSites: jest.fn(async () => ({ items: [site] })),
    };
    const session = new CourierAuthSessionManager({ api, tokenStore: {
      origin, getRefreshToken: async () => credentials.refreshToken,
      setRefreshToken: async () => {}, clearRefreshToken: async () => {},
    } });
    const login = () => session.login('courier@example.invalid', 'test');
    await login();
    const service = new CourierDeliveryAssignmentService(api, session);
    const receipt = () => service.bindRemittanceReceipt(key,
      reviewCourierRemittance(scope, selection, entries), scope, selection);
    return { receipt, session, api, login };
  }

  it('rechecks the same original receipt after refresh and never posts a new remittance', async () => {
    const fetch = jest.fn().mockResolvedValueOnce({ ...response(), status: 401 }).mockResolvedValueOnce(response());
    const { receipt, api } = await signedIn(fetch);
    await expect(receipt()(active)).resolves.toMatchObject({ requestId: counted.requestId });
    expect(api.refresh).toHaveBeenCalledTimes(1);
    expect(fetch.mock.calls.map(([path, init]) => [path, init.headers.Authorization, init.headers['Idempotency-Key']]))
      .toEqual([[url, 'Bearer first', key], [url, 'Bearer second', key]]);
    expect(fetch.mock.calls[1][1].body).toEqual(fetch.mock.calls[0][1].body);
  });

  it('refuses a disabled route, an inactive view and a later login by the same Courier', async () => {
    const fetch = jest.fn();
    expect((await signedIn(fetch, false)).receipt).toThrow();
    const { receipt, login } = await signedIn(fetch);
    const read = receipt();
    await expect(read(() => false)).rejects.toMatchObject({ status: 403 });
    await login();
    await expect(read(active)).rejects.toMatchObject({ code: 'SESSION_CHANGED' });
    expect(fetch).not.toHaveBeenCalled();
  });

  it('denies a revoked Station even if the Station later reappears', async () => {
    const fetch = jest.fn();
    const { receipt, api, session } = await signedIn(fetch);
    const read = receipt();
    api.getSites.mockResolvedValueOnce({ items: [] });
    await session.reloadContext();
    await session.reloadContext();
    await expect(read(active)).rejects.toMatchObject({ status: 403 });
    expect(fetch).not.toHaveBeenCalled();
  });

  it('ignores late receipt results and rejects concurrent lookups without hiding a later denial', async () => {
    let finish!: (value: unknown) => void;
    const fetch = jest.fn().mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }))
      .mockResolvedValueOnce({ ...response(), status: 403 });
    const { receipt, session, api } = await signedIn(fetch);
    const read = receipt();
    let visible = true;
    const pending = read(() => visible);
    await expect(read(active)).rejects.toMatchObject({ code: 'REMITTANCE_LOOKUP_IN_PROGRESS' });
    visible = false;
    finish(response());
    await expect(pending).rejects.toMatchObject({ code: 'REMITTANCE_CONTEXT_CHANGED' });
    await expect(read(active)).rejects.toMatchObject({ status: 403 });
    expect(session.getSnapshot().status).toBe('AUTHENTICATED');
    expect(api.refresh).not.toHaveBeenCalled();
    expect(fetch).toHaveBeenCalledTimes(2);
  });

  it('keeps the receipt route off by default and binds a single POST to the original, even after close', async () => {
    const fetch = jest.fn().mockResolvedValue(response());
    expect(createCourierNativeApiClient({ baseUrl: origin, fetchImpl: fetch }).recoverRemittanceReceipt).toBeUndefined();
    const closed = { ...reader, shiftVersion: 5, shiftAssignmentVersion: 12 };
    const receipt = await transport(fetch)('session', { bound: bind(), reader: closed, key });
    expect(fetch).toHaveBeenCalledTimes(1);
    expect(fetch).toHaveBeenCalledWith(url, { credentials: 'omit', redirect: 'error', method: 'POST',
      headers: { 'Idempotency-Key': key, Authorization: 'Bearer session', Accept: 'application/json',
        'Content-Type': 'application/json', 'Cache-Control': 'no-store' }, body: expect.any(String) });
    expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual({ shiftId: scope.shiftId, shiftVersion: 4,
      shiftAssignmentId: scope.shiftAssignmentId, shiftAssignmentVersion: 11,
      items: [{ ...a, declaredVnd: 100000 }, { ...b, declaredVnd: 75000 }] });
    expect(receipt.lines).toEqual([{ ...first, dueVnd: a.dueVnd }, { ...second, dueVnd: b.dueVnd }]);
  });

  it.each([
    { startsAt: undefined }, { endsAt: '' }, { startsAt: '2026-02-30T12:00:00Z' },
    { endsAt: scope.startsAt }, { startsAt: scope.endsAt, endsAt: scope.startsAt },
  ])('refuses to bind an invalid desk interval %j', change => {
    const current = JSON.parse(JSON.stringify({ ...scope, ...change }));
    expect(() => bindRemittanceOriginal(origin, key, reviewCourierRemittance(scope, selection, entries),
      current, selection, active)).toThrow('REMITTANCE_ORIGINAL_UNAVAILABLE');
  });

  it.each([
    ['2026-12-17T12:00:00.000000001Z', null],
    [scope.endsAt, null],
    ['2026-12-17T12:00:00.000000001Z', countedAt],
    [submittedAt, scope.endsAt],
    [submittedAt, '2026-12-17T12:00:00.000000005Z'],
  ])('rejects out-of-shift submission %s or count %s after closure', async (requested, time) => {
    const current = { ...scope };
    const bound = bindRemittanceOriginal(origin, key, reviewCourierRemittance(scope, selection, entries),
      current, selection, active);
    current.startsAt = '2026-12-17T11:00:00Z';
    current.endsAt = '2026-12-17T13:00:00Z';
    const lines = wire.lines.map(row => ({ ...row, count: time && { ...row.count, countedAt: time } }));
    const fetch = jest.fn().mockResolvedValue(response({ ...wire, submittedAt: requested, lines }));
    const closed = { ...reader, ...current, shiftVersion: 5 };
    await expect(transport(fetch)('session', { bound, reader: closed, key })).rejects.toThrow();
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it('accepts equal submission and count times at shift start with different UTC precision', async () => {
    const current = { ...scope, startsAt: '2026-12-17T12:00:00Z' };
    const bound = bindRemittanceOriginal(origin, key, reviewCourierRemittance(scope, selection, entries),
      current, selection, active);
    const lines = wire.lines.map(row => ({ ...row, count: { ...row.count, countedAt: current.startsAt } }));
    const fetch = jest.fn().mockResolvedValue(response({ ...wire, submittedAt: '2026-12-17T12:00:00.000Z', lines }));
    await expect(transport(fetch)('session', { bound, reader, key })).resolves.toMatchObject({ requestId: id(91) });
  });

  it('sends nothing on a different host, Station, account, session or key', async () => {
    const fetch = jest.fn();
    const lookup = { reader, bound: bind(), key };
    await expect(transport(fetch, origin + ':9443')('session', lookup)).rejects.toThrow();
    await expect(transport(fetch)('', lookup)).rejects.toThrow();
    for (const change of [{ key: id(32) }, { reader: { ...reader, stationId: id(23) } },
      { reader: { ...reader, courierId: id(23) } }])
      await expect(transport(fetch)('session', { ...lookup, ...change })).rejects.toThrow();
    expect(fetch).not.toHaveBeenCalled();
  });

  it('discards counts when the session ends while awaiting HTTP', async () => {
    let current = true;
    const fetch = jest.fn(async () => { current = false; return response(); });
    await expect(transport(fetch)('session', { reader, bound: bind(() => current), key }))
      .rejects.toThrow('REMITTANCE_ORIGINAL_UNAVAILABLE');
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it.each([
    [400, 'VALIDATION_FAILED'], [401, 'SESSION_INVALID'], [403, 'AUTHORITY_REQUIRED'],
    [404, 'HTTP_404'], [409, 'IDEMPOTENCY_CONFLICT'], [503, 'SOURCE_UNAVAILABLE'],
  ] as const)('does not read or replay a rejected receipt at %i', async (status, code) => {
    const denied = { ...response(), status };
    const fetch = jest.fn().mockResolvedValue(denied);
    await expect(transport(fetch)('session', { reader, bound: bind(), key }))
      .rejects.toMatchObject({ status, code, fromHttpResponse: true });
    expect(denied.json).not.toHaveBeenCalled();
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it('rejects an unbound remittance receipt before reading cash counts', async () => {
    const unbound = { ...response(), url: '' };
    const fetch = jest.fn().mockResolvedValueOnce(unbound);
    await expect(transport(fetch)('session', { reader, bound: bind(), key })).rejects.toMatchObject({ status: 502 });
    expect(unbound.json).not.toHaveBeenCalled();
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it('blocks redirects, caching, extra disclosure, altered counts and missing data without resubmission', async () => {
    const items = [response(wire, 'public'), { ...response(), redirected: true }, { ...response(), url: url + '?x' },
      response(counted), response({ ...wire, lines: [first, { ...second, cashier: id(99) }] }),
      response({ ...wire, lines: [first, { ...second, count: { ...second.count, denominations: [] } }] }),
      response({ ...wire, lines: [first, { ...second, count: { ...second.count, excessVnd: 0 } }] }),
      response({ ...wire, lines: [first, entries[0]] }), response({ ...wire, lines: [first] })];
    for (const item of items) {
      const fetch = jest.fn().mockResolvedValue(item);
      await expect(transport(fetch)('session', { reader, bound: bind(), key })).rejects.toThrow();
      expect(fetch).toHaveBeenCalledTimes(1);
    }
  });

  it('keeps an unknown outcome available for manual lookup and accepts explicit pending only', async () => {
    const pending = { ...wire, lines: entries.map(row => ({ ...row, count: null })) };
    const fetch = jest.fn().mockRejectedValueOnce(new Error('private')).mockResolvedValueOnce(response(pending));
    const read = transport(fetch);
    const lookup = { reader, bound: bind(), key };
    await expect(read('session', lookup)).rejects.toMatchObject({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    expect(fetch).toHaveBeenCalledTimes(1);
    const result = await read('session', lookup);
    expect(result.lines.map(row => row.count)).toEqual([null, null]);
    expect(fetch.mock.calls[0]).toEqual(fetch.mock.calls[1]);
  });

  it('checks the original command on both sides of a single history read, even after close', async () => {
    const lookup = bind();
    const source = jest.fn(async () => counted);
    const result = await readCourierRemittanceHistory(lookup, reader, key, source);
    expect(source).toHaveBeenCalledTimes(1);
    expect(source).toHaveBeenCalledWith(lookup(reader, key));
    expect(result.lines).toEqual([{ ...first, dueVnd: a.dueVnd }, { ...second, dueVnd: b.dueVnd }]);
    expect(Object.isFrozen(result.lines[0].count)).toBe(true);
    expect(result).not.toHaveProperty('settled');
  });

  it('preserves a verified pending count and rejects missing, partial or mixed count receipts', async () => {
    const lines = counted.lines.map(row => ({ ...row, count: null }));
    const pending = await readCourierRemittanceHistory(bind(), reader, key, async () => ({ ...counted, lines }));
    expect(pending.lines.map(row => row.count)).toEqual([null, null]);
    for (const changed of [[first, lines[0]], [first, first], [second],
      [first, { ...second, count: undefined }], [first, { ...second, count: { ...second.count, receiptId: id(94) } }],
      [first, { ...second, count: { ...second.count, countedAt: '2026-12-17T12:00:01Z' } }]]) {
      await expect(readCourierRemittanceHistory(bind(), reader, key,
        async () => ({ ...counted, lines: changed as typeof counted.lines }))).rejects.toThrow();
    }
  });

  it('denies wrong assignment lineage, reallocated due, altered declaration or inconsistent Finance amounts', async () => {
    for (const reviewed of [{ ...selection, stationId: id(77) }, { ...selection, shiftAssignmentVersion: 1 },
      { ...selection, items: [{ ...a, assignmentVersion: 10 }, b] },
      { ...selection, items: [{ ...a, dueVnd: 120000 }, { ...b, dueVnd: 55000 }] }]) {
      await expect(readCourierRemittanceHistory(bind(), reader, key, async () => ({ ...counted, reviewed }))).rejects.toThrow();
    }
    for (const line of [{ ...first, declaredVnd: 99999 }, ...[
      { countedVnd: 0 }, { acceptedVnd: 115999 }, { outstandingVnd: 0 }, { excessVnd: 9000 }, { discrepancy: false },
      { countedAt: '2026-12-17T12:00:00.000000001Z' },
    ].map(change => ({ ...first, count: { ...first.count, ...change } }))]) {
      await expect(readCourierRemittanceHistory(bind(), reader, key,
        async () => ({ ...counted, lines: [line, second] }))).rejects.toThrow();
    }
  });

  it('rejects a late reply after revocation and never retries an unavailable history read', async () => {
    let current = true;
    const lookup = bind(() => current);
    const read = jest.fn(async () => { current = false; return counted; });
    await expect(readCourierRemittanceHistory(lookup, reader, key, read)).rejects.toThrow();
    current = true;
    await expect(readCourierRemittanceHistory(lookup, reader, key, read)).rejects.toThrow();
    expect(read).toHaveBeenCalledTimes(1);
    const failed = jest.fn(async () => { throw new Error('unavailable'); });
    await expect(readCourierRemittanceHistory(bind(), reader, id(33), failed)).rejects.toThrow();
    expect(failed).not.toHaveBeenCalled();
    await expect(readCourierRemittanceHistory(bind(), reader, key, failed)).rejects.toThrow();
    expect(failed).toHaveBeenCalledTimes(1);
  });

  it('requires explicit opening and independent submission admission before binding the command', () => {
    const review = reviewCourierRemittance(scope, selection, entries);
    const assigned = { ...selectionScope, closed: false, canCollectCod: true };
    const forged = { ...selection, cashierOpened: true, submitAuthorized: true };
    for (const current of [assigned, { ...scope, cashierOpened: false }, { ...scope, submitAuthorized: false },
      { ...scope, cashierOpened: 1 }, { ...scope, submitAuthorized: 'true' }]) {
      const incoming = JSON.parse(JSON.stringify(current));
      expect(() => recheckCourierRemittance(review, incoming, forged)).toThrow(unavailable);
      expect(() => bindRemittanceOriginal(origin, key, review, incoming, forged, active)).toThrow(unavailable);
    }
  });

  it('requires a new review after reassignment and keeps the original lookup separate from new submissions', () => {
    const oldReview = reviewCourierRemittance(scope, selection, entries);
    const lookup = bind();
    const changed = { ...scope, shiftAssignmentVersion: 12, cashierOpened: false };
    const fresh = { ...selection, shiftAssignmentVersion: 12 };
    const nextReview = reviewCourierRemittance(changed, fresh, entries);
    expect(() => bindRemittanceOriginal(origin, key, nextReview, changed, fresh, active)).toThrow(unavailable);
    const opened = { ...changed, cashierOpened: true };
    expect(() => bindRemittanceOriginal(origin, key, oldReview, opened, fresh, active)).toThrow(unavailable);
    const nextKey = id(83);
    const next = bindRemittanceOriginal(origin, nextKey, nextReview, opened, fresh, active);
    expect(next(reader, nextKey).reviewed).toEqual(fresh);
    expect(lookup(reader, key).reviewed).toEqual(selection);
  });

  it('preserves separate desk and delivery versions and each declared amount after the shift closes', () => {
    const fromServer = { ...selection, items: [{ ...b }, { ...a }] };
    const form = entries.map(line => ({ ...line }));
    const lookup = bindRemittanceOriginal(origin, key, reviewCourierRemittance(scope, selection, form),
      scope, fromServer, active);
    form[0].declaredVnd = 0;
    fromServer.items[0].dueVnd = 0;
    fromServer.shiftVersion++;
    const afterClose = { ...reader, shiftVersion: scope.shiftVersion + 1, shiftAssignmentVersion: 12 };
    const original = lookup(afterClose, key);
    expect(original).toEqual({ originalKey: key, reviewed: { ...selectionScope, items: [b, a] }, submitted: entries });
    expect(lookup(reader, key)).toBe(original);
    for (const value of [original, original.reviewed, original.reviewed.items, ...original.reviewed.items,
      original.submitted, ...original.submitted]) expect(Object.isFrozen(value)).toBe(true);
    expect(JSON.stringify(lookup)).toBeUndefined();
  });

  it('rejects substituted lookup keys, Stations, Couriers and origins without exposing the request', () => {
    const lookup = bind();
    for (const change of [{ origin: origin + ':9443' }, { courierId: id(71) }, { stationId: id(72) }]) {
      expect(() => lookup({ ...reader, ...change }, key)).toThrow('REMITTANCE_ORIGINAL_UNAVAILABLE');
    }
    expect(() => lookup(reader, id(32))).toThrow('REMITTANCE_ORIGINAL_UNAVAILABLE');
    expect(lookup(reader, key).submitted.map(row => row.declaredVnd)).toEqual([100000, 75000]);
  });

  it('cannot reuse the old lookup on logout and login by the same Courier', () => {
    let valid = true;
    const lookup = bind(() => valid);
    valid = false;
    expect(() => lookup(reader, key)).toThrow('REMITTANCE_ORIGINAL_UNAVAILABLE');
    valid = true;
    expect(() => lookup(reader, key)).toThrow('REMITTANCE_ORIGINAL_UNAVAILABLE');
    expect(() => bind(() => false)).toThrow('REMITTANCE_ORIGINAL_UNAVAILABLE');
  });

  it('requires a valid key and a fresh matching selection before binding', () => {
    const review = reviewCourierRemittance(scope, selection, entries);
    for (const invalid of ['', '00000000-0000-0000-0000-000000000000', key + ' ']) {
      expect(() => bindRemittanceOriginal(origin, invalid, review, scope, selection, active))
        .toThrow('REMITTANCE_ORIGINAL_UNAVAILABLE');
    }
    for (const changed of [{ items: [a] }, { shiftVersion: 5 }, { shiftAssignmentVersion: 12 },
      { items: [{ ...a, dueVnd: 50000 }, { ...b, dueVnd: 125000 }] }]) {
      expect(() => bindRemittanceOriginal(origin, key, review, scope, { ...selection, ...changed }, active))
        .toThrow(unavailable);
    }
    expect(() => bindRemittanceOriginal('http://courier.example.invalid', key, review, scope, selection, active))
      .toThrow();
  });
});
