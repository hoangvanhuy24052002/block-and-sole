import { useQuery } from '@tanstack/react-query';
import { api } from '@/lib/api';

/**
 * Public help content from /api/v1/content (backend: content.SiteContent). Plain text, never HTML. {@code lang} is
 * "en" when a French page shows English because no French was written yet (D112): render it with lang="en".
 */
export interface Faq {
  topics: Array<{ topic: string; items: Array<{ id: number; question: string; answer: string; lang?: 'en' }> }>;
}

export interface Footer {
  columns: Array<{ column: 'SHOP' | 'HELP' | 'ABOUT'; links: Array<{ label: string; href: string; lang?: 'en' }> }>;
}

export interface PolicyPage {
  slug: string;
  title: string;
  body: string;
  legalReviewed: boolean;
  updatedAt: string;
  lang?: 'en';
}

export function useFaq() {
  return useQuery({ queryKey: ['faq'], queryFn: ({ signal }) => api<Faq>('/content/faq', { signal }), staleTime: 5 * 60_000 });
}

export function useFooter() {
  return useQuery({
    queryKey: ['footer'],
    queryFn: ({ signal }) => api<Footer>('/content/footer', { signal }),
    staleTime: 5 * 60_000,
  });
}

export function usePolicyPage(slug: string, enabled = true) {
  return useQuery({
    queryKey: ['page', slug],
    queryFn: ({ signal }) => api<PolicyPage>(`/content/pages/${slug}`, { signal }),
    staleTime: 5 * 60_000,
    retry: false,
    enabled,
  });
}

export type Block = { kind: 'heading'; text: string } | { kind: 'list'; items: string[] } | { kind: 'paragraph'; text: string };

/**
 * Splits plain page text into blocks: "## " lines are headings, "- " lines are list items, blank lines
 * separate paragraphs. Rendered as text nodes, so nothing in the page can become markup.
 */
export function toBlocks(body: string): Block[] {
  const blocks: Block[] = [];
  let paragraph: string[] = [];
  const flush = () => {
    if (paragraph.length > 0) blocks.push({ kind: 'paragraph', text: paragraph.join(' ') });
    paragraph = [];
  };
  for (const raw of body.split(/\r?\n/)) {
    const line = raw.trim();
    if (line === '') {
      flush();
    } else if (line.startsWith('## ')) {
      flush();
      blocks.push({ kind: 'heading', text: line.slice(3).trim() });
    } else if (line.startsWith('- ')) {
      flush();
      const last = blocks.at(-1);
      if (last?.kind === 'list') last.items.push(line.slice(2).trim());
      else blocks.push({ kind: 'list', items: [line.slice(2).trim()] });
    } else {
      paragraph.push(line);
    }
  }
  flush();
  return blocks;
}
