import { useEffect, useState } from 'react';
import { apiRequest } from '@/lib/api/client';

export function NotificationPolicyPage() {
  const [rules, setRules] = useState<Array<{ roleCode: string; eventType: string; enabled: boolean; defaultPriority: string }>>([]);
  const [emailOutbox, setEmailOutbox] = useState<Array<{ id: string; eventType: string; recipientEmail: string; status: string }>>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const [r, o] = await Promise.all([
        apiRequest<Array<{ roleCode: string; eventType: string; enabled: boolean; defaultPriority: string }>>('/api/v1/admin/notification-policy'),
        apiRequest<{ content: Array<{ id: string; eventType: string; recipientEmail: string; status: string }> }>('/api/v1/admin/notifications/email/outbox?page=0&size=20'),
      ]);
      setRules(r || []);
      setEmailOutbox(o.content || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load notification policy');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const handleTestEmail = async () => {
    setError(null);
    setMessage(null);
    try {
      await apiRequest<void>('/api/v1/admin/notifications/email/test', {
        method: 'POST',
        headers: { 'Idempotency-Key': crypto.randomUUID() },
      });
      setMessage('Test email queued (check outbox).');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Test email failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Notification Policy &amp; Email Admin</h1>
          <p className="text-sm text-slate-500">Role x Event rules, email outbox, and test send.</p>
        </div>
        <button onClick={() => void handleTestEmail()} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
          Send Test Email
        </button>
      </div>

      <div className="p-3 rounded bg-amber-50 border border-amber-200 text-amber-800 text-sm">
        Email delivery is currently in <strong>DISABLED / FAKE</strong> mode until SMTP is configured.
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        <div className="px-4 py-3 font-semibold text-sm border-b bg-slate-50">Role x Event Rules ({rules.length})</div>
        {loading ? (
          <div className="p-4 text-sm text-slate-500">Loading...</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-2 text-left">Role</th>
                <th className="px-4 py-2 text-left">Event</th>
                <th className="px-4 py-2 text-left">Enabled</th>
                <th className="px-4 py-2 text-left">Priority</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {rules.map((r) => (
                <tr key={`${r.roleCode}-${r.eventType}`}>
                  <td className="px-4 py-2 font-mono">{r.roleCode}</td>
                  <td className="px-4 py-2">{r.eventType}</td>
                  <td className="px-4 py-2">{r.enabled ? 'YES' : 'NO'}</td>
                  <td className="px-4 py-2">{r.defaultPriority}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        <div className="px-4 py-3 font-semibold text-sm border-b bg-slate-50">Email Outbox ({emailOutbox.length})</div>
        <table className="min-w-full divide-y divide-slate-200 text-sm">
          <thead className="bg-slate-50">
            <tr>
              <th className="px-4 py-2 text-left">Event</th>
              <th className="px-4 py-2 text-left">Recipient</th>
              <th className="px-4 py-2 text-left">Status</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-200">
            {emailOutbox.map((o) => (
              <tr key={o.id}>
                <td className="px-4 py-2">{o.eventType}</td>
                <td className="px-4 py-2">{o.recipientEmail}</td>
                <td className="px-4 py-2">{o.status}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}
