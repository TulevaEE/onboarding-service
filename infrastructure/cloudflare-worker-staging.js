/**
 * CloudFlare Worker for staging.tuleva.ee
 * Routes /api/* and /oauth/* requests to backend (stripping /api prefix), everything else to S3
 * Route: staging.tuleva.ee/*
 * Architecture:
 * - Visitors access: https://staging.tuleva.ee (HTTPS via CloudFlare)
 * - Worker routes /api/authenticate → https://onboarding-service-staging.tuleva.ee/authenticate (HTTPS)
 * - Worker routes /api/v1/* → https://onboarding-service-staging.tuleva.ee/v1/* (HTTPS)
 * - Worker routes /oauth/* → https://onboarding-service-staging.tuleva.ee/oauth/* (HTTPS)
 * - Worker routes other requests to: http://staging.tuleva.ee.s3-website.eu-central-1.amazonaws.com (HTTP)
 * - S3 website endpoints only support HTTP, worker handles the protocol translation
 *
 * Secret: set the encrypted variable WORKER_SECRET in the Cloudflare Dashboard (Worker → Settings → Variables and Secrets)
 * to the backend's CLOUDFLARE_WORKER_SECRET; without it the visitor's IP and country are not sent to the backend
 *
 * Testing:
 * curl -X POST https://staging.tuleva.ee/api/authenticate \
 *   -H "Content-Type: application/json" \
 *   -d '{"phoneNumber":"test","personalCode":"test","type":"MOBILE_ID"}'
 *
 * curl -X POST https://staging.tuleva.ee/oauth/refresh-token \
 *   -H "Content-Type: application/json" \
 *   -d '{"refresh_token":"test"}'
 */

const BACKEND_HOSTNAME = 'onboarding-service-staging.tuleva.ee';

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    // Route API and OAuth requests to staging ECS backend (HTTPS)
    // IMPORTANT: Strip /api prefix since backend endpoints don't use it; /oauth/* paths keep theirs
    if (url.pathname.startsWith('/api/') || url.pathname.startsWith('/oauth/')) {
      const backendUrl = new URL(request.url);
      backendUrl.protocol = 'https:';
      backendUrl.hostname = BACKEND_HOSTNAME;

      // Strip /api prefix: /api/authenticate → /authenticate, /api/v1/funds → /v1/funds
      backendUrl.pathname = backendUrl.pathname.replace(/^\/api/, '');

      return fetch(backendUrl.toString(), {
        method: request.method,
        headers: backendHeaders(request, env),
        body: request.body,
        redirect: 'manual',
      });
    }

    // Route everything else to S3 website endpoint (HTTP)
    // S3 website endpoints only support HTTP, not HTTPS
    const s3Url = new URL(request.url);
    s3Url.protocol = 'http:';
    s3Url.hostname = 'staging.tuleva.ee.s3-website.eu-central-1.amazonaws.com';

    return fetch(s3Url.toString(), {
      method: request.method,
      headers: request.headers,
    });
  },
};

// The backend is reached through Cloudflare as well, so it only ever sees a Cloudflare address.
// Whatever the visitor sent under these names is overwritten or dropped.
function backendHeaders(request, env) {
  const headers = new Headers(request.headers);
  const secret = env.WORKER_SECRET;
  setOrDelete(headers, 'X-Tuleva-Worker-Secret', secret);
  setOrDelete(headers, 'X-Tuleva-Client-IP', secret && request.headers.get('CF-Connecting-IP'));
  setOrDelete(headers, 'X-Tuleva-Client-Country', secret && request.cf?.country);
  return headers;
}

function setOrDelete(headers, name, value) {
  if (value) {
    headers.set(name, value);
  } else {
    headers.delete(name);
  }
}
