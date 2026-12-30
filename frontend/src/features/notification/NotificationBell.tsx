import React from 'react';
import { Bell } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { useNotifications } from './NotificationContext';

export function NotificationBell(): React.JSX.Element {
  const { unreadCount, openDrawer } = useNotifications();

  return (
    <Button
      variant="ghost"
      size="icon"
      title="Notifications"
      aria-label="Open notifications"
      onClick={openDrawer}
      className="relative"
    >
      <Bell className="h-4 w-4" />
      {unreadCount > 0 && (
        <span className="absolute -right-0.5 -top-0.5 flex h-4 min-w-4 items-center justify-center rounded-full bg-error px-1 text-[10px] font-bold text-white">
          {unreadCount > 99 ? '99+' : unreadCount}
        </span>
      )}
    </Button>
  );
}
