import React, { useCallback, useContext, useEffect, useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '@/lib/api/client';
import { notificationApi } from '@/lib/api/types/notification';
import { useAuth } from '@/features/iam/AuthContext';
import {
  NOTIFICATION_QUERY_KEYS,
  NotificationContext,
  type NotificationContextValue,
} from './notificationContextDef';

export { NOTIFICATION_QUERY_KEYS, type NotificationContextValue };

const POLL_INTERVAL_MS = 30_000;
const SSE_INITIAL_RETRY_MS = 3_000;
const SSE_MAX_RETRY_MS = 60_000;
const SSE_MAX_CONSECUTIVE_FAILURES = 5;

export function NotificationProvider({
  children,
}: {
  children: React.ReactNode;
}): React.JSX.Element {
  const { isAuthenticated } = useAuth();
  const queryClient = useQueryClient();
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [sseConnected, setSseConnected] = useState(false);

  const unreadQuery = useQuery({
    queryKey: NOTIFICATION_QUERY_KEYS.unreadCount,
    queryFn: () => notificationApi.unreadCount(),
    enabled: isAuthenticated,
    refetchInterval: POLL_INTERVAL_MS,
    refetchOnWindowFocus: true,
    staleTime: 10_000,
  });

  const invalidateNotifications = useCallback(async (): Promise<void> => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: NOTIFICATION_QUERY_KEYS.unreadCount }),
      queryClient.invalidateQueries({ queryKey: NOTIFICATION_QUERY_KEYS.inbox }),
    ]);
  }, [queryClient]);

  // Reset drawer state when user logs out.
  useEffect(() => {
    if (!isAuthenticated) {
      setDrawerOpen(false);
      setSseConnected(false);
    }
  }, [isAuthenticated]);

  // Optional SSE subscription for instant refresh; 30s polling stays active as fallback.
  useEffect(() => {
    if (!isAuthenticated || typeof EventSource === 'undefined') {
      setSseConnected(false);
      return;
    }

    let cancelled = false;
    let eventSource: EventSource | null = null;
    let reconnectTimer: number | null = null;
    let retryDelay = SSE_INITIAL_RETRY_MS;
    let failures = 0;

    const cleanupStream = (): void => {
      if (eventSource) {
        eventSource.close();
        eventSource = null;
      }
      setSseConnected(false);
    };

    const scheduleReconnect = (): void => {
      if (cancelled) return;
      failures += 1;
      if (failures >= SSE_MAX_CONSECUTIVE_FAILURES) {
        // Fall back silently to 30s polling.
        return;
      }
      if (reconnectTimer !== null) {
        window.clearTimeout(reconnectTimer);
      }
      reconnectTimer = window.setTimeout(() => {
        void connect();
      }, retryDelay);
      retryDelay = Math.min(retryDelay * 2, SSE_MAX_RETRY_MS);
    };

    const connect = async (): Promise<void> => {
      if (cancelled) return;
      try {
        const { ticket } = await notificationApi.streamTicket();
        if (cancelled || !ticket) return;

        cleanupStream();
        const es = new EventSource(notificationApi.streamUrl(ticket));
        eventSource = es;

        es.addEventListener('connected', () => {
          if (cancelled) return;
          failures = 0;
          retryDelay = SSE_INITIAL_RETRY_MS;
          setSseConnected(true);
        });

        es.addEventListener('unread-changed', () => {
          if (cancelled) return;
          void queryClient.invalidateQueries({ queryKey: NOTIFICATION_QUERY_KEYS.unreadCount });
          void queryClient.invalidateQueries({ queryKey: NOTIFICATION_QUERY_KEYS.inbox });
        });

        es.onerror = () => {
          if (cancelled) return;
          cleanupStream();
          scheduleReconnect();
        };
      } catch (err) {
        if (cancelled) return;
        // Stop retrying if SSE endpoint is disabled (404) or unauthenticated (401).
        if (err instanceof ApiError && (err.status === 404 || err.status === 401 || err.status === 403)) {
          return;
        }
        scheduleReconnect();
      }
    };

    void connect();

    return () => {
      cancelled = true;
      if (reconnectTimer !== null) {
        window.clearTimeout(reconnectTimer);
      }
      cleanupStream();
    };
  }, [isAuthenticated, queryClient]);

  const openDrawer = useCallback(() => setDrawerOpen(true), []);
  const closeDrawer = useCallback(() => setDrawerOpen(false), []);
  const toggleDrawer = useCallback(() => setDrawerOpen((prev) => !prev), []);

  const value = useMemo<NotificationContextValue>(
    () => ({
      unreadCount: isAuthenticated ? (unreadQuery.data?.unreadCount ?? 0) : 0,
      unreadLoading: unreadQuery.isLoading,
      sseConnected,
      drawerOpen,
      openDrawer,
      closeDrawer,
      toggleDrawer,
      invalidateNotifications,
    }),
    [
      isAuthenticated,
      unreadQuery.data?.unreadCount,
      unreadQuery.isLoading,
      sseConnected,
      drawerOpen,
      openDrawer,
      closeDrawer,
      toggleDrawer,
      invalidateNotifications,
    ],
  );

  return (
    <NotificationContext.Provider value={value}>
      {children}
    </NotificationContext.Provider>
  );
}

export function useNotifications(): NotificationContextValue {
  const ctx = useContext(NotificationContext);
  if (!ctx) {
    throw new Error('useNotifications must be used within a NotificationProvider');
  }
  return ctx;
}
