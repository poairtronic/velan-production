export const PM_DISPOSITION_TYPES = [
  'CONTINUE',
  'ACCEPT_AS_IS',
  'EXTRA_PROCESS',
  'RETURN',
  'REJECT_AND_RESTART',
] as const;

export type PmDispositionType = (typeof PM_DISPOSITION_TYPES)[number];

export const TOLERANCE_FLAGS = ['STATIC_MISMATCH', 'OUT_OF_TOLERANCE'] as const;
export type ToleranceFlag = (typeof TOLERANCE_FLAGS)[number];
