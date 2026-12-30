import React, { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';

declare global {
  interface Window {
    showToast?: (message: string) => void;
    __velanNavigate?: (to: string) => void;
  }
}

export function GlobalOverlays(): React.JSX.Element {
  const navigate = useNavigate();
  const [toastMessage, setToastMessage] = useState<string | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  useEffect(() => {
    const showToastFn = (message: string): void => {
      setToastMessage(message);
      if (toastTimerRef.current !== null) {
        window.clearTimeout(toastTimerRef.current);
      }
      toastTimerRef.current = window.setTimeout(() => {
        setToastMessage(null);
      }, 2600);
    };

    window.showToast = showToastFn;
    window.__velanNavigate = (to: string) => navigate(to);

    return () => {
      if (toastTimerRef.current !== null) {
        window.clearTimeout(toastTimerRef.current);
      }
    };
  }, [navigate]);

  if (!toastMessage) return <></>;

  return (
    <div
      id="velan-toast"
      className="fixed bottom-5 right-5 z-[100] bg-primary-container text-on-primary px-4 py-2.5 rounded-lg shadow-lg text-xs font-semibold flex items-center gap-2"
    >
      <span className="material-symbols-outlined text-[16px] text-secondary-container">
        check_circle
      </span>
      <span id="velan-toast-msg">{toastMessage}</span>
    </div>
  );
}
