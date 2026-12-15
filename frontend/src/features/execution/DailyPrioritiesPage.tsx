import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';

interface PriorityItem {
  rank: number;
  scNumber: string;
  productName?: string;
  urgency: string;
}

export function DailyPrioritiesPage(): React.JSX.Element {
  const { data: items = [], isLoading } = useQuery({
    queryKey: ['planning', 'daily-priorities'],
    queryFn: () => apiRequest<PriorityItem[]>('/api/v1/daily-priorities'),
  });

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Daily Priorities</h1>
        <p className="text-sm text-text-secondary">PM daily shift priority ranking (`DailyPriorityController`).</p>
      </div>
      <Card>
        <CardHeader>
          <CardTitle>Today&apos;s Priority Queue</CardTitle>
          <CardDescription>{isLoading ? 'Loading priorities...' : 'Top-ranked Size Cards for shop-floor execution.'}</CardDescription>
        </CardHeader>
        <CardContent className="space-y-2 text-sm">
          {items.map((item) => (
            <div key={item.scNumber} className="flex items-center justify-between border-b border-border-subtle pb-2">
              <span className="font-medium">
                #{item.rank} · {item.scNumber} {item.productName ? `(${item.productName})` : ''}
              </span>
              <Badge variant={item.urgency === 'URGENT' ? 'destructive' : 'secondary'}>{item.urgency}</Badge>
            </div>
          ))}
        </CardContent>
      </Card>
    </div>
  );
}
