import * as React from 'react';
import { cn } from '@/lib/utils/cn';

export function Alert({
  className,
  variant = 'default',
  ...props
}: React.HTMLAttributes<HTMLDivElement> & { variant?: 'default' | 'destructive' }): React.JSX.Element {
  return (
    <div
      role="alert"
      className={cn(
        'relative w-full rounded-lg border p-4 text-sm',
        variant === 'destructive'
          ? 'border-error/40 bg-error/10 text-error'
          : 'border-border bg-surface-dim text-text-primary',
        className
      )}
      {...props}
    />
  );
}
