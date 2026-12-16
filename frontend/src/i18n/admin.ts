import i18n from './index';
import admin from './admin.en.json';

/**
 * Admin strings, added when the admin chunk loads so they stay out of the storefront bundle.
 * Imported by the admin layout, which every admin page renders inside.
 */
if (!i18n.hasResourceBundle('en', 'translation') || !i18n.exists('admin.title')) {
  i18n.addResourceBundle('en', 'translation', { admin }, true, false);
}
