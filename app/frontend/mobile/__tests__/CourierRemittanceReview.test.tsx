import { reviewCourierRemittance, recheckCourierRemittance } from '../src/features/delivery/courierRemittanceReview';

const id = (n: number) => '00000000-0000-4000-8000-' + String(n).padStart(12, '0');
const scope = { courierId: id(1), stationId: id(2), shiftId: id(3), shiftVersion: 4,
  shiftAssignmentId: id(10), shiftAssignmentVersion: 11 };
const a = { collectionId: id(4), assignmentVersion: 2, dueVnd: 125000 };
const b = { collectionId: id(5), assignmentVersion: 7, dueVnd: 50000 };
const selection = { ...scope, items: [a, b] };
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
      expect(review).toMatchObject(scope);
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
