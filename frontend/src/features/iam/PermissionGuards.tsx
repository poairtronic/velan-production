import React from 'react';
import { usePermission } from '@/features/iam/AuthContext';
import type { PermissionCode } from '@/lib/constants/permissions';

export function PermissionGate({
  code,
  fallback = null,
  children,
}: {
  code: PermissionCode | string;
  fallback?: React.ReactNode;
  children: React.ReactNode;
}): React.ReactNode {
  const allowed = usePermission(code);
  return allowed ? children : fallback;
}

export function RequirePermission({
  code,
  children,
}: {
  code: PermissionCode | string;
  children: React.ReactNode;
}): React.JSX.Element {
  const allowed = usePermission(code);
  if (!allowed) {
    return (
      <div className="p-8 text-center">
        <h2 className="text-lg font-semibold text-error">403 — Access Denied</h2>
        <p className="mt-1 text-sm text-on-surface-variant">
          You do not have permission ({code}) to view this page.
        </p>
      </div>
    );
  }
  return <>{children}</>;
}
