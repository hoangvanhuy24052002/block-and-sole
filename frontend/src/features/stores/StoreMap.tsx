import type { StoreSummary } from './types';

/**
 * The map behind an interface (D93). A provider (with its key) can be plugged in here later; until then the
 * store list is the whole locator and each store has a Directions link instead. Renders nothing.
 */
export interface StoreMapProps {
  stores: StoreSummary[];
  selected?: string;
}

export type StoreMapComponent = (props: StoreMapProps) => React.ReactNode;

/** No map provider is configured: nothing is drawn and nothing is downloaded. */
export const NoMap: StoreMapComponent = () => null;

export const StoreMap: StoreMapComponent = NoMap;
