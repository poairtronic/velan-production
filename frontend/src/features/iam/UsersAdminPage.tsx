import React, { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { ROLE_LABELS, type SystemRole } from './authTypes';

interface UserRow {
  id: string;
  username: string;
  fullName: string;
  email: string;
  role: SystemRole;
  departmentName?: string;
  active: boolean;
}

export function UsersAdminPage(): React.JSX.Element {
  const [search, setSearch] = useState('');
  const { data: users = [], isLoading } = useQuery({
    queryKey: ['iam', 'users'],
    queryFn: () => apiRequest<UserRow[]>('/api/v1/users'),
  });

  const filtered = users.filter(
    (u) =>
      u.fullName.toLowerCase().includes(search.toLowerCase()) ||
      u.username.toLowerCase().includes(search.toLowerCase()) ||
      u.role.toLowerCase().includes(search.toLowerCase())
  );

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
                    <td className="px-3 py-2.5 font-medium">{u.fullName}</td>
                    <td className="px-3 py-2.5 text-text-secondary">{u.username}</td>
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
