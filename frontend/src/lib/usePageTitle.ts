import { useEffect } from 'react';

const BRAND = 'Block & Sole';

/** Sets a unique document title per page ("Page | Block & Sole"). */
export function usePageTitle(title: string | undefined) {
  useEffect(() => {
    document.title = title ? `${title} | ${BRAND}` : BRAND;
  }, [title]);
}
