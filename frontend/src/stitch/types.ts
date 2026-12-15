export interface StitchScreenDef {
  readonly id: string;
  readonly route: string;
  readonly standaloneShell: boolean;
  readonly exposedFunctions: readonly string[];
  readonly html: string;
  readonly script: string;
}