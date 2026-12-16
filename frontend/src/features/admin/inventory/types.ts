/** Shapes of the inventory admin API (backend: inventory.InventoryAdminApi). Absent fields are left out of JSON. */

export type StockStatus = 'LOW' | 'OUT' | 'OK';
export type AdjustMode = 'ADD' | 'REMOVE' | 'SET';
export type AdjustReason = 'COUNT' | 'DAMAGED' | 'LOST' | 'FOUND' | 'OTHER';
export type LocationType = 'WAREHOUSE' | 'STORE';
export type TransferStatus = 'DRAFT' | 'IN_TRANSIT' | 'RECEIVED' | 'CANCELLED';
export type PoStatus = 'DRAFT' | 'SENT' | 'PARTLY_RECEIVED' | 'RECEIVED' | 'CANCELLED';

export interface Level {
  locationId: number;
  onHand: number;
  reserved: number;
  available: number;
}

export interface StockRow {
  variantId: number;
  sku: string;
  productId: number;
  productName: string;
  productStatus: string;
  brandName: string;
  colourName: string;
  styleCode: string;
  sizeLabel: string;
  active: boolean;
  thumbnailUrl?: string;
  levels: Level[];
  onHand: number;
  reserved: number;
  available: number;
  /** Only for sizes that can be sold. */
  status?: StockStatus;
}

export interface Alerts {
  threshold: number;
  low: number;
  out: number;
}

export interface LocationTotals {
  locationId: number;
  code: string;
  name: string;
  type: LocationType;
  shipsOnline: boolean;
  skus: number;
  onHand: number;
  reserved: number;
  available: number;
  stockValue?: number;
}

export interface StockReport {
  locations: LocationTotals[];
  alerts: Alerts;
  inTransit: number;
  onOrder: number;
  stockValue?: number;
  costVisible: boolean;
}

export interface AdjustInput {
  variantId: number;
  locationId: number;
  mode: AdjustMode;
  quantity: number;
  reason: AdjustReason;
  note?: string;
}

export interface MovementRow {
  id: number;
  createdAt: string;
  variantId: number;
  sku: string;
  productName: string;
  colourName: string;
  sizeLabel: string;
  locationId: number;
  locationName: string;
  onHandChange: number;
  reservedChange: number;
  reason: string;
  adjustmentReason?: AdjustReason;
  note?: string;
  reference?: string;
  userName?: string;
}

export interface LocationView {
  id: number;
  code: string;
  name: string;
  type: LocationType;
  shipsOnline: boolean;
  city?: string;
  province?: string;
  active: boolean;
  onHand: number;
  reserved: number;
  version: number;
}

export interface LocationInput {
  code: string;
  name: string;
  type: LocationType;
  shipsOnline: boolean;
  city: string;
  province: string;
  active: boolean;
  version?: number;
}

export interface LineInput {
  variantId: number;
  quantity: number;
}

export interface TransferInput {
  fromLocationId: number;
  toLocationId: number;
  note: string;
  lines: LineInput[];
  version?: number;
}

export interface TransferRow {
  id: number;
  number: string;
  fromLocationId: number;
  fromName: string;
  toLocationId: number;
  toName: string;
  status: TransferStatus;
  lines: number;
  units: number;
  createdAt: string;
  sentAt?: string;
  receivedAt?: string;
}

export interface TransferLine {
  id: number;
  variantId: number;
  sku: string;
  productName: string;
  colourName: string;
  sizeLabel: string;
  quantity: number;
  receivedQuantity?: number;
  /** Units free at the source while the transfer is a draft. */
  availableAtSource?: number;
}

export interface TransferView {
  id: number;
  number: string;
  fromLocationId: number;
  fromName: string;
  toLocationId: number;
  toName: string;
  status: TransferStatus;
  note?: string;
  lines: TransferLine[];
  createdBy?: string;
  createdAt: string;
  sentBy?: string;
  sentAt?: string;
  receivedBy?: string;
  receivedAt?: string;
  version: number;
}

export interface ReceiveInput {
  lines: { lineId: number; quantity: number }[];
  version: number;
}

export interface SupplierView {
  id: number;
  name: string;
  contactName?: string;
  email?: string;
  phone?: string;
  address?: string;
  leadTimeDays?: number;
  notes?: string;
  active: boolean;
  openOrders: number;
  orders: number;
  version: number;
}

export interface SupplierInput {
  name: string;
  contactName: string;
  email: string;
  phone: string;
  address: string;
  leadTimeDays: number | null;
  notes: string;
  active: boolean;
  version?: number;
}

export interface PoLineInput {
  variantId: number;
  quantity: number;
  unitCost?: number | null;
}

export interface PurchaseOrderInput {
  supplierId: number;
  locationId: number;
  expectedOn: string | null;
  note: string;
  lines: PoLineInput[];
  version?: number;
}

export interface PurchaseOrderRow {
  id: number;
  number: string;
  supplierId: number;
  supplierName: string;
  locationId: number;
  locationName: string;
  status: PoStatus;
  expectedOn?: string;
  lines: number;
  unitsOrdered: number;
  unitsReceived: number;
  totalCost?: number;
  createdAt: string;
  sentAt?: string;
}

export interface PurchaseOrderLine {
  id: number;
  variantId: number;
  sku: string;
  productName: string;
  colourName: string;
  sizeLabel: string;
  quantityOrdered: number;
  quantityReceived: number;
  unitCost?: number;
}

export interface PurchaseOrderView {
  id: number;
  number: string;
  supplierId: number;
  supplierName: string;
  supplierEmail?: string;
  locationId: number;
  locationName: string;
  status: PoStatus;
  expectedOn?: string;
  note?: string;
  lines: PurchaseOrderLine[];
  totalCost?: number;
  costVisible: boolean;
  createdBy?: string;
  createdAt: string;
  sentAt?: string;
  receivedAt?: string;
  cancelledAt?: string;
  version: number;
}
