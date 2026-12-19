// ============================================================================
// MeloPair email auth - PASTE-READY BUILD
//
// Generated from auth-email.js by build-dashboard.mjs. Do not edit by hand.
// Wrapped in one IIFE so it cannot collide with the existing bundle's top-level
// names. It exposes exactly one global: __melopairEmailAuth
//
// HOW TO USE (Cloudflare dashboard editor):
//   1. Ctrl+Home, add ONE blank line at the very top of index.js, paste this file.
//   2. Ctrl+F "async fetch(" and make these the first two lines of that body:
//        const emailAuth = await __melopairEmailAuth(request, env);
//        if (emailAuth) return emailAuth;
//   3. Deploy.
//
// NOTE: index.js there is an esbuild bundle of src/index.ts. This edit exists only
// in the dashboard and is replaced the next time you deploy from source, so mirror
// it into src/index.ts too.
// ============================================================================

var __melopairEmailAuth = (function () {
  // Workers WebCrypto rejects PBKDF2 above 100000, so this is the platform maximum.
  const PBKDF2_ITERATIONS = 100_000;
  const SESSION_TTL_MS = 30 * 24 * 60 * 60 * 1000; // 30 days, matching the app's expectations
  const REFRESH_TTL_MS = 60 * 24 * 60 * 60 * 1000; // 60 days
  const MAX_BODY_BYTES = 8 * 1024;
  const MIN_PASSWORD_LENGTH = 8;
  const MAX_PASSWORD_LENGTH = 200;
  const MAX_EMAIL_LENGTH = 254;
  const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;

  const DB_ENV_NAMES = ['DB', 'DATABASE', 'D1', 'DB_MAIN'];
  const SECRET_ENV_NAMES = ['JWT_SECRET', 'AUTH_SECRET', 'TOKEN_SECRET', 'JWT_KEY', 'SIGNING_SECRET'];

  // Best-effort per-isolate throttle. Isolates are recycled, so treat this as a
  // speed bump, not a hard quota; pair it with a WAF rate-limiting rule.
  const MAX_ATTEMPTS = 10;
  const ATTEMPT_WINDOW_MS = 5 * 60 * 1000;
  const attempts = new Map();

  const EMAIL_AUTH_PATHS = ['/auth/register', '/auth/login', '/auth/refresh'];

  const encoder = new TextEncoder();

  // ---------------------------------------------------------------------------
  // binding resolution
  // ---------------------------------------------------------------------------

  function looksLikeD1(value) {
    return Boolean(value) && typeof value.prepare === 'function';
  }

  function resolveDb(env) {
    if (!env) return null;
    for (const name of DB_ENV_NAMES) {
      if (looksLikeD1(env[name])) return env[name];
    }
    // Any D1-shaped binding, whatever it happens to be called (e.g. melopair_db).
    for (const key of Object.keys(env)) {
      if (looksLikeD1(env[key])) return env[key];
    }
    return null;
  }

  function resolveSecret(env) {
    if (!env) return null;
    for (const name of SECRET_ENV_NAMES) {
      const value = env[name];
      if (typeof value === 'string' && value.length >= 16) return value;
    }
    // Fall back to an obviously auth-related variable, but only when exactly one
    // matches - never guess between candidates, and never log a value.
    const candidates = Object.keys(env).filter((key) => {
      const value = env[key];
      return /(jwt|secret|token|key)/i.test(key) && typeof value === 'string' && value.length >= 16;
    });
    if (candidates.length === 1) return env[candidates[0]];
    if (candidates.length > 1) {
      console.warn(
        'email-auth: ambiguous signing secret, refusing to guess. Set JWT_SECRET. Candidates by name only:',
        candidates.join(', ')
      );
    } else {
      console.warn(
        'email-auth: no signing secret found. Set JWT_SECRET. Variables present (names only):',
        Object.keys(env || {})
          .filter((key) => !looksLikeD1(env[key]))
          .join(', ')
      );
    }
    return null;
  }

  // ---------------------------------------------------------------------------
  // helpers
  // ---------------------------------------------------------------------------

  function json(data, status = 200) {
    return new Response(JSON.stringify(data), {
      status,
      headers: {
        'content-type': 'application/json; charset=utf-8',
        'cache-control': 'no-store',
      },
    });
  }

  function fail(status, error) {
    return json({ error }, status);
  }

  function bytesToB64(bytes) {
    let binary = '';
    for (const byte of bytes) binary += String.fromCharCode(byte);
    return btoa(binary);
  }

  function b64ToBytes(value) {
    const binary = atob(value);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i += 1) bytes[i] = binary.charCodeAt(i);
    return bytes;
  }

  function b64url(bytes) {
    return bytesToB64(bytes).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }

  function randomHex(byteLength) {
    const bytes = crypto.getRandomValues(new Uint8Array(byteLength));
    return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  }

  async function sha256Hex(value) {
    const digest = await crypto.subtle.digest('SHA-256', encoder.encode(value));
    return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
  }

  function timingSafeEqual(a, b) {
    if (a.length !== b.length) return false;
    let diff = 0;
    for (let i = 0; i < a.length; i += 1) diff |= a[i] ^ b[i];
    return diff === 0;
  }

  async function pbkdf2(password, salt, iterations) {
    const key = await crypto.subtle.importKey('raw', encoder.encode(password), 'PBKDF2', false, [
      'deriveBits',
    ]);
    const bits = await crypto.subtle.deriveBits(
      { name: 'PBKDF2', salt, iterations, hash: 'SHA-256' },
      key,
      256
    );
    return new Uint8Array(bits);
  }

  async function hashPassword(password) {
    const salt = crypto.getRandomValues(new Uint8Array(16));
    const derived = await pbkdf2(password, salt, PBKDF2_ITERATIONS);
    return `pbkdf2$${PBKDF2_ITERATIONS}$${bytesToB64(salt)}$${bytesToB64(derived)}`;
  }

  async function verifyPassword(password, stored) {
    const parts = String(stored || '').split('$');
    if (parts.length !== 4 || parts[0] !== 'pbkdf2') return false;
    const iterations = Number(parts[1]);
    if (!Number.isFinite(iterations) || iterations < 1000) return false;
    const expected = b64ToBytes(parts[3]);
    const actual = await pbkdf2(password, b64ToBytes(parts[2]), iterations);
    return timingSafeEqual(actual, expected);
  }

  async function signJwt(payload, secret) {
    const header = b64url(encoder.encode(JSON.stringify({ alg: 'HS256', typ: 'JWT' })));
    const body = b64url(encoder.encode(JSON.stringify(payload)));
    const data = `${header}.${body}`;
    const key = await crypto.subtle.importKey(
      'raw',
      encoder.encode(secret),
      { name: 'HMAC', hash: 'SHA-256' },
      false,
      ['sign']
    );
    const signature = new Uint8Array(await crypto.subtle.sign('HMAC', key, encoder.encode(data)));
    return `${data}.${b64url(signature)}`;
  }

  function clientIp(request) {
    return (
      request.headers.get('CF-Connecting-IP') || request.headers.get('X-Forwarded-For') || 'unknown'
    );
  }

  function throttle(key) {
    const now = Date.now();
    if (attempts.size > 5000) attempts.clear();
    const entry = attempts.get(key);
    if (!entry || now - entry.first > ATTEMPT_WINDOW_MS) {
      attempts.set(key, { count: 1, first: now });
      return true;
    }
    entry.count += 1;
    return entry.count <= MAX_ATTEMPTS;
  }

  function clearThrottle(key) {
    attempts.delete(key);
  }

  async function readJsonObject(request) {
    const text = await request.text();
    if (!text || text.length > MAX_BODY_BYTES) return null;
    let parsed;
    try {
      parsed = JSON.parse(text);
    } catch {
      return null;
    }
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
    return parsed;
  }

  function normalizeEmail(value) {
    return typeof value === 'string' ? value.trim().toLowerCase() : '';
  }

  // ---------------------------------------------------------------------------
  // storage
  // ---------------------------------------------------------------------------

  let schemaReady = false;

  async function ensureSchema(db) {
    if (schemaReady) return;
    await db.batch([
      db.prepare(
        `CREATE TABLE IF NOT EXISTS email_accounts (
           uid           TEXT PRIMARY KEY,
           email         TEXT NOT NULL UNIQUE,
           name          TEXT NOT NULL DEFAULT '',
           password_hash TEXT NOT NULL,
           created_at    INTEGER NOT NULL,
           updated_at    INTEGER NOT NULL
         )`
      ),
      db.prepare(
        `CREATE TABLE IF NOT EXISTS refresh_tokens (
           token_hash TEXT PRIMARY KEY,
           uid        TEXT NOT NULL,
           expires_at INTEGER NOT NULL,
           created_at INTEGER NOT NULL
         )`
      ),
      db.prepare('CREATE INDEX IF NOT EXISTS idx_refresh_tokens_uid ON refresh_tokens(uid)'),
    ]);
    schemaReady = true;
  }

  // ---------------------------------------------------------------------------
  // sessions
  // ---------------------------------------------------------------------------

  function displayNameFor(account) {
    const name = (account.name || '').trim();
    if (name) return name;
    const local = String(account.email || '').split('@')[0];
    return local || 'MeloPair User';
  }

  async function issueSession(ctx, account) {
    const now = Date.now();
    const expiresAtMs = now + SESSION_TTL_MS;

    // Emit both `sub` and `uid` so this stays compatible with whichever claim the
    // existing /sync/* verifier reads.
    const token = await signJwt(
      {
        sub: account.uid,
        uid: account.uid,
        email: account.email,
        iat: Math.floor(now / 1000),
        exp: Math.floor(expiresAtMs / 1000),
      },
      ctx.secret
    );

    const refreshToken = randomHex(32);
    const refreshHash = await sha256Hex(refreshToken);
    await ctx.db
      .prepare('INSERT INTO refresh_tokens (token_hash, uid, expires_at, created_at) VALUES (?, ?, ?, ?)')
      .bind(refreshHash, account.uid, now + REFRESH_TTL_MS, now)
      .run();

    return {
      token,
      expiresAtMs,
      refreshToken,
      user: { uid: account.uid, email: account.email, name: displayNameFor(account) },
    };
  }

  // ---------------------------------------------------------------------------
  // handlers
  // ---------------------------------------------------------------------------

  async function handleRegister(request, ctx) {
    const body = await readJsonObject(request);
    if (!body) return fail(400, 'Malformed request body');

    const email = normalizeEmail(body.email);
    const password = typeof body.password === 'string' ? body.password : '';

    if (!email || email.length > MAX_EMAIL_LENGTH || !EMAIL_RE.test(email)) {
      return fail(400, 'Enter a valid email address');
    }
    if (typeof body.password !== 'string' || password.length < MIN_PASSWORD_LENGTH) {
      return fail(400, `Password must be at least ${MIN_PASSWORD_LENGTH} characters`);
    }
    if (password.length > MAX_PASSWORD_LENGTH) return fail(400, 'Password is too long');

    const existing = await ctx.db
      .prepare('SELECT uid FROM email_accounts WHERE email = ?')
      .bind(email)
      .first();
    if (existing) return fail(409, 'That email is already registered');

    const now = Date.now();
    const account = {
      uid: `email_${crypto.randomUUID().replace(/-/g, '').slice(0, 24)}`,
      email,
      name: typeof body.name === 'string' ? body.name.trim().slice(0, 80) : '',
      password_hash: await hashPassword(password),
    };

    try {
      await ctx.db
        .prepare(
          `INSERT INTO email_accounts (uid, email, name, password_hash, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?)`
        )
        .bind(account.uid, account.email, account.name, account.password_hash, now, now)
        .run();
    } catch (err) {
      // Lost a race against a concurrent registration for the same email.
      if (String(err && err.message).toLowerCase().includes('unique')) {
        return fail(409, 'That email is already registered');
      }
      throw err;
    }

    return json(await issueSession(ctx, account), 201);
  }

  async function handleLogin(request, ctx) {
    const body = await readJsonObject(request);
    if (!body) return fail(400, 'Malformed request body');

    const email = normalizeEmail(body.email);
    const password = typeof body.password === 'string' ? body.password : '';
    if (!email || !password) return fail(401, 'Wrong email or password');

    const throttleKey = `${clientIp(request)}:${email}`;
    if (!throttle(throttleKey)) return fail(429, 'Too many attempts. Wait a minute and try again');

    const account = await ctx.db
      .prepare('SELECT uid, email, name, password_hash FROM email_accounts WHERE email = ?')
      .bind(email)
      .first();

    // Always run the KDF so a missing account and a wrong password cost the same.
    const storedHash = account
      ? account.password_hash
      : `pbkdf2$${PBKDF2_ITERATIONS}$${bytesToB64(new Uint8Array(16))}$${bytesToB64(new Uint8Array(32))}`;
    const ok = await verifyPassword(password, storedHash);
    if (!account || !ok) return fail(401, 'Wrong email or password');

    clearThrottle(throttleKey);
    return json(await issueSession(ctx, account));
  }

  async function handleRefresh(request, ctx) {
    const body = await readJsonObject(request);
    if (!body) return fail(400, 'Malformed request body');

    const presented = typeof body.refreshToken === 'string' ? body.refreshToken : '';
    if (!presented || presented.length > 200) return fail(401, 'Session expired');

    const tokenHash = await sha256Hex(presented);
    const row = await ctx.db
      .prepare('SELECT token_hash, uid, expires_at FROM refresh_tokens WHERE token_hash = ?')
      .bind(tokenHash)
      .first();

    if (!row) return fail(401, 'Session expired');
    if (Number(row.expires_at) <= Date.now()) {
      await ctx.db.prepare('DELETE FROM refresh_tokens WHERE token_hash = ?').bind(tokenHash).run();
      return fail(401, 'Session expired');
    }

    const account = await ctx.db
      .prepare('SELECT uid, email, name FROM email_accounts WHERE uid = ?')
      .bind(row.uid)
      .first();
    if (!account) {
      await ctx.db.prepare('DELETE FROM refresh_tokens WHERE token_hash = ?').bind(tokenHash).run();
      return fail(401, 'Session expired');
    }

    // Rotate: the presented token is single-use.
    await ctx.db.prepare('DELETE FROM refresh_tokens WHERE token_hash = ?').bind(tokenHash).run();
    return json(await issueSession(ctx, account));
  }

  const ROUTES = {
    '/auth/register': handleRegister,
    '/auth/login': handleLogin,
    '/auth/refresh': handleRefresh,
  };

  /**
   * Returns a Response when `request` targets an email-auth route, or null so the
   * caller can continue with its own routing.
   */
  async function handleEmailAuth(request, env) {
    let pathname;
    try {
      pathname = new URL(request.url).pathname.replace(/\/+$/, '') || '/';
    } catch {
      return null;
    }

    const handler = ROUTES[pathname];
    if (!handler) return null;

    if (request.method !== 'POST') {
      return new Response(JSON.stringify({ error: 'Method not allowed' }), {
        status: 405,
        headers: { 'content-type': 'application/json; charset=utf-8', allow: 'POST' },
      });
    }

    const db = resolveDb(env);
    if (!db) {
      return fail(500, 'Auth storage is not configured: bind a D1 database as DB');
    }
    const secret = resolveSecret(env);
    if (!secret) {
      return fail(
        500,
        'Auth signing secret is not configured: set JWT_SECRET (or AUTH_SECRET) to the same value that signs your Google sessions'
      );
    }

    try {
      await ensureSchema(db);
      return await handler(request, { db, secret });
    } catch (err) {
      console.error('email-auth error', err && err.stack ? err.stack : err);
      return fail(500, 'Authentication failed. Try again shortly');
    }
  }

  return handleEmailAuth;
})();
