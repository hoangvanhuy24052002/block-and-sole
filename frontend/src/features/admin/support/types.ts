import type { Attachment, Category, Priority, StoreRef, TicketStatus } from '@/features/support/types';

export interface StaffRef {
  id: number;
  name: string;
}

export interface AdminTicketRow {
  number: string;
  subject: string;
  category: Category;
  priority: Priority;
  status: TicketStatus;
  customerName: string;
  email: string;
  guest: boolean;
  store?: StoreRef;
  assignee?: StaffRef;
  createdAt: string;
  lastMessageAt: string;
}

export interface SupportCounts {
  open: number;
  waitingOnUs: number;
  waitingOnCustomer: number;
  resolved: number;
  closed: number;
}

export interface AdminMessage {
  id: number;
  fromStaff: boolean;
  internal: boolean;
  author: string;
  message: string;
  createdAt: string;
  attachments: Attachment[];
}

export type SupportEventType = 'OPENED' | 'CUSTOMER_REPLY' | 'STAFF_REPLY' | 'NOTE' | 'STATUS' | 'PRIORITY' | 'ASSIGNED' | 'STORE' | 'AUTO_CLOSED';

export interface AdminEvent {
  event: SupportEventType;
  from?: string;
  to?: string;
  by?: string;
  at: string;
}

export interface AdminTicket {
  number: string;
  subject: string;
  category: Category;
  priority: Priority;
  status: TicketStatus;
  customerName: string;
  email: string;
  guest: boolean;
  customerId?: number;
  orderNumber?: string;
  store?: StoreRef;
  assignee?: StaffRef;
  createdAt: string;
  resolvedAt?: string;
  messages: AdminMessage[];
  history: AdminEvent[];
  staff: StaffRef[];
  stores: StoreRef[];
  version: number;
}

export interface SupportFilters {
  status: string;
  category: string;
  priority: string;
  storeId: string;
  assigned: string;
  q: string;
  page: number;
}

export interface TicketUpdate {
  status?: TicketStatus;
  priority?: Priority;
  assignedTo?: number;
  storeId?: number;
  version: number;
}
