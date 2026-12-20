import { useCallback, useRef, useState } from 'react';

// Retire queued presses as soon as the actor changes scope or edits a decision.
// React can batch both the edit and a confirmation before the next render.
export function usePickupView<T extends Record<string, unknown>>(initial: () => T) {
  const [view, renderView] = useState<T>(initial);
  const currentView = useRef(view);
  const setView = useCallback((change: T | ((previous: T) => T)) => {
    const next = typeof change === 'function' ? change(currentView.current) : change;
    currentView.current = next;
    renderView(next);
  }, []);
  return { view, setView, isCurrent: () => currentView.current === view };
}
