import { useEffect, useState } from 'react';

// Remount the scoped view on return, even when hide and show are batched.
export function usePickupVisibility(onLeave?: () => void) {
  const [revision, setRevision] = useState(0);
  const [visible, setVisible] = useState(!document.hidden);
  useEffect(() => {
    const hide = () => { onLeave?.(); setVisible(false); setRevision(v => v + 1); };
    const sync = () => { if (document.hidden) hide(); else setVisible(true); };
    document.addEventListener('visibilitychange', sync);
    window.addEventListener('pagehide', hide);
    window.addEventListener('pageshow', sync);
    return () => {
      document.removeEventListener('visibilitychange', sync);
      window.removeEventListener('pagehide', hide);
      window.removeEventListener('pageshow', sync);
      onLeave?.();
    };
  }, [onLeave]);
  return { visible, revision, retry: () => setRevision(v => v + 1) };
}
