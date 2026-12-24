import { createHash, randomBytes, timingSafeEqual } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { pathToFileURL } from 'node:url';

const template = readFileSync(new URL('../src/main/assets/remote-keyboard.html', import.meta.url), 'utf8');
const client = readFileSync(new URL('./keyboard.js', import.meta.url), 'utf8');
const token = () => randomBytes(16).toString('base64url');
const tokenPattern = /^[A-Za-z0-9_-]{22}$/;
const expiryMs = 120_000;
const maxSessions = 100;
const maxEnvelopeLength = 11 * 1024;
const maxCiphertextLength = Math.ceil((8192 + 16) * 4 / 3);

function origin(value) {
  const url = new URL(value);
  const isLocal = url.protocol === 'http:' && url.hostname === '127.0.0.1';
  if ((url.protocol !== 'https:' && !isLocal) || value !== url.origin) {
    throw new Error('Use a bare HTTPS origin or an HTTP loopback origin for local testing.');
  }
  return url.origin;
}

function matchesBearer(request, expected) {
  const actual = request.headers.authorization ?? '';
  const target = 'Bearer ' + expected;
  return actual.length === target.length && timingSafeEqual(Buffer.from(actual), Buffer.from(target));
}

async function readEnvelope(request) {
  if (request.headers['content-type']?.split(';')[0] !== 'application/json') return null;
  let raw = '';
  request.setEncoding('utf8');
  for await (const part of request) {
    raw += part;
    if (raw.length > maxEnvelopeLength) return null;
  }
  try {
    const { iv, ciphertext } = JSON.parse(raw);
    if (typeof iv !== 'string' || typeof ciphertext !== 'string' ||
        !/^[A-Za-z0-9_-]{16}$/.test(iv) || ciphertext.length < 23 || ciphertext.length > maxCiphertextLength ||
        !/^[A-Za-z0-9_-]+$/.test(ciphertext)) return null;
    return { iv, ciphertext };
  } catch {
    return null;
  }
}

export function createRelay({ publicOrigin, storefrontOrigins = [] }) {
  const endpoint = origin(publicOrigin);
  const allowedOrigins = new Set([endpoint, ...storefrontOrigins.map(origin)]);
  const sessions = new Map();
  // HTML parsing normalizes line endings before the browser checks the CSP hash.
  const script = 'const relayOrigin = ' + JSON.stringify(endpoint) + ';\n' + client.replace(/\r\n?/g, '\n');
  const digest = createHash('sha256').update(script).digest('base64');
  const page = template
    .replace('Local preview. Only the sample text can be sent.', 'Confirm the insertion on your watch. The QR code expires after two minutes.')
    .replace('<body data-kind="__FIELD_KIND__" data-sample="__PREVIEW_VALUE__">', '<body>')
    .replace(/<script>[\s\S]*<\/script>/, () => '<script>' + script + '</script>');
  const csp = "default-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'; " +
    "style-src 'unsafe-inline'; connect-src " + endpoint + "; script-src 'sha256-" + digest + "'";

  async function serve(request, response) {
    const requestOrigin = request.headers.origin;
    response.setHeader('Cache-Control', 'no-store');
    response.setHeader('X-Content-Type-Options', 'nosniff');
    response.setHeader('Referrer-Policy', 'no-referrer');
    response.setHeader('Vary', 'Origin');
    if (allowedOrigins.has(requestOrigin)) {
      response.setHeader('Access-Control-Allow-Origin', requestOrigin);
    }
    function reply(status, body) {
      response.statusCode = status;
      if (body === undefined) return response.end();
      response.setHeader('Content-Type', 'application/json; charset=utf-8');
      response.end(JSON.stringify(body));
    }

    const { pathname } = new URL(request.url, endpoint);
    if (request.method === 'GET' && (pathname === '/' || pathname === '/shopify/keyboard' || pathname === '/shopify/keyboard/')) {
      // Public, fixed markup. Shopify query parameters and storefront data are unused.
      response.setHeader('Content-Type', 'text/html; charset=utf-8');
      response.setHeader('Content-Security-Policy', csp);
      return response.end(page);
    }
    if (request.method === 'GET' && pathname === '/health') return reply(200, { status: 'ok' });

    if (requestOrigin && !allowedOrigins.has(requestOrigin)) return reply(403);
    if (request.method === 'OPTIONS' && pathname.startsWith('/demo/')) {
      response.setHeader('Access-Control-Allow-Headers', 'Authorization, Content-Type');
      response.setHeader('Access-Control-Allow-Methods', 'GET, POST');
      return reply(requestOrigin ? 204 : 403);
    }

    const now = Date.now();
    for (const [id, session] of sessions) {
      if (session.expiresAt <= now) sessions.delete(id);
    }
    if (request.method === 'POST' && pathname === '/demo/sessions') {
      if (requestOrigin) return reply(403);
      if (sessions.size >= maxSessions) return reply(503);
      const id = token();
      const sendToken = token();
      const receiveToken = token();
      sessions.set(id, { sendToken, receiveToken, expiresAt: now + expiryMs, envelope: null });
      return reply(201, { id, sendToken, receiveToken });
    }

    const route = /^\/demo\/sessions\/([^/]+)\/(phone|watch)$/.exec(pathname);
    if (!route || !tokenPattern.test(route[1])) return reply(404);
    const [, id, side] = route;
    const session = sessions.get(id);
    if (!session) return reply(404);
    if (side === 'phone') {
      // A same-origin browser GET can omit Origin, but still supplies Fetch Metadata.
      const sameOriginCheck = request.method === 'GET' && requestOrigin === undefined &&
        request.headers['sec-fetch-site'] === 'same-origin';
      if ((!allowedOrigins.has(requestOrigin) && !sameOriginCheck) || !matchesBearer(request, session.sendToken)) {
        return reply(403);
      }
      if (request.method === 'GET') return reply(204);
      if (request.method === 'POST') {
        const envelope = await readEnvelope(request);
        if (!envelope) return reply(400);
        if (sessions.get(id) !== session || Date.now() >= session.expiresAt) return reply(404);
        if (session.envelope !== null) return reply(409);
        session.envelope = envelope;
        return reply(204);
      }
    } else {
      if (requestOrigin || !matchesBearer(request, session.receiveToken)) return reply(403);
      if (request.method === 'GET') return session.envelope ? reply(200, session.envelope) : reply(204);
      if (request.method === 'DELETE') {
        sessions.delete(id);
        return reply(204);
      }
    }
    return reply(405);
  }

  return createServer({ requestTimeout: 6_000, headersTimeout: 5_000 }, (request, response) => {
    serve(request, response).catch(() => {
      if (!response.headersSent) response.writeHead(400);
      response.end();
    });
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const port = Number(process.env.PORT ?? 8787);
  if (process.env.PORT && !process.env.OXTAK_PUBLIC_ORIGIN) {
    throw new Error('Define OXTAK_PUBLIC_ORIGIN when configuring a listening PORT.');
  }
  const publicOrigin = process.env.OXTAK_PUBLIC_ORIGIN ?? 'http://127.0.0.1:' + port;
  const storefrontOrigins = (process.env.OXTAK_STOREFRONTS ?? 'https://oxtak.com').split(',').map(value => value.trim());
  const host = process.env.OXTAK_BIND_HOST ?? (publicOrigin.startsWith('https://') ? '0.0.0.0' : '127.0.0.1');
  createRelay({ publicOrigin, storefrontOrigins }).listen(port, host, () => console.log('Oxtak keyboard relay listening.'));
}
