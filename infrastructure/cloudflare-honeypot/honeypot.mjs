const CLOUDFLARE_API = 'https://api.cloudflare.com/client/v4';
const BAN_COMMENT_PREFIX = 'honeypot ';
const BAN_DURATION_MS = 24 * 60 * 60 * 1000;
const BAN_REPEAT_INTERVAL_MS = 10 * 60 * 1000;
const LIST_PAGE_SIZE = 100;
const TRAP_PATH_PREFIXES = ['/.env', '/.git', '/.aws', '/wp-config', '/phpmyadmin'];

function matchTrap(pathname) {
  const path = pathname.toLowerCase();
  return TRAP_PATH_PREFIXES.find((prefix) => path.startsWith(prefix));
}

function isBrowserRequest(request) {
  return request.headers.has('Sec-Fetch-Site');
}

function isWorkerSubrequest(request) {
  return request.headers.has('CF-Worker');
}

function ipv6Groups(ip) {
  const [head, tail] = ip.split('::');
  const headGroups = head ? head.split(':') : [];
  if (tail === undefined) {
    return headGroups;
  }
  const tailGroups = tail ? tail.split(':') : [];
  const zeroGroups = Array(8 - headGroups.length - tailGroups.length).fill('0');
  return [...headGroups, ...zeroGroups, ...tailGroups];
}

function bannedRange(ip) {
  if (!ip.includes(':')) {
    return ip;
  }
  const network = ipv6Groups(ip).slice(0, 4).map((group) => parseInt(group, 16).toString(16));
  return `${network.join(':')}::/64`;
}

function requireEnv(env, name) {
  const value = env[name];
  if (!value) {
    throw new Error(`Honeypot setting missing: name=${name}`);
  }
  return value;
}

function listItemsUrl(env) {
  return `${CLOUDFLARE_API}/accounts/${requireEnv(env, 'CF_ACCOUNT_ID')}/rules/lists/${requireEnv(env, 'CF_LIST_ID')}/items`;
}

function apiHeaders(env) {
  return { Authorization: `Bearer ${requireEnv(env, 'CF_API_TOKEN')}`, 'Content-Type': 'application/json' };
}

async function ban(fetchImpl, env, range, hostname, trap) {
  const response = await fetchImpl(listItemsUrl(env), {
    method: 'POST',
    headers: apiHeaders(env),
    body: JSON.stringify([{ ip: range, comment: `${BAN_COMMENT_PREFIX}${hostname}${trap}` }]),
  });
  if (!response.ok) {
    console.error(`Honeypot ban failed: status=${response.status}, trap=${trap}`);
  }
  return response.ok;
}

async function readListItems(fetchImpl, env) {
  const items = [];
  let cursor;
  do {
    const url = new URL(listItemsUrl(env));
    url.searchParams.set('per_page', String(LIST_PAGE_SIZE));
    if (cursor) {
      url.searchParams.set('cursor', cursor);
    }
    const response = await fetchImpl(url.toString(), { headers: apiHeaders(env) });
    if (!response.ok) {
      throw new Error(`Honeypot list read failed: status=${response.status}`);
    }
    const page = await response.json();
    items.push(...page.result);
    cursor = page.result_info?.cursors?.after;
  } while (cursor);
  return items;
}

function isExpiredBan(item, now) {
  return item.comment?.startsWith(BAN_COMMENT_PREFIX) && now - Date.parse(item.created_on) >= BAN_DURATION_MS;
}

async function liftExpiredBans(fetchImpl, env, now) {
  const expired = (await readListItems(fetchImpl, env)).filter((item) => isExpiredBan(item, now));
  if (expired.length === 0) {
    return;
  }
  const response = await fetchImpl(listItemsUrl(env), {
    method: 'DELETE',
    headers: apiHeaders(env),
    body: JSON.stringify({ items: expired.map(({ id }) => ({ id })) }),
  });
  if (!response.ok) {
    throw new Error(`Honeypot ban lift failed: status=${response.status}, count=${expired.length}`);
  }
}

export function createHoneypot(fetchImpl, clock) {
  const lastBanAt = new Map();

  async function banOnceInInterval(env, ip, hostname, trap) {
    const range = bannedRange(ip);
    const now = clock();
    if (now - (lastBanAt.get(range) ?? -Infinity) < BAN_REPEAT_INTERVAL_MS) {
      return;
    }
    lastBanAt.set(range, now);
    if (!(await ban(fetchImpl, env, range, hostname, trap))) {
      lastBanAt.delete(range);
    }
  }

  return {
    async fetch(request, env, ctx) {
      const url = new URL(request.url);
      const trap = matchTrap(url.pathname);
      if (!trap) {
        return fetchImpl(request);
      }
      if (!isBrowserRequest(request) && !isWorkerSubrequest(request)) {
        ctx.waitUntil(banOnceInInterval(env, request.headers.get('CF-Connecting-IP'), url.hostname, trap));
      }
      return new Response(null, { status: 404 });
    },
    async scheduled(controller, env) {
      await liftExpiredBans(fetchImpl, env, clock());
    },
  };
}

export default createHoneypot((...args) => fetch(...args), () => Date.now());
