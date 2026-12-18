import { ProductListPage } from './ProductListPage';

export const NewArrivalsPage = () => <ProductListPage scope={{ kind: 'collection', collection: 'new' }} />;
export const SalePage = () => <ProductListPage scope={{ kind: 'collection', collection: 'sale' }} />;
export const UnderHundredPage = () => <ProductListPage scope={{ kind: 'collection', collection: 'under-100' }} />;
export const SearchPage = () => <ProductListPage scope={{ kind: 'search' }} />;
