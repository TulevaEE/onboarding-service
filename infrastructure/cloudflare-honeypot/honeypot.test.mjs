import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHoneypot } from './honeypot.mjs';

const env = { CF_API_TOKEN: 'test-token', CF_ACCOUNT_ID: 'account-1', CF_LIST_ID: 'list-1' };
const LIST_ITEMS_URL = 'https://api.cloudflare.com/client/v4/accounts/account-1/rules/lists/list-1/items';
const NOW = Date.parse('2026-12-24T12:00:00Z');
const MINUTE = 60 * 1000;
const HOUR = 60 * MINUTE;

function fakeCloudflare(respond = () => Response.json({ success: true })) {
  const calls = [];
  const fetchImpl = async (input, init = {}) => {
    const call = input instanceof Request
      ? { passedThrough: input.url }
      : { url: input, method: init.method ?? 'GET', headers: init.headers, body: init.body && JSON.parse(init.body) };
    calls.push(call);
    return input instanceof Request ? new Response('origin') : respond(call);
  };
  return { calls, fetchImpl };
}

function honeypotAt(fetchImpl, clock = () => NOW) {
  return createHoneypot(fetchImpl, clock);
}

async function visit(honeypot, url, ip, headers = {}) {
  const pending = [];
  const ctx = { waitUntil: (promise) => pending.push(promise) };
  const response = await honeypot.fetch(
    new Request(url, { headers: { 'CF-Connecting-IP': ip, ...headers } }), env, ctx);
  await Promise.all(pending);
  return response;
}

function bannedRanges(calls) {
  return calls.filter((call) => call.method === 'POST').map((call) => call.body[0].ip);
}

test('bans the visitor who requests /.env and answers 404', async () => {
  const { calls, fetchImpl } = fakeCloudflare();

  const response = await visit(honeypotAt(fetchImpl), 'https://tuleva.ee/.env', '203.0.113.7');

  assert.equal(response.status, 404);
  assert.deepEqual(calls, [{
    url: LIST_ITEMS_URL,
    method: 'POST',
    headers: { Authorization: 'Bearer test-token', 'Content-Type': 'application/json' },
    body: [{ ip: '203.0.113.7', comment: 'honeypot tuleva.ee/.env' }],
  }]);
});

test('bans a trap path whatever its letter case', async () => {
  const { calls, fetchImpl } = fakeCloudflare();

  const response = await visit(honeypotAt(fetchImpl), 'https://pension.tuleva.ee/phpMyAdmin/index.php', '203.0.113.8');

  assert.equal(response.status, 404);
  assert.deepEqual(calls.map((call) => call.body), [[{ ip: '203.0.113.8', comment: 'honeypot pension.tuleva.ee/phpmyadmin' }]]);
});

test('bans the whole /64 of an IPv6 visitor, since one host can rotate through it', async () => {
  const { calls, fetchImpl } = fakeCloudflare();
  const honeypot = honeypotAt(fetchImpl);

  await visit(honeypot, 'https://tuleva.ee/.git/config', '2001:db8:85a3:12:abcd::1');
  await visit(honeypot, 'https://tuleva.ee/.aws/credentials', '2001:0DB8::42');

  assert.deepEqual(bannedRanges(calls), ['2001:db8:85a3:12::/64', '2001:db8:0:0::/64']);
});

test('passes an ordinary path through to the origin without banning, so a too-wide route cannot ban real visitors', async () => {
  const { calls, fetchImpl } = fakeCloudflare();

  const response = await visit(honeypotAt(fetchImpl), 'https://pension.tuleva.ee/api/v1/funds', '203.0.113.9');

  assert.equal(await response.text(), 'origin');
  assert.deepEqual(calls, [{ passedThrough: 'https://pension.tuleva.ee/api/v1/funds' }]);
});

test('still answers 404 when Cloudflare rejects the ban', async () => {
  const { fetchImpl } = fakeCloudflare(() => new Response('{}', { status: 500 }));

  const response = await visit(honeypotAt(fetchImpl), 'https://tuleva.ee/wp-config.php.bak', '203.0.113.10');

  assert.equal(response.status, 404);
});

test('does not ban a browser that another site sent to a trap, so an embedded image cannot ban our customers', async () => {
  const { calls, fetchImpl } = fakeCloudflare();

  const response = await visit(honeypotAt(fetchImpl), 'https://tuleva.ee/.env', '203.0.113.11',
    { 'Sec-Fetch-Site': 'cross-site', 'Sec-Fetch-Dest': 'image' });

  assert.equal(response.status, 404);
  assert.deepEqual(calls, []);
});

test("does not ban a request from another zone's Worker, since all of them share one Cloudflare address", async () => {
  const { calls, fetchImpl } = fakeCloudflare();

  const response = await visit(honeypotAt(fetchImpl), 'https://tuleva.ee/.env', '2a06:98c0:3600::103',
    { 'CF-Worker': 'example.com' });

  assert.equal(response.status, 404);
  assert.deepEqual(calls, []);
});

test('bans a scanner once however many trap paths it requests in a row', async () => {
  const { calls, fetchImpl } = fakeCloudflare();
  const honeypot = honeypotAt(fetchImpl);

  await visit(honeypot, 'https://tuleva.ee/.env', '203.0.113.12');
  await visit(honeypot, 'https://tuleva.ee/.env.local', '203.0.113.12');
  await visit(honeypot, 'https://tuleva.ee/.git/HEAD', '203.0.113.12');

  assert.deepEqual(bannedRanges(calls), ['203.0.113.12']);
});

test('bans the same scanner again once ten minutes have passed', async () => {
  const { calls, fetchImpl } = fakeCloudflare();
  let now = NOW;
  const honeypot = honeypotAt(fetchImpl, () => now);

  await visit(honeypot, 'https://tuleva.ee/.env', '203.0.113.13');
  now += 10 * MINUTE;
  await visit(honeypot, 'https://tuleva.ee/.env', '203.0.113.13');

  assert.deepEqual(bannedRanges(calls), ['203.0.113.13', '203.0.113.13']);
});

test('tries the ban again on the next trap hit when Cloudflare rejected it', async () => {
  let rejectNext = true;
  const { calls, fetchImpl } = fakeCloudflare(() => {
    const status = rejectNext ? 429 : 200;
    rejectNext = false;
    return new Response('{}', { status });
  });
  const honeypot = honeypotAt(fetchImpl);

  await visit(honeypot, 'https://tuleva.ee/.env', '203.0.113.14');
  await visit(honeypot, 'https://tuleva.ee/.git/config', '203.0.113.14');

  assert.deepEqual(bannedRanges(calls), ['203.0.113.14', '203.0.113.14']);
});

function listItem(id, comment, hoursAgo) {
  return { id, ip: '203.0.113.20', comment, created_on: new Date(NOW - hoursAgo * HOUR).toISOString() };
}

function listPages(...pages) {
  return (call) => {
    if (call.method !== 'GET') {
      return Response.json({ success: true });
    }
    const cursor = new URL(call.url).searchParams.get('cursor');
    const index = cursor === null ? 0 : Number(cursor);
    const after = index + 1 < pages.length ? String(index + 1) : undefined;
    return Response.json({ success: true, result: pages[index], result_info: { cursors: { after } } });
  };
}

async function liftExpiredBans(fetchImpl) {
  await honeypotAt(fetchImpl).scheduled({ cron: '*/10 * * * *' }, env);
}

test('lifts bans older than 24 hours and keeps the newer ones', async () => {
  const { calls, fetchImpl } = fakeCloudflare(listPages([
    listItem('expired', 'honeypot tuleva.ee/.env', 25),
    listItem('fresh', 'honeypot tuleva.ee/.git', 23),
  ]));

  await liftExpiredBans(fetchImpl);

  assert.deepEqual(calls.filter((call) => call.method === 'DELETE'), [{
    url: LIST_ITEMS_URL,
    method: 'DELETE',
    headers: { Authorization: 'Bearer test-token', 'Content-Type': 'application/json' },
    body: { items: [{ id: 'expired' }] },
  }]);
});

test('never lifts list entries the honeypot did not add', async () => {
  const { calls, fetchImpl } = fakeCloudflare(listPages([listItem('manual', 'office allowlist', 500)]));

  await liftExpiredBans(fetchImpl);

  assert.deepEqual(calls.filter((call) => call.method === 'DELETE'), []);
});

test('reads every page of the list, 100 entries at a time, before lifting bans', async () => {
  const { calls, fetchImpl } = fakeCloudflare(listPages(
    [listItem('first-page', 'honeypot tuleva.ee/.env', 30)],
    [listItem('second-page', 'honeypot tuleva.ee/.aws', 30)],
  ));

  await liftExpiredBans(fetchImpl);

  assert.deepEqual(calls.filter((call) => call.method === 'GET').map((call) => call.url), [
    `${LIST_ITEMS_URL}?per_page=100`,
    `${LIST_ITEMS_URL}?per_page=100&cursor=1`,
  ]);
  assert.deepEqual(calls.filter((call) => call.method === 'DELETE').map((call) => call.body), [
    { items: [{ id: 'first-page' }, { id: 'second-page' }] },
  ]);
});

test('fails the run when the list cannot be read, so the dashboard shows the error', async () => {
  const { fetchImpl } = fakeCloudflare(() => new Response('{}', { status: 403 }));

  await assert.rejects(liftExpiredBans(fetchImpl));
});
