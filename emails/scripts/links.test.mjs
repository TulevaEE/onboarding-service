// Every link in every variant of every template goes where we meant it to.
//
// Why: a child's first payment reminder once sent its button to the parent's own payment
// page. The link worked, it just opened the wrong account. A link that works but leads to
// the wrong place is only caught by writing down where each email's app links may go and
// comparing: manifest.json "app_links" lists, per template family, the app pages its
// buttons open. A button that starts opening a page its family never opened fails, so
// changing a destination means changing that list too, deliberately and visibly in review.
// The list is per family, not per variant: a button moved to another page the same family
// already opens in some other variant is not caught here.

import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { publishedTemplates, renderedVariants } from './links.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const manifest = JSON.parse(readFileSync(join(root, 'manifest.json'), 'utf8'));

const APP_HOST = 'pension.tuleva.ee';

// Pages of onboarding-client. The app answers every deep path with the same page, so an
// HTTP request cannot tell a real page from a typo: the path is checked against this list.
// When an email links to a new app page, add the page here.
const APP_ROUTES = [
  '/account',
  '/login',
  '/join',
  '/hackathon',
  '/2nd-pillar-fees',
  '/2nd-pillar-flow',
  '/2nd-pillar-rejoin',
  '/2nd-pillar-tax-win',
  '/3rd-pillar-payment',
  '/3rd-pillar-recurring-payment',
  '/capital/listings',
  '/capital/listings/add',
  '/capital/transfer/create',
  '/capital/transfer/:id',
  '/savings-fund/onboarding/child',
  '/savings-fund/onboarding/company',
  '/savings-fund/onboarding/identity',
  '/savings-fund/onboarding/person',
  '/savings-fund/payment',
  '/savings-fund/payment/child',
  '/savings-fund/payment/child/:accountId',
  '/savings-fund/payment/company',
  '/savings-fund/payment/company/:accountId',
];

// Hosts an email may link to besides tuleva.ee and the app.
const OTHER_HOSTS = new Set([
  'tuleva.ee',
  'fonts.googleapis.com',
  'www.facebook.com',
  'instagram.com',
  'open.spotify.com',
  'drive.google.com', // tax guide for member capital sellers
]);

const routePattern = (route) =>
  new RegExp(`^${route.replace(/:[A-Za-z]+/g, '[^/]+')}/?$`);

// A literal page wins over a parameter: /capital/transfer/create is not a transfer id.
const ROUTES_MOST_SPECIFIC_FIRST = [...APP_ROUTES].sort(
  (a, b) => (a.match(/:/g) ?? []).length - (b.match(/:/g) ?? []).length,
);

const appRoute = (path) =>
  ROUTES_MOST_SPECIFIC_FIRST.find((route) => routePattern(route).test(path));

const family = (name) => name.replace(/_(et|en)$/, '');

const linkProblem = (href) => {
  if (href.includes('*|') || href.includes('{{')) return 'has an unfilled placeholder';
  if (/^(mailto|tel):/.test(href)) return null;
  let url;
  try {
    url = new URL(href);
  } catch {
    return 'is not a web address';
  }
  if (url.protocol !== 'https:') return 'is not https';
  if (url.hostname === APP_HOST) {
    return appRoute(url.pathname) ? null : `opens ${url.pathname}, which is not an app page`;
  }
  if (!OTHER_HOSTS.has(url.hostname)) return `goes to ${url.hostname}, which no email links to`;
  if (url.hostname === 'tuleva.ee' && /^\/(wp-admin|wp-login)/.test(url.pathname)) {
    return 'opens the WordPress admin';
  }
  if (url.hostname === 'tuleva.ee' && ['p', 'page_id', 'preview'].some((key) => url.searchParams.has(key))) {
    return 'opens a WordPress draft';
  }
  return null;
};

test('the link check catches the mistakes a hand-written link can have', () => {
  assert.equal(linkProblem('https://pension.tuleva.ee/savings-fund/payment/child/abc?language=en'), null);
  assert.equal(linkProblem('https://pension.tuleva.ee/capital/transfer/create'), null);
  assert.equal(linkProblem('https://tuleva.ee/iii-sammas/'), null);
  assert.equal(linkProblem('mailto:tuleva@tuleva.ee'), null);
  assert.match(linkProblem('https://pension.tuleva.ee/savings-fund/paymnt/child'), /not an app page/);
  assert.match(linkProblem('https://pension.tuleva.ee/savings-fund/payment/*|recipientAccountId|*'), /placeholder/);
  assert.match(linkProblem('{{CTA_URL}}'), /placeholder/);
  assert.match(linkProblem('mailto:*|insurerEmail|*'), /placeholder/);
  assert.match(linkProblem('http://tuleva.ee/iii-sammas/'), /https/);
  assert.match(linkProblem('https://staging.tuleva.ee/iii-sammas/'), /staging\.tuleva\.ee/);
  assert.match(linkProblem('https://tuleva.ee/?p=37765&preview=true'), /draft/);
  assert.match(linkProblem('https://tuleva.ee/wp-admin/post.php'), /admin/);
});

test('an app link is read as the page it opens, a literal page before an id', () => {
  assert.equal(appRoute('/capital/transfer/create'), '/capital/transfer/create');
  assert.equal(appRoute('/capital/transfer/48213'), '/capital/transfer/:id');
  assert.equal(appRoute('/savings-fund/payment/child/'), '/savings-fund/payment/child');
  assert.equal(appRoute('/savings-fund/payment/child/abc'), '/savings-fund/payment/child/:accountId');
  assert.equal(appRoute('/savings-fund/payment/grandchild'), undefined);
});

for (const name of publishedTemplates(root)) {
  const variants = renderedVariants(root, name);

  test(`${name}: every link in every variant is a working kind of address`, () => {
    const problems = variants.flatMap(({ variant, links }) =>
      links
        .map((href) => [href, linkProblem(href)])
        .filter(([, problem]) => problem)
        .map(([href, problem]) => `variant "${variant}": ${href} ${problem}`),
    );
    assert.deepEqual(problems, []);
  });

  test(`${name}: opens exactly the app pages manifest.json app_links lists for its family`, () => {
    const declared = manifest.app_links[family(name)] ?? [];
    const opened = new Set(
      variants.flatMap(({ links }) =>
        links
          .map((href) => URL.canParse(href) && new URL(href))
          .filter((url) => url && url.hostname === APP_HOST)
          .map((url) => appRoute(url.pathname))
          .filter(Boolean),
      ),
    );
    assert.deepEqual(
      [...opened].sort(),
      [...declared].sort(),
      `${family(name)}: the app pages its buttons open differ from manifest.json app_links. ` +
        'If the change is intended, update app_links in the same change.',
    );
  });
}

test('every app_links entry names a template family and a known app page', () => {
  const families = new Set(Object.keys(manifest.templates).map(family));
  for (const [name, routes] of Object.entries(manifest.app_links)) {
    assert.ok(families.has(name), `${name}: app_links entry has no matching template`);
    for (const route of routes) {
      assert.ok(APP_ROUTES.includes(route), `${name}: ${route} is not in APP_ROUTES`);
    }
  }
});
