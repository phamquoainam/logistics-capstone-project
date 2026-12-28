import { initialSite } from './operations-access';
import { useCallback, useEffect, useEffectEvent, useState } from 'react';

type Site = { code: string };

export function useLinehaulSites(
  read: () => Promise<Site[]>,
  onFirstSite: (code: string) => void,
  onFailure: (error: unknown) => void,
) {
  const [sites, setSites] = useState<Site[]>([]);
  const [site, setSite] = useState('');
  const [request, setRequest] = useState<{ denied?: string }>({});
  const retrySites = useCallback((denied?: string) => setRequest({ denied }), []);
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
      // A directory grant need not imply access to every trip list. After a
      // denial, show only freshly verified alternatives and await a selection.
      const code = request.denied ? '' : initialSite(rows);
      setSites(rows.filter(row => row.code !== request.denied));
      setSite(code);
      ready(code);
    }).catch(error => { if (active) failed(error); });
    return () => { active = false; };
  }, [request, read]);

  return { sites, site, setSite, clearSites, retrySites };
}
