import { useEffect, useRef } from 'react';
import { useNavigate, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Heart } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { toast } from '@/components/ui/toast-store';
import { errorMessage } from '@/features/auth/formErrors';
import { useSession } from '@/features/auth/queries';
import { cn } from '@/lib/cn';
import { useAddToWishlist, useCanWish, useRemoveFromWishlist, useWishlist } from './queries';

/**
 * "Save to wishlist" on the product page: the colour, plus the size if one is chosen. Visitors are sent
 * to sign in and the item is saved when they come back ({@code ?wish=1}). Hidden for accounts that
 * cannot keep a wishlist (staff-only accounts).
 */
export function WishlistButton({ slug, styleCode, sku }: { slug: string; styleCode: string; sku: string | null }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const session = useSession();
  const canWish = useCanWish();
  const wishlist = useWishlist(canWish);
  const add = useAddToWishlist();
  const remove = useRemoveFromWishlist();
  const resumed = useRef(false);

  // Back from sign-in with ?wish=1: save what the visitor asked for, once, then tidy the address.
  const pendingSize = params.get('size');
  const pending = params.get('wish') === '1';
  useEffect(() => {
    if (!pending || !canWish || resumed.current) return;
    resumed.current = true;
    add.mutate({ styleCode, sku: pendingSize }, {
      onSuccess: () => toast.success(t('wishlist.saved')),
      onError: (error) => toast.error(errorMessage(t, error)),
    });
    setParams((current) => {
      const next = new URLSearchParams(current);
      next.delete('wish');
      next.delete('size');
      return next;
    }, { replace: true });
  }, [pending, pendingSize, canWish, styleCode, add, setParams, t]);

  if (session.isPending) return null;
  const signedIn = session.data?.authenticated ?? false;
  if (signedIn && !canWish) return null;

  const saved = wishlist.data?.items.find((i) => i.styleCode === styleCode && (i.sku ?? null) === sku);
  const busy = add.isPending || remove.isPending;

  const onClick = () => {
    if (!signedIn) {
      const back = new URLSearchParams({ colour: styleCode, wish: '1' });
      if (sku) back.set('size', sku);
      void navigate(`/sign-in?next=${encodeURIComponent(`/products/${slug}?${back.toString()}`)}`);
      return;
    }
    if (saved) {
      remove.mutate(saved.id, {
        onSuccess: () => toast.info(t('wishlist.removed')),
        onError: (error) => toast.error(errorMessage(t, error)),
      });
    } else {
      add.mutate({ styleCode, sku }, {
        onSuccess: () => toast.success(t('wishlist.saved')),
        onError: (error) => toast.error(errorMessage(t, error)),
      });
    }
  };

  return (
    <Button variant="secondary" size="lg" fullWidth onClick={onClick} loading={busy} aria-pressed={signedIn ? Boolean(saved) : undefined}>
      <Heart aria-hidden="true" className={cn('size-5', saved && 'fill-current')} />
      {saved ? t('wishlist.savedButton') : sku ? t('wishlist.saveSize') : t('wishlist.save')}
    </Button>
  );
}
