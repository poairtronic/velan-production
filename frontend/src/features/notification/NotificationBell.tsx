import React from 'react';
import { Bell } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { useAuth } from '@/features/iam/AuthContext';
import { Button } from '@/components/ui/button';

interface NotificationSummary {
  unreadCount: number;
}

export function NotificationBell(): React.JSX.Element {
  const { isAuthenticated } = useAuth();

  const { data } = useQuery({
    queryKey: ['notifications', 'unread'],
    queryFn: () => apiRequest<NotificationSummary>('/api/v1/notifications/unread-count'),
    enabled: isAuthenticated,
    refetchInterval: 30_000,
  });

  const count = data?.unreadCount ?? 0;

  return (
    <Button variant="ghost" size="icon" title="Notifications" className="relative">
      <Bell className="h-4 w-4" />
      {count > 0 && (
        <span className="absolute -right-0.5 -top-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-error px-1 text-[10px] font-bold text-white">
          {count}
        </span>
      )}
    </Button>
  );
}
