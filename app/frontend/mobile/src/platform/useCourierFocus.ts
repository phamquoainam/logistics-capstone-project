import { useCallback, useEffect, useRef } from 'react';
import { AppState } from 'react-native';

// Android may report active while the notification shade still covers the screen.
// Returning to the app only enables explicit interaction, never an automatic read or POST.
export function useCourierFocus(hide?: () => void) {
  const focused = useRef(true);
  const active = useRef(AppState.currentState === 'active');
  useEffect(() => {
    active.current = AppState.currentState === 'active';
    const state = AppState.addEventListener('change', value => {
      active.current = value === 'active';
      if (!active.current) hide?.();
    });
    const blur = AppState.addEventListener('blur', () => { focused.current = false; hide?.(); });
    const focus = AppState.addEventListener('focus', () => { focused.current = true; });
    return () => { active.current = false; state.remove(); blur.remove(); focus.remove(); };
  }, [hide]);
  return useCallback(() => active.current && focused.current, []);
}
