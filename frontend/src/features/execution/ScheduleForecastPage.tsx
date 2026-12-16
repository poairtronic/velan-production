import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { executionApi } from '@/lib/api/types/execution';

export function ScheduleForecastPage() {
  const [date, setDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [dailyCap, setDailyCap] = useState(50);
  const [schedule, setSchedule] = useState<Array<{ operatorName: string; machineName: string; operationName: string; pieceCount: number }>>([]);
  const [forecast, setForecast] = useState<Array<{ scId: string; scNumber: string; remainingOps: number; estimatedDays: number; forecastCompletionDate: string }>>([]);
  const [capacity, setCapacity] = useState<Array<{ operatorName: string; scheduledPieces: number; dailyCapacityPieces: number; overCapacity: boolean }>>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const [s, f, c] = await Promise.all([
        executionApi.getPlanningSchedule(date),
        executionApi.getPlanningForecast(dailyCap),
        executionApi.getPlanningCapacity(date, dailyCap),
      ]);
      setSchedule(s || []);
      setForecast(f || []);
      setCapacity(c || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'NetworkError: Failed to load planning data');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, [date, dailyCap]);

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Schedule, Forecast &amp; Capacity</h1>
          <p className="text-sm text-slate-500">Read-only schedule view, SC completion forecast, and capacity warnings (pieces/day).</p>
        </div>
        <Link to="/execution/waiting-queue" className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
          Go to Waiting Hall
        </Link>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="flex items-center gap-3 bg-white p-4 rounded border border-slate-200">
        <input type="date" value={date} onChange={(e) => setDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <label className="text-sm text-slate-600">Daily Capacity (pieces):</label>
        <input
          type="number"
          min={1}
          value={dailyCap}
          onChange={(e) => setDailyCap(Math.max(1, Number(e.target.value)))}
          className="border rounded px-3 py-2 text-sm w-24"
        />
        <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
          Refresh
        </button>
      </div>

      {loading ? (
        <div className="p-6 text-sm text-slate-500">Loading schedule, forecast &amp; capacity...</div>
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
          <div className="bg-white rounded border border-slate-200 p-4 space-y-2">
            <h2 className="font-semibold text-slate-900">Schedule ({schedule.length})</h2>
            {schedule.length === 0 ? (
              <div className="text-sm text-slate-500">No scheduled jobs for {date}.</div>
            ) : (
              schedule.map((s, idx) => (
                <div key={idx} className="p-2 border rounded text-xs flex justify-between">
                  <span>{s.operatorName} / {s.machineName} — {s.operationName}</span>
                  <span className="font-semibold">{s.pieceCount} pcs</span>
                </div>
              ))
            )}
          </div>

          <div className="bg-white rounded border border-slate-200 p-4 space-y-2">
            <h2 className="font-semibold text-slate-900">SC Forecast ({forecast.length})</h2>
            {forecast.length === 0 ? (
              <div className="text-sm text-slate-500">No active SCs to forecast.</div>
            ) : (
              forecast.map((f) => (
                <div key={f.scId} className="p-2 border rounded text-xs flex justify-between">
                  <span>{f.scNumber} ({f.remainingOps} ops)</span>
                  <span className="font-semibold">{f.forecastCompletionDate} ({f.estimatedDays}d)</span>
                </div>
              ))
            )}
          </div>

          <div className="bg-white rounded border border-slate-200 p-4 space-y-2">
            <h2 className="font-semibold text-slate-900">Capacity ({capacity.length})</h2>
            {capacity.length === 0 ? (
              <div className="text-sm text-slate-500">No operator load for {date}.</div>
            ) : (
              capacity.map((c, idx) => (
                <div key={idx} className={`p-2 border rounded text-xs flex justify-between ${c.overCapacity ? 'bg-amber-50 border-amber-300' : ''}`}>
                  <span>{c.operatorName}</span>
                  <span className="font-semibold">
                    {c.scheduledPieces} / {c.dailyCapacityPieces} {c.overCapacity ? '(OVER CAPACITY)' : ''}
                  </span>
                </div>
              ))
            )}
          </div>
        </div>
      )}
    </div>
  );
}
