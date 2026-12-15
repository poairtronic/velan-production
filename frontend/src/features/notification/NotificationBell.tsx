import React, { useEffect, useState } from 'react';
import { Bell } from 'lucide-react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { apiRequest, getAccessToken } from '@/lib/api/client';
import { env } from '@/lib/env';
import { Button } from '@/components/ui/button';

interface NotificationSummary {
  unreadCount: number;
}

export function NotificationBell(): React.JSX.Element {
  const qc = useQueryClient();
  const [liveCount, setLiveCount] = useState<number | null>(null);

  const { data } = useQuery({
    queryKey: ['notifications', 'unread'],
    queryFn: () => apiRequest<NotificationSummary>('/api/v1/notifications/inbox/unread-count'),
  });

  useEffect(() => {
    const token = getAccessToken();
    if (!token) return;
    const es = new EventSource(`${env.apiBaseUrl}/api/v1/notifications/stream?token=${encodeURIComponent(token)}`);
    es.onmessage = () => {
      setLiveCount((c) => (c ?? data?.unreadCount ?? 0) + 1);
      qc.invalidateQueries({ queryKey: ['notifications', 'unread'] });
    };
    return () => es.close();
  }, [data?.unreadCount, qc]);

  const count = liveCount ?? data?.unreadCount ?? 0;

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
