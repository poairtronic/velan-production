import React from 'react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';

export function ScheduleForecastPage(): React.JSX.Element {
  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Schedule &amp; Forecast</h1>
        <p className="text-sm text-text-secondary">Capacity targets, bottleneck detection, and 7/15/30-day forecasts.</p>
      </div>
      <div className="grid gap-4 md:grid-cols-3">
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>7-Day Forecast</CardDescription>
            <CardTitle className="text-2xl">94% On-Time</CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-text-secondary">Bottleneck: Heat Treatment (Vendor)</CardContent>
        </Card>
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>15-Day Forecast</CardDescription>
            <CardTitle className="text-2xl">89% On-Time</CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-text-secondary">CNC &amp; Turning at 88% capacity</CardContent>
        </Card>
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>30-Day Forecast</CardDescription>
            <CardTitle className="text-2xl">92% On-Time</CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-text-secondary">3 Size Cards scheduled</CardContent>
        </Card>
      </div>
    </div>
  );
}
