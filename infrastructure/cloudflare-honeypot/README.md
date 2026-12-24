# Cloudflare honeypot autoban

A scanner that requests a path no real visitor asks for (`/.env`, `/.git`, `/.aws`, `/wp-config`, `/phpmyadmin`) gets a 404, and its IP goes on the Cloudflare IP list `honeypot_ban`. One WAF custom rule challenges every IP on that list across the `tuleva.ee` zone. Bans last 24 hours.

- The Worker answers only its trap paths. Any other path is passed to the origin untouched, so a route set too wide cannot ban real visitors.
- Only clients without browser fetch metadata (`Sec-Fetch-Site`) are banned, so an image or link on another site cannot get our customers banned. Requests from another zone's Worker (`CF-Worker`) are not banned either, because all of them share one Cloudflare address.
- An IPv6 scanner is banned with its whole `/64`, since one host can rotate through it.
- A scanner hitting many trap paths in a row costs one API call: each Worker instance bans an IP range at most once every 10 minutes, and tries again on the next hit if Cloudflare rejected the ban. Cloudflare allows one pending list operation per account, so rejections do happen in bursts.
- A cron every 10 minutes lifts bans older than 24 hours. It only touches entries whose comment starts with `honeypot `. It reads the list 100 entries a page; on the Workers Free plan's 50 subrequests a run, that covers up to about 4,900 bans.
- WAF rules run before Workers, so a banned IP never reaches the Worker or the origin.
- The ban covers traffic through Cloudflare only. A request sent straight to an origin bypasses it.

## Tests

```sh
cd infrastructure/cloudflare-honeypot && node --test
```

## Setting it up

1. **List.** Free plan accounts get one custom list. Check that it is unused in Manage Account → Configurations → Lists, then create an IP list named `honeypot_ban` and note its ID.
2. **Worker token.** Create an account-owned API token (Manage Account → Account API Tokens) with only Account Filter Lists → Edit. An account-owned token does not share the API quota of the person who would have to switch the rule off.
3. **Secrets.** In this directory:
   ```sh
   npx wrangler secret put CF_API_TOKEN
   npx wrangler secret put CF_ACCOUNT_ID
   npx wrangler secret put CF_LIST_ID
   ```
4. **Deploy.** `npx wrangler deploy`. It needs `wrangler login`, or a deploy token with Workers Scripts → Edit and Zone → Workers Routes → Edit.
5. **Watch before enforcing.** With no WAF rule yet, the list fills but nobody is blocked. From an IP you do not need for a day (a phone hotspot or cloud shell, not the office), run `curl -i https://tuleva.ee/.env`. Expect a 404 and a new list entry. Let it run for a day and look for any IP that could be a real customer.
6. **Enforce.** Security → WAF → Custom rules → create rule `Honeypot bans`, ordered first, action Managed Challenge, expression:
   ```
   (ip.src in $honeypot_ban and not cf.client.bot and not starts_with(http.request.uri.path, "/api/") and not starts_with(http.request.uri.path, "/oauth/"))
   ```
   Verified bots such as Googlebot are never challenged. Neither are the app's API calls: a `fetch` cannot solve a challenge, so a customer who shares a mobile IP with a banned scanner would see the app break mid-session. They meet the challenge once, on page load, instead. To keep a scanner we run ourselves out of it, append `and not ip.src in {<its IPs>}`.

## Turning it off

- **Stop challenging:** disable the `Honeypot bans` rule. This takes effect at once.
- **Stop new bans:** delete the Worker's routes in the dashboard but keep the Worker, so its cron goes on lifting existing bans. A later `wrangler deploy` adds the routes back.
- **Remove it all:** disable the rule, delete the Worker, then delete the `honeypot_ban` list. Deleting the Worker while the rule is on leaves every current ban in place for good.
