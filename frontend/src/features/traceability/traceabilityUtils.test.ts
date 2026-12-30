import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { filterSteps, formatIst, paramHasIssue, stepHasIssue } from './traceabilityUtils.ts';

const baseParam = {
  stepParameterId: 'p-1',
  paramOrder: 1,
  code: 'DIA',
  name: 'Diameter',
  description: null,
  kind: 'DYNAMIC',
  dataType: 'NUMERIC',
  unit: 'mm',
  hasDynamicSpec: true,
  targetValue: 10,
  minValue: 9.9,
  maxValue: 10.1,
  expectedDisplay: 'Target 10 mm [Min 9.9 – Max 10.1]',
  operatorStatus: 'SUBMITTED',
  operatorValue: '10.0 mm',
  operatorResult: 'PASS',
  operatorFileId: null,
  operatorFileName: null,
  operatorSubmittedBy: 'Ravi',
  operatorSubmittedAt: '2026-12-30T04:00:00Z',
  operatorOot: false,
  qcStatus: 'SUBMITTED',
  qcValue: '10.0 mm',
  qcResult: 'PASS',
  qcFileId: null,
  qcFileName: null,
  qcRecordedBy: 'Priya',
  qcRecordedAt: '2026-12-30T05:00:00Z',
};

const baseStep = {
  snapshotStepId: 's-1',
  stepOrder: 1,
  nodeType: 'OPERATION',
  operationName: 'Turning',
  operationCode: 'OP10',
  operationKind: 'IN_HOUSE',
  isExtraProcess: false,
  isPieceScopedAdhoc: false,
  isUpcoming: false,
  pieceOperationId: 'po-1',
  attemptNo: 1,
  status: 'PASSED',
  routeType: 'IN_HOUSE',
  operatorName: 'Ravi',
  machineName: 'CNC-1',
  startedAt: '2026-12-30T04:00:00Z',
  completedAt: '2026-12-30T04:30:00Z',
  qcInspectorName: 'Priya',
  qcDecision: 'PASSED',
  qcNotes: null,
  qcInspectedAt: '2026-12-30T05:00:00Z',
  vendorName: null,
  vendorDcNumber: null,
  vendorDcStatus: null,
  vendorVerdict: null,
  vendorApplyStatus: null,
  vendorDiffersFromRm: false,
  vendorRemark: null,
  parameters: [baseParam],
  exceptions: [],
  reworkCycles: [],
};

describe('traceabilityUtils', () => {
  it('formats timestamps in IST', () => {
    const out = formatIst('2026-12-30T04:30:00Z');
    assert.ok(out.includes('IST'));
    assert.ok(out.includes('10:00'));
    assert.equal(formatIst(null), '—');
  });

  it('flags OOT and FAIL parameters cleanly', () => {
    assert.equal(paramHasIssue(baseParam), false);
    assert.equal(paramHasIssue({ ...baseParam, operatorOot: true }), true);
    assert.equal(paramHasIssue({ ...baseParam, qcResult: 'FAIL' }), true);
  });

  it('filters steps by ALL, ISSUES, and HIDE_UPCOMING', () => {
    const clean = { ...baseStep, snapshotStepId: 's-clean' };
    const failed = { ...baseStep, snapshotStepId: 's-fail', status: 'FAILED' };
    const upcoming = { ...baseStep, snapshotStepId: 's-up', isUpcoming: true, status: 'UPCOMING', parameters: [] };
    const adhoc = { ...baseStep, snapshotStepId: 's-adhoc', isPieceScopedAdhoc: true };
    const steps = [clean, failed, adhoc, upcoming];

    assert.equal(stepHasIssue(clean), false);
    assert.equal(stepHasIssue(failed), true);
    assert.equal(stepHasIssue(adhoc), true);
    assert.equal(filterSteps(steps, 'ALL').length, 4);
    assert.deepEqual(filterSteps(steps, 'ISSUES').map((s) => s.snapshotStepId), ['s-fail', 's-adhoc']);
    assert.deepEqual(filterSteps(steps, 'HIDE_UPCOMING').map((s) => s.snapshotStepId), ['s-clean', 's-fail', 's-adhoc']);
  });
});
