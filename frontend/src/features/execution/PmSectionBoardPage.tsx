import React from 'react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

export function PmSectionBoardPage(): React.JSX.Element {
  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">PM Section Board &amp; Operation Controls</h1>
          <p className="text-sm text-text-secondary">
            Add, skip, resequence, or reopen operations with mandatory reason (`OperationControlController`).
          </p>
        </div>
        <Button>Add Extra Operation</Button>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Active Section Pieces</CardTitle>
          <CardDescription>CNC &amp; Turning section live board.</CardDescription>
        </CardHeader>
        <CardContent className="space-y-3 text-sm">
          <div className="flex items-center justify-between rounded-md border border-border p-3">
            <div>
              <div className="font-medium">PC-0142-01 · OP-20 CNC Milling</div>
              <div className="text-xs text-text-secondary">SC-2026-0142 · Assigned to CNC-02</div>
            </div>
            <div className="flex items-center gap-2">
              <Badge>IN_PROGRESS</Badge>
              <Button variant="outline" size="sm">Skip</Button>
              <Button variant="outline" size="sm">Resequence</Button>
              <Button variant="outline" size="sm">Reopen</Button>
            </div>
          </div>
        </CardContent>
      </Card>
    </div>
  );
}
