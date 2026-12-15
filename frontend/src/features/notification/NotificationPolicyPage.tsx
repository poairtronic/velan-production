import React, { useState } from 'react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface PolicyRule {
  eventType: string;
  inApp: boolean;
  email: boolean;
  priority: 'HIGH' | 'MEDIUM' | 'LOW';
}

const INITIAL_RULES: PolicyRule[] = [
  { eventType: 'RECONCILIATION_HIGH_MISMATCH', inApp: true, email: false, priority: 'HIGH' },
  { eventType: 'QC_EXCEPTION_RAISED', inApp: true, email: true, priority: 'HIGH' },
  { eventType: 'RM_SC_REVISION_PROPOSED', inApp: true, email: true, priority: 'MEDIUM' },
  { eventType: 'DAILY_9AM_REPORT', inApp: false, email: true, priority: 'LOW' },
];

export function NotificationPolicyPage(): React.JSX.Element {
  const [rules, setRules] = useState<PolicyRule[]>(INITIAL_RULES);

  const toggleInApp = (eventType: string): void => {
    setRules((prev) =>
      prev.map((r) => (r.eventType === eventType ? { ...r, inApp: !r.inApp } : r))
    );
  };

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Notification Policy</h1>
        <p className="text-sm text-text-secondary">
          Admin-managed in-app &amp; email notification rules (`NotificationPolicyController`).
        </p>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Event Rules</CardTitle>
          <CardDescription>Configure delivery channels per event type.</CardDescription>
        </CardHeader>
        <CardContent>
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                  <th className="px-3 py-2.5">Event Type</th>
                  <th className="px-3 py-2.5">Priority</th>
                  <th className="px-3 py-2.5">In-App</th>
                  <th className="px-3 py-2.5">Email</th>
                  <th className="px-3 py-2.5 text-right">Action</th>
                </tr>
              </thead>
              <tbody>
                {rules.map((r) => (
                  <tr key={r.eventType} className="border-b border-border-subtle">
                    <td className="px-3 py-2.5 font-mono text-xs">{r.eventType}</td>
                    <td className="px-3 py-2.5">
                      <Badge variant={r.priority === 'HIGH' ? 'destructive' : 'secondary'}>
                        {r.priority}
                      </Badge>
                    </td>
                    <td className="px-3 py-2.5">{r.inApp ? 'Enabled' : 'Off'}</td>
                    <td className="px-3 py-2.5">{r.email ? 'Enabled' : 'Off'}</td>
                    <td className="px-3 py-2.5 text-right">
                      <Button variant="outline" size="sm" onClick={() => toggleInApp(r.eventType)}>
                        Toggle In-App
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </CardContent>
      </Card>
    </div>
  );
}
