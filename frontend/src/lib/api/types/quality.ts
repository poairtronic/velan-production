import type { PmDispositionType } from '@/lib/constants/enums';

export interface DispositionRequest {
  disposition: PmDispositionType;
  reason: string;
  expectedVersion: number;
}
