export interface FirstLoadAsset {
  asset: string;
  bytes: number;
}

export interface FirstLoadGraphResult {
  assets: string[];
  report: FirstLoadAsset[];
  totalBytes: number;
  entryPreloads: string[];
}

export function firstLoadGraph(distDir: string): FirstLoadGraphResult;
