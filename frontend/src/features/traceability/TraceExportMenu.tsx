import React, { useState } from 'react';
import { ApiError, NetworkError } from '@/lib/api/client';
import { traceabilityApi, type TraceExportFormat, type TraceExportScope } from '@/lib/api/traceability';

interface TraceExportMenuProps {
  scope: TraceExportScope;
  id: string;
  label?: string;
  fallbackFilename: string;
}

const FORMATS: { key: TraceExportFormat; text: string; icon: string }[] = [
  { key: 'xlsx', text: 'Excel', icon: 'table_view' },
  { key: 'csv', text: 'CSV', icon: 'description' },
  { key: 'pdf', text: 'PDF', icon: 'picture_as_pdf' },
];

export function TraceExportMenu({
  scope,
  id,
  label = 'Export',
  fallbackFilename,
}: TraceExportMenuProps): React.JSX.Element {
  const [busyFormat, setBusyFormat] = useState<TraceExportFormat | null>(null);
  const [error, setError] = useState<string | null>(null);

  const handleExport = async (format: TraceExportFormat): Promise<void> => {
    setBusyFormat(format);
    setError(null);
    try {
      await traceabilityApi.downloadExport(scope, id, format, fallbackFilename);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else if (err instanceof ApiError) setError(err.message);
      else setError(`Failed to export ${format.toUpperCase()}`);
    } finally {
      setBusyFormat(null);
    }
  };

  return (
    <div className="flex flex-col items-end gap-1">
      <div className="inline-flex flex-wrap items-center gap-1.5">
        <span className="text-[11px] font-semibold uppercase tracking-wide text-on-surface-variant mr-1">
          {label}:
        </span>
        {FORMATS.map((f) => {
          const isBusy = busyFormat === f.key;
          return (
            <button
              key={f.key}
              type="button"
              disabled={busyFormat !== null}
              onClick={() => void handleExport(f.key)}
              className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg border border-outline-variant/50 bg-surface-container-lowest hover:bg-surface-container-low text-xs font-semibold text-on-surface disabled:opacity-50 transition-colors"
            >
              <span className="material-symbols-outlined text-[15px]">
                {isBusy ? 'progress_activity' : f.icon}
              </span>
              <span>{isBusy ? 'Exporting...' : f.text}</span>
            </button>
          );
        })}
      </div>
      {error && (
        <span className="text-[11px] font-medium text-rose-700" role="alert">
          {error}
        </span>
      )}
    </div>
  );
}
