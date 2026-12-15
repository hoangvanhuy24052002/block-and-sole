import { useEffect, useState } from 'react';
import { clearFragment, readFragmentToken } from './safeNext';

/** The token from an emailed link, read once; the fragment is then removed from the address bar. */
export function useFragmentToken(): string | null {
  const [token] = useState(readFragmentToken);
  useEffect(() => {
    if (token) clearFragment();
  }, [token]);
  return token;
}
