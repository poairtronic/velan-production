import React, { useState } from 'react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Alert } from '@/components/ui/alert';
import { env } from '@/lib/env';
import { getAccessToken } from '@/lib/api/client';

export function ReportsPage(): React.JSX.Element {
  const [error, setError] = useState<string | null>(null);
  const [downloading, setDownloading] = useState<string | null>(null);

  const downloadReport = async (endpoint: string, filename: string): Promise<void> => {
    setError(null);
    setDownloading(filename);
    try {
      const token = getAccessToken();
      const res = await fetch(`${env.apiBaseUrl}${endpoint}`, {
        headers: token ? { Authorization: `Bearer ${token}` } : {},
      });
      if (!res.ok) throw new Error(`Export failed (${res.status})`);
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = filename;
      a.click();
      URL.revokeObjectURL(url);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to download report');
    } finally {
      setDownloading(null);
    }
  };

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Reports &amp; Daily 9 AM Export</h1>
        <p className="text-sm text-text-secondary">
          Role-controlled Excel exports (`ReportExportController`).
        </p>
      </div>

      {error && <Alert variant="destructive">{error}</Alert>}

      <div className="grid gap-4 md:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle>Daily 9 AM Production Report</CardTitle>
            <CardDescription>Full shop-floor progress, waiting queue, and turnaround summary.</CardDescription>
          </CardHeader>
          <CardContent>
            <Button
              disabled={downloading !== null}
              onClick={() => downloadReport('/api/v1/reports/daily-9am/export', 'daily-9am-report.xlsx')}
            >
              {downloading === 'daily-9am-report.xlsx' ? 'Downloading...' : 'Download Excel'}
            </Button>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>QC &amp; Out-of-Tolerance Export</CardTitle>
            <CardDescription>Inspections, NCR dispositions, and ECR outbox status.</CardDescription>
          </CardHeader>
          <CardContent>
            <Button
              variant="outline"
              disabled={downloading !== null}
              onClick={() => downloadReport('/api/v1/reports/qc-exceptions/export', 'qc-exceptions.xlsx')}
            >
              {downloading === 'qc-exceptions.xlsx' ? 'Downloading...' : 'Download Excel'}
            </Button>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
