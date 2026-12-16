import React, { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { apiRequest, unwrapList, type PageResult } from '@/lib/api/client';
import {
  bulkUpdateOperationTargetDays,
  updateOperationTargetDays,
} from '@/lib/api/operations';
import { useAuth } from '@/features/iam/AuthContext';
import { PERMISSIONS } from '@/lib/constants/permissions';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';

interface OperationItem {
  id?: string;
  code: string;
  name: string;
  defaultRoute?: 'IN_HOUSE' | 'VENDOR';
  kind?: 'IN_HOUSE' | 'VENDOR' | 'QC';
  targetDays?: number | null;
}

interface ParameterItem {
  id?: string;
  code: string;
  name: string;
  unitSymbol?: string;
  unit?: string;
  dataType: string;
}

export function OperationsParametersPage(): React.JSX.Element {
  const { user } = useAuth();
  const canManage = Boolean(
    user?.roles?.includes('ADMIN') || user?.permissions?.includes(PERMISSIONS.MASTER_DATA_MANAGE),
  );
  const queryClient = useQueryClient();
  const [search, setSearch] = useState('');
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [bulkDays, setBulkDays] = useState('');
  const [bulkMessage, setBulkMessage] = useState<string | null>(null);
  const [bulkError, setBulkError] = useState<string | null>(null);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingDays, setEditingDays] = useState('');
  const [inlineError, setInlineError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  const parseTargetDays = (raw: string): { value: number | null; error: string | null } => {
    const trimmed = raw.trim();
    if (!trimmed) return { value: null, error: null };
    if (!/^\d+$/.test(trimmed)) return { value: null, error: 'Enter a whole number between 1 and 365' };
    const n = Number(trimmed);
    if (n < 1 || n > 365) return { value: null, error: 'Target days must be between 1 and 365' };
    return { value: n, error: null };
  };

  const handleSaveInline = async (id: string) => {
    const parsed = parseTargetDays(editingDays);
    if (parsed.error) {
      setInlineError(parsed.error);
      return;
    }
    setSaving(true);
    setInlineError(null);
    try {
      await updateOperationTargetDays(id, parsed.value);
      setEditingId(null);
      await queryClient.invalidateQueries({ queryKey: ['engineering', 'operations'] });
    } catch (err) {
      setInlineError(err instanceof Error ? err.message : 'Failed to update target days');
    } finally {
      setSaving(false);
    }
  };

  const handleBulk = async (clear: boolean) => {
    if (selectedIds.length === 0) return;
    const parsed = clear ? { value: null, error: null } : parseTargetDays(bulkDays);
    if (parsed.error) {
      setBulkError(parsed.error);
      return;
    }
    setSaving(true);
    setBulkError(null);
    setBulkMessage(null);
    try {
      const res = await bulkUpdateOperationTargetDays(selectedIds, parsed.value);
      setBulkMessage(`Updated ${res.updatedCount} operation(s).`);
      setSelectedIds([]);
      setBulkDays('');
      await queryClient.invalidateQueries({ queryKey: ['engineering', 'operations'] });
    } catch (err) {
      setBulkError(err instanceof Error ? err.message : 'Failed to bulk update target days');
    } finally {
      setSaving(false);
    }
  };

  const opsQuery = useQuery({
    queryKey: ['engineering', 'operations'],
    queryFn: () => apiRequest<OperationItem[] | PageResult<OperationItem>>('/api/v1/operations'),
  });

  const paramsQuery = useQuery({
    queryKey: ['engineering', 'parameters'],
    queryFn: () => apiRequest<ParameterItem[] | PageResult<ParameterItem>>('/api/v1/parameters'),
  });

  const operations = unwrapList(opsQuery.data);
  const parameters = unwrapList(paramsQuery.data);

  const filteredOps = operations.filter(
    (op) =>
      op.code.toLowerCase().includes(search.toLowerCase()) ||
      op.name.toLowerCase().includes(search.toLowerCase())
  );

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Operations &amp; Parameters</h1>
          <p className="text-sm text-text-secondary">
            Master operations (`OperationController`) and dimensional parameters (`ParameterController`).
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Input
            placeholder="Search operations..."
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            className="w-56"
          />
          <Button>New Operation</Button>
        </div>
      </div>

      <div className="grid gap-6 lg:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle>Master Operations</CardTitle>
            <CardDescription>
              {opsQuery.isLoading ? 'Loading operations...' : `${filteredOps.length} operations`}
            </CardDescription>
          </CardHeader>
          <CardContent>
            {canManage && selectedIds.length > 0 && (
              <div className="mb-3 flex flex-wrap items-center gap-2 rounded-md border border-border bg-surface-dim p-2.5 text-xs">
                <span className="font-medium">{selectedIds.length} selected</span>
                <Input
                  placeholder="Days (1-365)"
                  value={bulkDays}
                  onChange={(e) => setBulkDays(e.target.value)}
                  className="h-8 w-28"
                />
                <Button size="sm" disabled={saving} onClick={() => void handleBulk(false)}>
                  Apply
                </Button>
                <Button size="sm" variant="outline" disabled={saving} onClick={() => void handleBulk(true)}>
                  Clear
                </Button>
                {bulkError && <span className="text-error">{bulkError}</span>}
                {bulkMessage && <span className="text-secondary font-medium">{bulkMessage}</span>}
              </div>
            )}
            {opsQuery.isError ? (
              <div className="rounded border border-error/30 bg-error/10 p-3 text-xs text-error">
                {opsQuery.error instanceof Error ? opsQuery.error.message : 'Failed to load operations'}
              </div>
            ) : filteredOps.length === 0 && !opsQuery.isLoading ? (
              <div className="py-6 text-center text-xs text-text-secondary">No operations found.</div>
            ) : (
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                  {canManage && (
                    <th className="px-2 py-2">
                      <input
                        type="checkbox"
                        checked={filteredOps.length > 0 && filteredOps.every((o) => o.id && selectedIds.includes(o.id))}
                        onChange={(e) => {
                          if (e.target.checked) {
                            setSelectedIds(filteredOps.map((o) => o.id).filter((id): id is string => Boolean(id)));
                          } else {
                            setSelectedIds([]);
                          }
                        }}
                      />
                    </th>
                  )}
                  <th className="px-3 py-2">Code</th>
                  <th className="px-3 py-2">Name</th>
                  <th className="px-3 py-2">Default Route</th>
                  <th className="px-3 py-2">Target days</th>
                  {canManage && <th className="px-3 py-2 text-right">Edit</th>}
                </tr>
              </thead>
              <tbody>
                {filteredOps.map((op) => {
                  const route = op.defaultRoute ?? op.kind ?? 'IN_HOUSE';
                  const isEditing = editingId === op.id && op.id;
                  return (
                    <tr key={op.id ?? op.code} className="border-b border-border-subtle">
                      {canManage && (
                        <td className="px-2 py-2">
                          <input
                            type="checkbox"
                            disabled={!op.id}
                            checked={Boolean(op.id && selectedIds.includes(op.id))}
                            onChange={(e) => {
                              if (!op.id) return;
                              setSelectedIds((prev) =>
                                e.target.checked ? [...prev, op.id!] : prev.filter((x) => x !== op.id),
                              );
                            }}
                          />
                        </td>
                      )}
                      <td className="px-3 py-2 font-mono text-xs">{op.code}</td>
                      <td className="px-3 py-2 font-medium">{op.name}</td>
                      <td className="px-3 py-2">
                        <Badge variant={route === 'VENDOR' ? 'secondary' : 'default'}>
                          {route}
                        </Badge>
                      </td>
                      <td className="px-3 py-2 font-mono text-xs">
                        {isEditing ? (
                          <div className="flex flex-col gap-1">
                            <div className="flex items-center gap-1">
                              <Input
                                value={editingDays}
                                onChange={(e) => setEditingDays(e.target.value)}
                                placeholder="1-365"
                                className="h-7 w-20 text-xs"
                              />
                              <Button size="sm" disabled={saving} onClick={() => void handleSaveInline(op.id!)}>
                                Save
                              </Button>
                              <Button size="sm" variant="outline" onClick={() => { setEditingId(null); setInlineError(null); }}>
                                Cancel
                              </Button>
                            </div>
                            {inlineError && <span className="text-[11px] text-error">{inlineError}</span>}
                          </div>
                        ) : (
                          op.targetDays ?? '-'
                        )}
                      </td>
                      {canManage && (
                        <td className="px-3 py-2 text-right">
                          <Button
                            variant="outline"
                            size="sm"
                            disabled={!op.id}
                            onClick={() => {
                              if (!op.id) return;
                              setEditingId(op.id);
                              setEditingDays(op.targetDays != null ? String(op.targetDays) : '');
                              setInlineError(null);
                            }}
                          >
                            Edit
                          </Button>
                        </td>
                      )}
                    </tr>
                  );
                })}
              </tbody>
            </table>
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Master Parameters</CardTitle>
            <CardDescription>
              {paramsQuery.isLoading ? 'Loading parameters...' : `${parameters.length} parameters`}
            </CardDescription>
          </CardHeader>
          <CardContent>
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                  <th className="px-3 py-2">Code</th>
                  <th className="px-3 py-2">Name</th>
                  <th className="px-3 py-2">Unit</th>
                  <th className="px-3 py-2">Type</th>
                </tr>
              </thead>
              <tbody>
                {parameters.map((p) => (
                  <tr key={p.id ?? p.code} className="border-b border-border-subtle">
                    <td className="px-3 py-2 font-mono text-xs">{p.code}</td>
                    <td className="px-3 py-2 font-medium">{p.name}</td>
                    <td className="px-3 py-2 text-text-secondary">{p.unitSymbol ?? p.unit ?? '—'}</td>
                    <td className="px-3 py-2">
                      <Badge variant="outline">{p.dataType}</Badge>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
