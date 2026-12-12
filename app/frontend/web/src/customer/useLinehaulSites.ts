import { useCallback, useEffect, useEffectEvent, useState } from 'react';

type Site = { code: string };

export function useLinehaulSites(
  read: () => Promise<Site[]>,
  onFirstSite: (code: string) => void,
  onFailure: (error: unknown) => void,
) {
  const [sites, setSites] = useState<Site[]>([]);
  const [site, setSite] = useState('');
  const [attempt, setAttempt] = useState(0);
  const clearSites = useCallback(() => {
    setSites([]);
    setSite('');
  }, []);

  // Use this screen's current handlers without restarting the directory read
  // on every scan, filter change or command receipt.
  const ready = useEffectEvent(onFirstSite);
  const failed = useEffectEvent(onFailure);
  useEffect(() => {
    let active = true;
    void read().then(rows => {
      if (!active) return;
      const code = rows[0]?.code ?? '';
      setSites(rows);
      setSite(code);
      ready(code);
    }).catch(error => { if (active) failed(error); });
    return () => { active = false; };
  }, [attempt, read]);

  return { sites, site, setSite, clearSites, retrySites: () => setAttempt(n => n + 1) };
}
