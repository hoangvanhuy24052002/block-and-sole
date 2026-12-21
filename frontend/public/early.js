// Starts the first page's API requests as soon as the page arrives (Phase 16b speed work), instead of after the
// app's code has downloaded and started (about a second later on a mid-range phone). src/lib/api.ts picks the
// answers up instead of asking again. A plain file outside the bundle, loaded with async, so it never waits for
// the app's code. Keep the request paths in step with the app's queries (features/*/queries.ts).
(function () {
  var DEPARTMENTS = { men: 1, women: 1, kids: 1, sneakers: 1, clothing: 1, accessories: 1 };

  // Only the request the page's main content waits for: a browser opens at most six connections to the site
  // over HTTP/1.1, and more early requests would hold up the app's own code.
  function pagePaths(path, search) {
    if (path === '/') return ['/content/home'];
    var product = /^\/products\/([a-z0-9]+(?:-[a-z0-9]+)*)$/.exec(path);
    if (product) return ['/products/' + product[1]];
    // A plain category page (no filters): the list's first page, in the order the app asks for it.
    var category = /^\/([a-z0-9-]+)(\/[a-z0-9-]+)?$/.exec(path);
    if (category && DEPARTMENTS[category[1]] && !search) {
      return ['/products?' + new URLSearchParams({ category: path.slice(1), page: '1' }).toString()];
    }
    return [];
  }

  var french = /^\/fr(\/|$)/.test(location.pathname);
  var path = (french ? location.pathname.slice(3) : location.pathname).replace(/(.)\/+$/, '$1') || '/';
  var early = new Map();
  pagePaths(path, location.search).forEach(function (p) {
    var response = fetch('/api/v1' + p, {
      headers: { Accept: 'application/json', 'Accept-Language': french ? 'fr-CA' : 'en-CA' },
      credentials: 'same-origin',
    });
    response.catch(function () {}); // an unused failure must not show as an unhandled rejection
    early.set(p, { at: Date.now(), response: response });
  });
  window.__early = early;
})();
