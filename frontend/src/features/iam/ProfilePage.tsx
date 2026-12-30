import React from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { notificationApi } from '@/lib/api/types/notification';
import { useAuth } from './AuthContext';

export function ProfilePage(): React.JSX.Element {
  const { user } = useAuth();

  const alertSettingsQuery = useQuery({
    queryKey: ['notifications', 'my-settings'],
    queryFn: () => notificationApi.mySettings(),
    enabled: Boolean(user),
  });

  if (!user) return <></>;

  const settings = alertSettingsQuery.data ?? [];

  return (
    <div className="p-6 max-w-3xl space-y-6">
      <Card>
        <CardHeader>
          <div className="flex items-center justify-between">
            <div>
              <CardTitle>{user.fullName}</CardTitle>
              <CardDescription>{user.email ?? user.employeeCode}</CardDescription>
            </div>
            <Badge>{user.roles.join(', ')}</Badge>
          </div>
        </CardHeader>
        <CardContent className="space-y-3 text-sm">
          <div className="flex justify-between border-b border-border-subtle pb-2">
            <span className="text-text-secondary">Employee Code</span>
            <span className="font-medium">{user.employeeCode || user.username}</span>
          </div>
          <div className="flex justify-between border-b border-border-subtle pb-2">
            <span className="text-text-secondary">Department</span>
            <span className="font-medium">{user.departmentName ?? '—'}</span>
          </div>
          <div className="flex justify-between pb-2">
            <span className="text-text-secondary">Section</span>
            <span className="font-medium">{user.sectionName ?? '—'}</span>
          </div>
          <div className="pt-2">
            <Link to="/change-password">
              <Button variant="outline" size="sm">Change Password</Button>
            </Link>
          </div>
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>My Alert Settings</CardTitle>
          <CardDescription>
            Read-only summary of your effective in-app and email notifications. Only Administrators
            can modify role policy or per-user overrides.
          </CardDescription>
        </CardHeader>
        <CardContent>
          {alertSettingsQuery.isLoading ? (
            <div className="text-sm text-text-secondary">Loading alert settings...</div>
          ) : alertSettingsQuery.isError ? (
            <div className="text-sm text-error">
              {alertSettingsQuery.error instanceof Error
                ? alertSettingsQuery.error.message
                : 'Failed to load alert settings'}
            </div>
          ) : settings.length === 0 ? (
            <div className="text-sm text-text-secondary">No notification rules configured.</div>
          ) : (
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-border-subtle text-xs">
                <thead>
                  <tr className="text-left text-text-secondary">
                    <th className="py-2 pr-3 font-semibold">Event</th>
                    <th className="py-2 pr-3 font-semibold">In-App Status</th>
                    <th className="py-2 pr-3 font-semibold">Priority</th>
                    <th className="py-2 font-semibold">Email</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-border-subtle">
                  {settings.map((s) => (
                    <tr key={s.eventType}>
                      <td className="py-2 pr-3 font-mono">{s.eventType}</td>
                      <td className="py-2 pr-3">
                        {s.effectiveEnabled ? (
                          <span className="px-2 py-0.5 rounded bg-emerald-100 text-emerald-800 font-semibold">
                            ENABLED{s.overridden ? ' (Override)' : ''}
                          </span>
                        ) : (
                          <span className="px-2 py-0.5 rounded bg-slate-100 text-slate-600 font-semibold">
                            {s.overridden ? 'MUTED BY ADMIN' : 'OFF FOR ROLE'}
                          </span>
                        )}
                      </td>
                      <td className="py-2 pr-3 font-mono">{s.priority}</td>
                      <td className="py-2">
                        {s.effectiveEnabled && s.emailEnabled ? 'ON' : 'OFF'}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
