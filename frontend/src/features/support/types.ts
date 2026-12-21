export const CATEGORIES = ['ORDER', 'PAYMENT', 'SHIPPING', 'RETURNS', 'PRODUCT', 'ACCOUNT', 'OTHER'] as const;
export type Category = (typeof CATEGORIES)[number];

export const STATUSES = ['OPEN', 'WAITING_ON_US', 'WAITING_ON_CUSTOMER', 'RESOLVED', 'CLOSED'] as const;
export type TicketStatus = (typeof STATUSES)[number];

export const PRIORITIES = ['LOW', 'NORMAL', 'HIGH', 'URGENT'] as const;
export type Priority = (typeof PRIORITIES)[number];

export interface Attachment {
  id: number;
  mediaType: string;
  width: number;
  height: number;
  size: number;
}

export interface Message {
  id: number;
  fromStaff: boolean;
  author: string;
  message: string;
  createdAt: string;
  attachments: Attachment[];
}

export interface StoreRef {
  id: number;
  name: string;
  city: string;
}

export interface TicketSummary {
  number: string;
  subject: string;
  category: Category;
  status: TicketStatus;
  createdAt: string;
  lastMessageAt: string;
}

export interface TicketPage {
  items: TicketSummary[];
  page: number;
  pageSize: number;
  total: number;
}

export interface Ticket {
  number: string;
  subject: string;
  category: Category;
  status: TicketStatus;
  orderNumber?: string;
  store?: StoreRef;
  createdAt: string;
  messages: Message[];
  canReply: boolean;
}

export interface ContactOptions {
  stores: StoreRef[];
  maxFiles: number;
  maxFileMegabytes: number;
}

export interface NewTicket {
  category: Category;
  subject: string;
  message: string;
  orderNumber?: string;
  storeId?: number;
}

export interface ContactForm extends NewTicket {
  name?: string;
  email?: string;
}

export interface ContactResult {
  number: string;
  account: boolean;
}
