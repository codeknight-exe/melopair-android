var __defProp = Object.defineProperty;
var __name = (target, value) => __defProp(target, "name", { value, configurable: true });

// src/index.ts
var CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, Authorization"
};
function jsonResponse(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json", ...CORS_HEADERS }
  });
}
__name(jsonResponse, "jsonResponse");
function base64UrlEncode(input) {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (let i = 0; i < bytes.length; i++)
    binary += String.fromCharCode(bytes[i]);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
__name(base64UrlEncode, "base64UrlEncode");
function base64UrlDecode(str) {
  const padded = str.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((str.length + 3) % 4);
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++)
    bytes[i] = binary.charCodeAt(i);
  return bytes;
}
__name(base64UrlDecode, "base64UrlDecode");
async function signJwt(payload, secret) {
  const header = base64UrlEncode(JSON.stringify({ alg: "HS256", typ: "JWT" }));
  const body = base64UrlEncode(JSON.stringify(payload));
  const data = `${header}.${body}`;
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret || "melopair-dev-secret"),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(data));
  return `${data}.${base64UrlEncode(new Uint8Array(sig))}`;
}
__name(signJwt, "signJwt");
async function verifyJwt(token, secret) {
  try {
    const parts = token.split(".");
    if (parts.length !== 3)
      return null;
    const [header, body, sig] = parts;
    const key = await crypto.subtle.importKey(
      "raw",
      new TextEncoder().encode(secret || "melopair-dev-secret"),
      { name: "HMAC", hash: "SHA-256" },
      false,
      ["verify"]
    );
    const valid = await crypto.subtle.verify(
      "HMAC",
      key,
      base64UrlDecode(sig),
      new TextEncoder().encode(`${header}.${body}`)
    );
    if (!valid)
      return null;
    const payload = JSON.parse(new TextDecoder().decode(base64UrlDecode(body)));
    if (payload.exp < Math.floor(Date.now() / 1e3))
      return null;
    return payload;
  } catch {
    return null;
  }
}
__name(verifyJwt, "verifyJwt");
async function authenticate(request, env) {
  const auth = request.headers.get("Authorization") || "";
  if (!auth.startsWith("Bearer "))
    return null;
  return verifyJwt(auth.slice(7).trim(), env.JWT_SECRET);
}
__name(authenticate, "authenticate");
var src_default = {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }
    const emailAuth = await __melopairEmailAuth(request, env);
    if (emailAuth) return emailAuth;
    const url = new URL(request.url);
    const path = url.pathname;
    if (request.method === "POST" && path === "/auth/google") {
      try {
        const body = await request.json();
        const idToken = body.idToken || body.id_token;
        const code = body.code;
        const redirectUri = body.redirectUri || body.redirect_uri;
        if (!idToken && !code) {
          return jsonResponse({ error: "Missing idToken or code" }, 400);
        }
        const expectedClientId = (env.GOOGLE_CLIENT_ID || "19402606302-vruiukllimhuptv5jvg9ilthsmkeeae1.apps.googleusercontent.com").trim();
        let resolvedIdToken = idToken || null;
        let info = null;
        if (!resolvedIdToken && code) {
          const clientSecret = (env.GOOGLE_CLIENT_SECRET || "").trim();
          const tokenParams = new URLSearchParams({
            code,
            client_id: expectedClientId,
            client_secret: clientSecret,
            redirect_uri: redirectUri || "http://127.0.0.1:48213/callback",
            grant_type: "authorization_code"
          });
          const tokenRes = await fetch("https://oauth2.googleapis.com/token", {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded" },
            body: tokenParams.toString()
          });
          const tokenData = await tokenRes.json();
          if (!tokenRes.ok || tokenData.error) {
            return jsonResponse(
              { error: tokenData.error_description || tokenData.error || "Google token exchange failed" },
              400
            );
          }
          if (tokenData.id_token) {
            resolvedIdToken = tokenData.id_token;
          } else if (tokenData.access_token) {
            const userInfoRes = await fetch("https://www.googleapis.com/oauth2/v3/userinfo", {
              headers: { Authorization: `Bearer ${tokenData.access_token}` }
            });
            if (!userInfoRes.ok) {
              return jsonResponse({ error: "Failed to fetch Google userinfo" }, 401);
            }
            info = await userInfoRes.json();
          } else {
            return jsonResponse({ error: "Google token response missing id_token and access_token" }, 400);
          }
        }
        if (resolvedIdToken) {
          const googleRes = await fetch(`https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(resolvedIdToken)}`);
          if (!googleRes.ok) {
            return jsonResponse({ error: "Invalid Google ID token" }, 401);
          }
          const tokenInfo = await googleRes.json();
          if (idToken && tokenInfo.aud !== "19402606302-vruiukllimhuptv5jvg9ilthsmkeeae1.apps.googleusercontent.com") {
            return jsonResponse({ error: "Client ID mismatch: got " + (tokenInfo.aud || "none") }, 401);
          }
          info = tokenInfo;
        }
        if (!info || !info.sub)
          return jsonResponse({ error: "Google token missing sub" }, 401);
        const verifiedInfo = info;
        const now = Date.now();
        await env.DB.prepare(
          `INSERT INTO users (uid, email, name, avatar_url, updated_at)
           VALUES (?1, ?2, ?3, ?4, ?5)
           ON CONFLICT(uid) DO UPDATE SET
             email = excluded.email,
             name = excluded.name,
             avatar_url = excluded.avatar_url,
             updated_at = excluded.updated_at`
        ).bind(verifiedInfo.sub, verifiedInfo.email || "", verifiedInfo.name || "MeloPair User", verifiedInfo.picture || "", now).run();
        const exp = Math.floor(now / 1e3) + 60 * 60 * 24 * 30;
        const jwt = await signJwt(
          { sub: verifiedInfo.sub, email: verifiedInfo.email, name: verifiedInfo.name, iss: env.JWT_ISSUER || "melopair-cloudflare", exp },
          env.JWT_SECRET
        );
        return jsonResponse({
          ok: true,
          token: jwt,
          idToken: resolvedIdToken,
          expiresAtMs: exp * 1e3,
          user: {
            uid: verifiedInfo.sub,
            email: verifiedInfo.email || "",
            name: verifiedInfo.name || "MeloPair User",
            avatar_url: verifiedInfo.picture || "",
            avatarUrl: verifiedInfo.picture || "",
            photoUrl: verifiedInfo.picture || ""
          }
        });
      } catch (err) {
        return jsonResponse({ error: err.message }, 500);
      }
    }
    if (request.method === "POST" && path === "/sync/push") {
      const user = await authenticate(request, env);
      if (!user)
        return jsonResponse({ error: "Unauthorized" }, 401);
      const body = await request.json();
      const stmts = [];
      for (const s of body.liked_songs || []) {
        stmts.push(
          env.DB.prepare(
            `INSERT INTO liked_songs (uid, track_id, title, artist, artwork_url, duration_ms, source, added_at, deleted)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
             ON CONFLICT(uid, track_id) DO UPDATE SET
               title = excluded.title,
               artist = excluded.artist,
               artwork_url = excluded.artwork_url,
               duration_ms = excluded.duration_ms,
               source = excluded.source,
               added_at = excluded.added_at,
               deleted = excluded.deleted
             WHERE excluded.added_at >= liked_songs.added_at`
          ).bind(
            user.sub,
            s.track_id,
            s.title,
            s.artist,
            s.artwork_url || "",
            s.duration_ms || 0,
            s.source || "youtube",
            s.added_at,
            s.deleted || 0
          )
        );
      }
      for (const p of body.playlists || []) {
        stmts.push(
          env.DB.prepare(
            `INSERT INTO playlists (uid, playlist_id, name, tracks_json, updated_at, deleted)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)
             ON CONFLICT(uid, playlist_id) DO UPDATE SET
               name = excluded.name,
               tracks_json = excluded.tracks_json,
               updated_at = excluded.updated_at,
               deleted = excluded.deleted
             WHERE excluded.updated_at >= playlists.updated_at`
          ).bind(user.sub, p.playlist_id, p.name, p.tracks_json, p.updated_at, p.deleted || 0)
        );
      }
      for (const o of body.lyric_offsets || []) {
        stmts.push(
          env.DB.prepare(
            `INSERT INTO lyric_offsets (uid, track_id, offset_ms, updated_at)
             VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT(uid, track_id) DO UPDATE SET
               offset_ms = excluded.offset_ms,
               updated_at = excluded.updated_at
             WHERE excluded.updated_at >= lyric_offsets.updated_at`
          ).bind(user.sub, o.track_id, o.offset_ms, o.updated_at)
        );
      }
      if (body.handoff) {
        const h = body.handoff;
        stmts.push(
          env.DB.prepare(
            `INSERT INTO handoff (uid, track_json, queue_json, position_ms, device_name, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)
             ON CONFLICT(uid) DO UPDATE SET
               track_json = excluded.track_json,
               queue_json = excluded.queue_json,
               position_ms = excluded.position_ms,
               device_name = excluded.device_name,
               updated_at = excluded.updated_at
             WHERE excluded.updated_at >= handoff.updated_at`
          ).bind(user.sub, h.track_json, h.queue_json, h.position_ms, h.device_name, h.updated_at)
        );
      }
      if (stmts.length > 0) {
        await env.DB.batch(stmts);
      }
      return jsonResponse({ ok: true, syncedAt: Date.now() });
    }
    if (request.method === "GET" && path === "/sync/pull") {
      const user = await authenticate(request, env);
      if (!user)
        return jsonResponse({ error: "Unauthorized" }, 401);
      const since = Number(url.searchParams.get("since") || "0");
      const [liked, playlists, offsets, handoff] = await Promise.all([
        env.DB.prepare("SELECT * FROM liked_songs WHERE uid = ?1 AND added_at > ?2").bind(user.sub, since).all(),
        env.DB.prepare("SELECT * FROM playlists WHERE uid = ?1 AND updated_at > ?2").bind(user.sub, since).all(),
        env.DB.prepare("SELECT * FROM lyric_offsets WHERE uid = ?1 AND updated_at > ?2").bind(user.sub, since).all(),
        env.DB.prepare("SELECT * FROM handoff WHERE uid = ?1").bind(user.sub).first()
      ]);
      return jsonResponse({
        liked_songs: liked.results,
        playlists: playlists.results,
        lyric_offsets: offsets.results,
        handoff: handoff || null,
        serverTime: Date.now()
      });
    }
    if (request.method === "GET" && path.startsWith("/join/")) {
      const joinMatch = path.match(/^\/join\/([A-Za-z0-9]{6})\/?$/);
      if (!joinMatch) {
        return new Response(
          "Invalid room code. Expected a 6-character alphanumeric code.",
          { status: 400, headers: { "Content-Type": "text/plain; charset=utf-8" } }
        );
      }
      const code = joinMatch[1].toUpperCase();
      return new Response(renderJoinLandingPage(code), {
        status: 200,
        headers: {
          "Content-Type": "text/html; charset=utf-8",
          "Cache-Control": "no-store"
        }
      });
    }
    const roomMatch = path.match(/^\/room\/([A-Za-z0-9_-]+)$/);
    if (roomMatch) {
      const roomCode = roomMatch[1].toUpperCase();
      const id = env.ROOMS.idFromName(roomCode);
      const stub = env.ROOMS.get(id);
      return stub.fetch(request);
    }
    return jsonResponse({ error: "Not found" }, 404);
  }
};
function renderJoinLandingPage(code) {
  const deepLink = `melopair://room/${code}`;
  const intentUri = `intent://room/${code}#Intent;scheme=melopair;package=com.melopair.app;end`;
  const wsUrl = `wss://melopair-cloudflare.melopair.workers.dev/room/${code}`;
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
  <title>Join MeloPair Echo Room \u2022 ${code}</title>
  <style>
    :root {
      --bg: #0D0D0F;
      --surface: rgba(28, 28, 30, 0.72);
      --border: rgba(255, 255, 255, 0.08);
      --accent: #00E5FF;
      --text: #FFFFFF;
      --muted: rgba(255, 255, 255, 0.62);
    }
    * { box-sizing: border-box; margin: 0; padding: 0; -webkit-tap-highlight-color: transparent; }
    body {
      background: var(--bg);
      color: var(--text);
      font-family: 'SF Pro Display', 'Inter', -apple-system, BlinkMacSystemFont, 'Noto Sans Devanagari', 'Noto Sans Gurmukhi', sans-serif;
      min-height: 100vh;
      padding: 24px 16px;
      display: flex;
      align-items: center;
      justify-content: center;
    }
    .card {
      width: 100%;
      max-width: 420px;
      background: var(--surface);
      backdrop-filter: blur(32px);
      -webkit-backdrop-filter: blur(32px);
      border: 1px solid var(--border);
      border-radius: 24px;
      padding: 24px;
      display: flex;
      flex-direction: column;
      gap: 16px;
    }
    .eyebrow {
      font-size: 11px;
      font-weight: 700;
      letter-spacing: 0.08em;
      text-transform: uppercase;
      color: var(--accent);
    }
    h1 {
      font-size: clamp(22px, 5vw, 28px);
      font-weight: 700;
      letter-spacing: -0.03em;
    }
    .code-box {
      background: rgba(255, 255, 255, 0.04);
      border: 1px solid var(--border);
      border-radius: 16px;
      padding: 16px;
      text-align: center;
    }
    .code-label { font-size: 12px; color: var(--muted); margin-bottom: 6px; }
    .code-value {
      font-size: 32px;
      font-weight: 700;
      letter-spacing: 0.14em;
      font-variant-numeric: tabular-nums;
      font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    }
    .btn {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: 100%;
      border: 1px solid var(--border);
      background: rgba(255, 255, 255, 0.07);
      color: var(--text);
      border-radius: 14px;
      padding: 14px 16px;
      font-size: 15px;
      font-weight: 600;
      text-decoration: none;
      cursor: pointer;
      transition: transform 0.14s cubic-bezier(0.22, 1.25, 0.36, 1), opacity 0.14s ease;
    }
    .btn:active { transform: scale(0.95); }
    .btn.primary {
      background: var(--accent);
      color: #07080B;
      border-color: transparent;
    }
    .sub { font-size: 13px; color: var(--muted); line-height: 1.45; }
    .browser-panel {
      display: none;
      flex-direction: column;
      gap: 12px;
      padding-top: 12px;
      border-top: 1px solid var(--border);
    }
    .browser-panel.open { display: flex; }
    .status-line {
      font-size: 12px;
      color: var(--muted);
      font-variant-numeric: tabular-nums;
    }
    .now-playing {
      background: rgba(255, 255, 255, 0.04);
      border: 1px solid var(--border);
      border-radius: 14px;
      padding: 12px;
      font-size: 13px;
    }
    .lan-row { display: flex; gap: 8px; }
    .lan-input {
      flex: 1;
      background: rgba(255, 255, 255, 0.06);
      border: 1px solid var(--border);
      border-radius: 12px;
      padding: 10px 12px;
      color: var(--text);
      font-size: 13px;
      outline: none;
    }
    .lan-btn { width: auto; padding: 10px 14px; font-size: 13px; }
    .copy-btn {
      margin-top: 10px;
      width: auto;
      padding: 8px 14px;
      font-size: 12px;
      border-radius: 999px;
    }
  </style>
</head>
<body>
  <main class="card">
    <div class="eyebrow">MeloPair Echo Room</div>
    <h1>Listen together in sync</h1>
    <div class="code-box">
      <div class="code-label">Room Code</div>
      <div class="code-value" id="roomCodeValue">${code}</div>
      <button class="btn copy-btn" id="copyCodeBtn" type="button">Copy Code</button>
    </div>
    <a class="btn primary" id="openAppBtn" href="${deepLink}">Open in MeloPair App</a>
    <button class="btn" id="joinWebBtn" type="button">Join in Web Browser</button>
    <p class="sub">If you have MeloPair installed, it should open automatically. Otherwise, join from your browser below.</p>
    <section class="browser-panel" id="browserPanel">
      <div class="status-line" id="wsStatus">Connecting to cloud relay...</div>
      <div class="now-playing" id="nowPlaying">Waiting for host playback state...</div>
      <div class="sub">On the same Wi-Fi as the host? Paste their Local Wi-Fi URL for full browser audio:</div>
      <div class="lan-row">
        <input class="lan-input" id="lanUrlInput" type="url" placeholder="http://192.168.1.x:38472/room/${code}" />
        <button class="btn lan-btn" id="openLanBtn" type="button">Open</button>
      </div>
    </section>
  </main>
  <script>
    (function () {
      var code = "${code}";
      var deepLink = "${deepLink}";
      var intentUri = "${intentUri}";
      var wsUrl = "${wsUrl}";
      var isAndroid = /Android/i.test(navigator.userAgent || "");

      function tryOpenApp() {
        window.location.href = deepLink;
        if (isAndroid) {
          setTimeout(function () {
            if (!document.hidden) {
              window.location.href = intentUri;
            }
          }, 900);
        }
      }

      tryOpenApp();

      document.getElementById("openAppBtn").addEventListener("click", function (e) {
        if (isAndroid) {
          e.preventDefault();
          tryOpenApp();
        }
      });

      var copyBtn = document.getElementById("copyCodeBtn");
      copyBtn.addEventListener("click", function () {
        if (navigator.clipboard && navigator.clipboard.writeText) {
          navigator.clipboard.writeText(code).then(function () {
            copyBtn.textContent = "Copied!";
            setTimeout(function () { copyBtn.textContent = "Copy Code"; }, 1800);
          }).catch(function () {});
        } else {
          var tmp = document.createElement("textarea");
          tmp.value = code;
          document.body.appendChild(tmp);
          tmp.select();
          try {
            document.execCommand("copy");
            copyBtn.textContent = "Copied!";
            setTimeout(function () { copyBtn.textContent = "Copy Code"; }, 1800);
          } catch (_) {}
          document.body.removeChild(tmp);
        }
      });

      var ws = null;
      document.getElementById("joinWebBtn").addEventListener("click", function () {
        var panel = document.getElementById("browserPanel");
        panel.classList.add("open");
        if (ws) return;
        var statusEl = document.getElementById("wsStatus");
        var npEl = document.getElementById("nowPlaying");
        try {
          ws = new WebSocket(wsUrl);
          ws.onopen = function () {
            statusEl.textContent = "Connected to room " + code + " via Cloud Relay";
            ws.send(JSON.stringify({ type: "room-request-sync", room: code }));
          };
          ws.onmessage = function (ev) {
            try {
              var msg = JSON.parse(ev.data);
              var title = (msg.track && msg.track.title) || msg.title;
              var artist = (msg.track && msg.track.artist) || msg.artist;
              if (title) {
                var stateLabel = msg.isPlaying ? "Playing" : "Paused";
                npEl.textContent = stateLabel + ": " + title + (artist ? " \u2014 " + artist : "");
              }
            } catch (_) {}
          };
          ws.onerror = function () {
            statusEl.textContent = "Could not connect to cloud relay.";
          };
          ws.onclose = function () {
            statusEl.textContent = "Relay connection closed.";
            ws = null;
          };
        } catch (err) {
          statusEl.textContent = "WebSocket unavailable in this browser.";
        }
      });

      document.getElementById("openLanBtn").addEventListener("click", function () {
        var raw = (document.getElementById("lanUrlInput").value || "").trim();
        if (!raw) return;
        if (!/^https?:\\/\\//i.test(raw)) {
          raw = "http://" + raw;
        }
        window.location.href = raw;
      });
    })();
  </script>
</body>
</html>`;
}
var MeloPairRoom = class {
  constructor(state) {
    this.state = state;
  }
  sessions = /* @__PURE__ */ new Set();
  async fetch(request) {
    if (request.headers.get("Upgrade") !== "websocket") {
      return new Response("Expected WebSocket", { status: 426 });
    }
    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    server.accept();
    this.sessions.add(server);
    server.addEventListener("message", (event) => {
      const msg = typeof event.data === "string" ? event.data : "";
      for (const peer of this.sessions) {
        if (peer !== server && peer.readyState === WebSocket.READY_STATE_OPEN) {
          peer.send(msg);
        }
      }
    });
    server.addEventListener("close", () => {
      this.sessions.delete(server);
    });
    server.addEventListener("error", () => {
      this.sessions.delete(server);
    });
    return new Response(null, { status: 101, webSocket: client });
  }
};
__name(MeloPairRoom, "MeloPairRoom");
export {
  MeloPairRoom,
  src_default as default
};
