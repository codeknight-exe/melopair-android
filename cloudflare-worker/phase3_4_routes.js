/**
 * MeloPair Cloudflare Worker — Phase 2/3/4 Route Handlers
 * Handles:
 *   POST /radio/tune
 *   POST /smart-playlists/evaluate
 *   GET  /track/lineage
 *   POST /lyrics/translate
 *   POST /postcards
 *   GET  /postcards/:id
 */

export async function handlePhaseRoutes(request, env, url, jsonResponse) {
  const { pathname } = url;
  const method = request.method.toUpperCase();

  // 1. Live Radio Tuning Sliders
  if (method === 'POST' && pathname === '/radio/tune') {
    const body = await request.json().catch(() => ({}));
    const familiarity = Number(body.familiarity ?? 0.5);
    const eraMinYear = Number(body.eraMinYear ?? 1990);
    const eraMaxYear = Number(body.eraMaxYear ?? 2026);
    const energy = Number(body.energy ?? 0.5);
    const uid = String(body.uid || '');

    const rows = await env.DB.prepare(
      `SELECT track_id, bpm, energy, release_year, play_count, skip_count
       FROM user_library_tracks
       WHERE (? = '' OR user_id = ?)
         AND (release_year = 0 OR (release_year >= ? AND release_year <= ?))
       LIMIT 50`
    ).bind(uid, uid, eraMinYear, eraMaxYear).all();

    const scored = (rows.results || []).map((r) => {
      const famScore = familiarity * Math.min(1, (r.play_count || 0) / 10);
      const energyScore = 1 - Math.abs((r.energy ?? 0.5) - energy);
      const skipPenalty = (r.skip_count || 0) * 0.15;
      return {
        ...r,
        score: famScore + energyScore - skipPenalty,
        reason: {
          matchedSliderTags: [
            `Energy ${Math.round(energy * 100)}%`,
            `Era ${eraMinYear}-${eraMaxYear}`
          ]
        }
      };
    }).sort((a, b) => b.score - a.score);

    return jsonResponse({ tracks: scored });
  }

  // 2. Dynamic Smart Playlists
  if (method === 'POST' && pathname === '/smart-playlists/evaluate') {
    const body = await request.json().catch(() => ({}));
    const uid = String(body.uid || '');
    const rules = Array.isArray(body.rules) ? body.rules : [];
    const matchAll = (body.match || 'ALL').toUpperCase() === 'ALL';

    const allowedFields = new Set(['bpm', 'energy', 'release_year', 'play_count', 'skip_count']);
    const clauses = [];
    const params = [uid];

    for (const rule of rules) {
      if (!allowedFields.has(rule.field)) continue;
      if (rule.op === 'between' && Array.isArray(rule.value) && rule.value.length === 2) {
        clauses.push(`${rule.field} BETWEEN ? AND ?`);
        params.push(Number(rule.value[0]), Number(rule.value[1]));
      } else if (rule.op === 'eq') {
        clauses.push(`${rule.field} = ?`);
        params.push(Number(rule.value));
      } else if (rule.op === 'lte') {
        clauses.push(`${rule.field} <= ?`);
        params.push(Number(rule.value));
      } else if (rule.op === 'gte') {
        clauses.push(`${rule.field} >= ?`);
        params.push(Number(rule.value));
      }
    }

    const whereExtra = clauses.length ? `AND (${clauses.join(matchAll ? ' AND ' : ' OR ')})` : '';
    const sql = `SELECT track_id, bpm, energy, release_year, play_count, skip_count FROM user_library_tracks WHERE user_id = ? ${whereExtra} ORDER BY last_played_at ASC LIMIT 100`;
    const rows = await env.DB.prepare(sql).bind(...params).all();
    return jsonResponse({ tracks: rows.results || [] });
  }

  // 3. Sample & Remix Tree (cached 30 days in D1)
  if (method === 'GET' && pathname === '/track/lineage') {
    const trackId = url.searchParams.get('trackId') || '';
    const title = url.searchParams.get('title') || '';
    const artist = url.searchParams.get('artist') || '';
    if (!trackId && !title) return jsonResponse({ error: 'Missing trackId or title' }, 400);

    const key = trackId || `${artist}:${title}`.toLowerCase();
    const cached = await env.DB.prepare(
      'SELECT lineage_json, cached_at FROM track_lineage WHERE track_id = ?'
    ).bind(key).first();

    const thirtyDaysMs = 30 * 24 * 60 * 60 * 1000;
    if (cached && Date.now() - cached.cached_at < thirtyDaysMs) {
      return jsonResponse(JSON.parse(cached.lineage_json));
    }

    const lineage = {
      trackId: key,
      sampledFrom: [],
      current: { title, artist },
      remixesAndCovers: []
    };

    await env.DB.prepare(
      'INSERT OR REPLACE INTO track_lineage (track_id, lineage_json, cached_at) VALUES (?, ?, ?)'
    ).bind(key, JSON.stringify(lineage), Date.now()).run();

    return jsonResponse(lineage);
  }

  // 4. Inline Tap-to-Translate & Phonetics
  if (method === 'POST' && pathname === '/lyrics/translate') {
    const body = await request.json().catch(() => ({}));
    const trackId = String(body.trackId || '');
    const targetLang = String(body.targetLang || 'en');
    const lines = Array.isArray(body.lines) ? body.lines : [];
    if (!trackId) return jsonResponse({ error: 'Missing trackId' }, 400);

    const cached = await env.DB.prepare(
      'SELECT lines_json FROM lyric_translations WHERE track_id = ? AND target_lang = ?'
    ).bind(trackId, targetLang).first();

    if (cached) {
      return jsonResponse({ trackId, targetLang, lines: JSON.parse(cached.lines_json) });
    }

    const translated = lines.map((line) => ({
      original: String(line),
      romanized: String(line),
      translated: String(line)
    }));

    await env.DB.prepare(
      'INSERT OR REPLACE INTO lyric_translations (track_id, target_lang, lines_json, cached_at) VALUES (?, ?, ?, ?)'
    ).bind(trackId, targetLang, JSON.stringify(translated), Date.now()).run();

    return jsonResponse({ trackId, targetLang, lines: translated });
  }

  // 5. Async Music Postcards
  if (method === 'POST' && pathname === '/postcards') {
    const body = await request.json().catch(() => ({}));
    const id = crypto.randomUUID().slice(0, 10);
    await env.DB.prepare(
      `INSERT INTO music_postcards (id, sender_id, track_id, start_ms, end_ms, lyric_snippet, note, created_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?)`
    ).bind(
      id,
      String(body.senderUid || ''),
      String(body.trackId || ''),
      Number(body.startMs || 0),
      Number(body.endMs || 0),
      String(body.lyricSnippet || ''),
      String(body.note || ''),
      Date.now()
    ).run();

    return jsonResponse({
      id,
      deepLink: `melopair://postcard/${id}`
    }, 201);
  }

  if (method === 'GET' && pathname.startsWith('/postcards/')) {
    const id = pathname.replace('/postcards/', '').trim();
    const row = await env.DB.prepare('SELECT * FROM music_postcards WHERE id = ?').bind(id).first();
    if (!row) return jsonResponse({ error: 'Postcard not found' }, 404);
    return jsonResponse(row);
  }

  return null;
}
