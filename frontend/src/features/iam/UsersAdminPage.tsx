import React, { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest, unwrapList, type PageResult } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { ROLE_LABELS, type SystemRole } from './authTypes';

interface UserRow {
  id: string;
  login?: string;
  username?: string;
  name?: string;
  fullName?: string;
  email?: string;
  role: SystemRole;
  departmentName?: string;
  active: boolean;
}

export function UsersAdminPage(): React.JSX.Element {
  const [search, setSearch] = useState('');
  const { data, isLoading } = useQuery({
    queryKey: ['iam', 'users'],
    queryFn: () => apiRequest<UserRow[] | PageResult<UserRow>>('/api/v1/users'),
  });

  const users = unwrapList(data);

  const filtered = users.filter((u) => {
    const displayName = (u.name ?? u.fullName ?? '').toLowerCase();
    const displayLogin = (u.login ?? u.username ?? '').toLowerCase();
    const roleText = (u.role ?? '').toLowerCase();
    const q = search.toLowerCase();
    return displayName.includes(q) || displayLogin.includes(q) || roleText.includes(q);
  });

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Users &amp; Access</h1>
          <p className="text-sm text-text-secondary">Manage shop-floor user accounts (`UserController`).</p>
        </div>
        <div className="flex items-center gap-2">
          <Input
            placeholder="Search users..."
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            className="w-60"
          />
          <Button>Add User</Button>
        </div>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>User Directory</CardTitle>
          <CardDescription>{isLoading ? 'Loading users...' : `${filtered.length} users`}</CardDescription>
        </CardHeader>
        <CardContent>
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                  <th className="px-3 py-2.5">Name</th>
                  <th className="px-3 py-2.5">Username</th>
                  <th className="px-3 py-2.5">Role</th>
                  <th className="px-3 py-2.5">Department</th>
                  <th className="px-3 py-2.5">Status</th>
                </tr>
              </thead>
              <tbody>
                {filtered.map((u) => (
                  <tr key={u.id} className="border-b border-border-subtle">
                    <td className="px-3 py-2.5 font-medium">{u.name ?? u.fullName ?? '—'}</td>
                    <td className="px-3 py-2.5 text-text-secondary">{u.login ?? u.username ?? '—'}</td>
                    <td className="px-3 py-2.5">
                      <Badge variant="secondary">{ROLE_LABELS[u.role] ?? u.role}</Badge>
                    </td>
                    <td className="px-3 py-2.5 text-text-secondary">{u.departmentName ?? '—'}</td>
                    <td className="px-3 py-2.5">
                      <Badge variant={u.active ? 'success' : 'destructive'}>
                        {u.active ? 'Active' : 'Disabled'}
                      </Badge>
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
