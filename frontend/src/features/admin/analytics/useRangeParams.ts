import { useSearchParams } from 'react-router';
import { validDate } from './range';

/** The range in the address bar (?from=&to=), so a view can be bookmarked or shared. Empty means "last 30 days". */
export function useRangeParams() {
  const [params, setParams] = useSearchParams();
  const from = validDate(params.get('from'));
  const to = validDate(params.get('to'));
  const setRange = (next: { from: string; to: string }) => {
    const out = new URLSearchParams(params);
    out.set('from', next.from);
    out.set('to', next.to);
    setParams(out);
  };
  return { range: from && to ? { from, to } : {}, setRange, params, setParams };
}
