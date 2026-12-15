import { create } from 'zustand';

/** Which line the bag drawer shows after "Add to bag" (UI state only; the bag itself is server data). */
interface BagDrawerState {
  addedSku: string | null;
  open: (sku: string) => void;
  close: () => void;
}

export const useBagDrawer = create<BagDrawerState>((set) => ({
  addedSku: null,
  open: (sku) => set({ addedSku: sku }),
  close: () => set({ addedSku: null }),
}));
