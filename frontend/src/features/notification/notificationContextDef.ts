import { createContext } from 'react';

export const NOTIFICATION_QUERY_KEYS = {
  all: ['notifications'] as const,
  unreadCount: ['notifications', 'unread-count'] as const,
  inbox: ['notifications', 'inbox'] as const,
};

export interface NotificationContextValue {
  unreadCount: number;
  unreadLoading: boolean;
  sseConnected: boolean;
  drawerOpen: boolean;
  openDrawer: () => void;
  closeDrawer: () => void;
  toggleDrawer: () => void;
  invalidateNotifications: () => Promise<void>;
}

const CONTEXT_KEY = Symbol.for('velan.notification.context');
const globalStore = globalThis as Record<symbol, ReturnType<typeof createContext<NotificationContextValue | null>> | undefined>;

export const NotificationContext =
  globalStore[CONTEXT_KEY] ??
  (globalStore[CONTEXT_KEY] = createContext<NotificationContextValue | null>(null));
