import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest, unwrapList, type PageResult } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface ProcessTemplate {
  id?: string;
  code: string;
  name: string;
  status: string;
  stepCount?: number;
  steps?: string[];
}

export function ProcessTemplatesPage(): React.JSX.Element {
  const { data, isLoading } = useQuery({
    queryKey: ['engineering', 'process-templates'],
    queryFn: () => apiRequest<ProcessTemplate[] | PageResult<ProcessTemplate>>('/api/v1/process-templates'),
  });
  const templates = unwrapList(data);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Process Templates &amp; Flow Builder</h1>
          <p className="text-sm text-text-secondary">
            5-step operation sequence templates (`ProcessTemplateController`) &amp; tolerance inputs.
          </p>
        </div>
        <Button>New Template</Button>
      </div>

      {isLoading && <p className="text-sm text-text-secondary">Loading templates...</p>}

      <div className="grid gap-4 md:grid-cols-2">
        {templates.map((t) => (
          <Card key={t.id ?? t.code}>
            <CardHeader>
              <div className="flex items-center justify-between">
                <CardTitle>{t.name}</CardTitle>
                <Badge variant={t.status === 'ACTIVE' ? 'success' : 'secondary'}>{t.status}</Badge>
              </div>
              <CardDescription className="font-mono text-xs">{t.code}</CardDescription>
            </CardHeader>
            <CardContent>
              {t.steps && t.steps.length > 0 ? (
                <div className="flex flex-wrap items-center gap-1.5">
                  {t.steps.map((step, idx) => (
                    <React.Fragment key={`${t.code}-${idx}`}>
                      <Badge variant="outline">{step}</Badge>
                      {idx < (t.steps?.length ?? 0) - 1 && (
                        <span className="text-xs text-text-muted">→</span>
                      )}
                    </React.Fragment>
                  ))}
                </div>
              ) : (
                <p className="text-xs text-text-secondary">{t.stepCount ?? 0} operation steps</p>
              )}
            </CardContent>
          </Card>
        ))}
      </div>
    </div>
  );
}
