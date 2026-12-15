import React, { useEffect, useRef } from 'react';
import { useNavigate } from 'react-router-dom';
import type { StitchScreenDef } from './types';

interface StitchScreenHostProps {
  screen: StitchScreenDef;
}

export function StitchScreenHost({ screen }: StitchScreenHostProps): React.JSX.Element {
  const containerRef = useRef<HTMLDivElement>(null);
  const navigate = useNavigate();

  useEffect(() => {
    const el = containerRef.current;
    if (!el) return;

    window.scrollTo(0, 0);
    el.innerHTML = screen.html;

    const handleAnchorClick = (event: MouseEvent): void => {
      const target = event.target as HTMLElement | null;
      const anchor = target?.closest('a');
      if (!anchor) return;
      const href = anchor.getAttribute('href');
      if (href && href.startsWith('/')) {
        event.preventDefault();
        navigate(href);
      }
    };

    el.addEventListener('click', handleAnchorClick);

    if (screen.script.trim().length > 0) {
      try {
        const runner = new Function(screen.script);
        runner();
      } catch (err) {
        console.error(`Failed to initialize Stitch screen "${screen.id}":`, err);
      }
    }

    return () => {
      el.removeEventListener('click', handleAnchorClick);
      const win = window as unknown as Record<string, unknown>;
      for (const fnName of screen.exposedFunctions) {
        delete win[fnName];
      }
      el.innerHTML = '';
    };
  }, [screen, navigate]);

  return <div ref={containerRef} data-stitch-screen={screen.id} />;
}
