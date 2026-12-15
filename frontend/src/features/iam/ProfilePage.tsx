import React from 'react';
import { Link } from 'react-router-dom';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { useAuth } from './AuthContext';
import { ROLE_LABELS } from './authTypes';

export function ProfilePage(): React.JSX.Element {
  const { user } = useAuth();
  if (!user) return <></>;

  return (
    <div className="max-w-2xl space-y-6">
      <Card>
        <CardHeader>
          <div className="flex items-center justify-between">
            <div>
              <CardTitle>{user.fullName}</CardTitle>
              <CardDescription>{user.email ?? user.employeeCode}</CardDescription>
            </div>
            <Badge>{ROLE_LABELS[user.role]}</Badge>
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
    </div>
  );
}
