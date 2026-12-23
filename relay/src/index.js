// Photo Roulette server: one Room per game, one Stats object for the owner.
// Photos and their keys arrive encrypted with a game key that only the phones know.
import { DurableObject } from 'cloudflare:workers';

const UUID = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const ROUTE = /^\/games\/([A-Z0-9]{6})(?:\/(join|ws|blobs\/([0-9a-f-]{36})))?$/;

const SECOND = 1000;
const MINUTE = 60 * SECOND;
const CHUNK_BYTES = 1_500_000;
const MAX_BLOB_BYTES = 8_000_000;
const MAX_GAME_BYTES = 400_000_000;
const MAX_PLAYERS = 10;
const AWAY_IN_GAME = 30 * SECOND;
const AWAY_IN_LOBBY = 5 * MINUTE;
const ABANDONED = 5 * MINUTE;
const KEEP_RANKING = 10 * MINUTE;
const SILENT_SOCKET = 70 * SECOND;

const DAILY_REQUESTS = 100_000;
const STORAGE_BYTES = 5_000_000_000;
const STOP_AT = 0.9;
const GAMES_PER_HOUR_AND_ADDRESS = 30;
const BUGS_PER_HOUR_AND_ADDRESS = 5;

const COUNTDOWN = 3500;
const INTRO = 3 * SECOND;
const FASTEST_BONUS = 20;
const GHOST_BONUS = 50;
/** Special rounds drawn on the photo by the phones: a video cannot follow them. */
const PHOTO_MODES = ['blur', 'zoom', 'bw', 'flash', 'puzzle', 'upside', 'keyhole', 'negative', 'curtain', 'blink'];
/** Special rounds that change the time, the points or the votes. */
const RULE_MODES = ['sprint', 'bomb', 'patience', 'first', 'allin', 'thief', 'jackpot', 'robin', 'solo',
  'trap', 'live', 'crowd', 'scapegoat', 'masks'];
const MODES = [...PHOTO_MODES, ...RULE_MODES];
/** Without a third player, these ones make no sense. */
const CROWD_MODES = ['first', 'solo', 'live', 'crowd', 'scapegoat'];
const LOSS = 50;
const THEFT = 30;
const TRAP = 40;
const REACTIONS = 8;

const json = (data, status = 200) => Response.json(data, { status });
const fail = (status, error) => json({ error }, status);
const need = (condition, error) => { if (!condition) throw new Error(error); };
const isText = (value, max) => typeof value === 'string' && value.length > 0 && value.length <= max;
const isInt = (value, min, max) => Number.isInteger(value) && value >= min && value <= max;

async function sha256(text) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map(byte => byte.toString(16).padStart(2, '0')).join('');
}

const random = max => crypto.getRandomValues(new Uint32Array(1))[0] % max;

/** Rules that the host may still change in the lobby. Anything missing is off, as in the older apps. */
function readRules(body) {
  need(isInt(body.response_seconds, 5, 120) && isInt(body.next_delay_seconds, 0, 30), 'invalid_rules');
  need(['automatic', 'host_controlled', 'all_confirm'].includes(body.progression), 'invalid_rules');
  const special = body.special ?? 'never';
  const modes = body.modes ?? [];
  const name = body.name ?? '';
  need(['never', 'sometimes', 'always'].includes(special) && Array.isArray(modes) && modes.length <= MODES.length
    && modes.every(mode => MODES.includes(mode)) && typeof name === 'string' && name.length <= 24, 'invalid_rules');
  return {
    response_seconds: body.response_seconds, next_delay_seconds: body.next_delay_seconds, progression: body.progression,
    screenshots_allowed: body.screenshots_allowed === true, countdown: body.countdown === true,
    bonuses: body.bonuses === true, finale: body.finale === true, tiebreak: body.tiebreak === true,
    teams: body.teams === true, special, modes: [...new Set(modes)], name: name.trim(),
  };
}

const newStats = () => ({
  right: 0, wrong: 0, fooled: 0, accused: 0, spent: 0, streak: 0,
  fastest: 0, slow: 0, missed: 0, special: 0, cold: 0, coldest: 0, photos: 0, unseen: 0, caught: 0, mirror: 0,
  hasty: 0, finale: false, targets: {}, unmasked: [],
});

/** The owner signs with a key that never leaves his phone: a leaked admin key is not enough. */
async function signed(key, sign, text) {
  const bytes = value => Uint8Array.from(atob(value), char => char.charCodeAt(0));
  const der = bytes(sign);
  const raw = new Uint8Array(64);
  // DER sequence of two integers, as produced by Android, to 32 + 32 bytes.
  let at = 2;
  for (const end of [32, 64]) {
    const part = der.subarray(at + 2, at + 2 + der[at + 1]);
    const number = part.length > 32 ? part.subarray(part.length - 32) : part;
    raw.set(number, end - number.length);
    at += 2 + part.length;
  }
  const curve = { name: 'ECDSA', namedCurve: 'P-256' };
  const imported = await crypto.subtle.importKey('spki', bytes(key), curve, false, ['verify']);
  return crypto.subtle.verify({ name: 'ECDSA', hash: 'SHA-256' }, imported, raw, new TextEncoder().encode(text));
}

/** Message of the owner, read at most once a minute. */
let notice = { text: '', id: 0, readAt: 0 };

const bearer = request => (request.headers.get('Authorization') ?? '').replace(/^Bearer /, '');

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    const stats = env.STATS.get(env.STATS.idFromName('stats'));
    if (path === '/admin') {
      if (!env.OWNER_HASH || await sha256(bearer(request)) !== env.OWNER_HASH) return fail(403, 'owner_required');
      const body = await request.text();
      const refusal = await stats.checkDevice(env.OWNER_HASH, request.headers.get('X-Device'), request.headers.get('X-Time'),
        request.headers.get('X-Sign'), request.method, await sha256(body));
      if (refusal) return fail(403, refusal);
      const order = request.method === 'POST' ? JSON.parse(body) : {};
      if (typeof order.message === 'string') {
        await stats.setMessage(order.message.trim().slice(0, 200));
        notice.readAt = 0;
      }
      if (typeof order.paused === 'boolean') await stats.setPaused(order.paused);
      if (order.clear_bugs === true) await stats.clearBugs();
      const purged = order.purge === true ? await stats.purge() : undefined;
      return json({ ...await stats.summary(), purged });
    }
    if (path === '/version') {
      if (Date.now() - notice.readAt > MINUTE) notice = { ...await stats.message(), readAt: Date.now() };
      return json({ code: env.LATEST_CODE, name: env.LATEST_NAME, url: env.DOWNLOAD_URL || null,
        notice: notice.text || null, notice_id: notice.id });
    }
    if (path === '/bug') {
      if (request.method !== 'POST') return fail(405, 'method_not_allowed');
      if (!(Number(request.headers.get('Content-Length')) <= 5000)) return fail(413, 'too_long');
      const { text, info } = await request.json().catch(() => ({}));
      if (!isText(text, 500) || !text.trim() || !isText(info, 120)) return fail(400, 'invalid_bug');
      const refusal = await stats.bug(await sha256(request.headers.get('CF-Connecting-IP') ?? ''), text.trim(), info);
      return refusal ? fail(429, refusal) : json({ ok: true }, 201);
    }
    const route = ROUTE.exec(path);
    if (!route) return fail(404, 'not_found');
    const token = bearer(request);
    if (token.length < 40 || token.length > 100) return fail(401, 'token_required');
    if (!route[2]) {
      if (request.method !== 'PUT') return fail(405, 'method_not_allowed');
      const refusal = await stats.admit(await sha256(request.headers.get('CF-Connecting-IP') ?? ''));
      if (refusal) return fail(503, refusal);
    }
    return env.ROOMS.get(env.ROOMS.idFromName(route[1])).fetch(request);
  },
};

export class Room extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.game = null;
    this.requests = 0;
    this.messages = 0;
    this.lastCalls = new Map();
    // An unknown code must not write anything.
    const exists = this.sql.exec("select 1 from sqlite_master where name = 'game'").toArray().length;
    if (exists) {
      const row = this.sql.exec('select data from game').toArray()[0];
      if (row) {
        this.game = JSON.parse(row.data);
        // Not yet reported when the room went to sleep.
        this.requests = this.game.requests ?? 0;
        this.messages = this.game.messages ?? 0;
      }
    }
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
  }

  // ---- HTTP

  async fetch(request) {
    this.requests++;
    const [, code, action, blob] = ROUTE.exec(new URL(request.url).pathname);
    try {
      const hash = await sha256(bearer(request));
      if (!action) return await this.create(code, hash, await request.json());
      need(this.game, 'game_not_found');
      if (action === 'join') {
        if (request.method !== 'POST') return fail(405, 'method_not_allowed');
        return await this.join(hash, await request.json());
      }
      const me = this.game.players.find(player => player.hash === hash);
      need(me && this.isActive(me), me?.status === 'kicked' ? 'player_kicked' : 'player_not_found');
      if (blob) this.persist();
      if (action === 'ws') return await this.connect(request, me);
      if (!UUID.test(blob)) return fail(404, 'not_found');
      if (request.method === 'GET') return this.readBlob(blob);
      if (request.method !== 'PUT') return fail(405, 'method_not_allowed');
      const length = Number(request.headers.get('Content-Length'));
      if (!length || length > MAX_BLOB_BYTES) return fail(413, 'photo_too_large');
      return this.saveBlob(blob, me, await request.arrayBuffer());
    } catch (error) {
      this.fault(error);
      return fail(error.message === 'game_not_found' ? 404 : 400, error.message);
    }
  }

  /** Expected refusals are plain codes. The rest is a bug, kept for the owner without any content of the game. */
  fault(error) {
    if (/^[a-z_]+$/.test(error.message)) return;
    const text = error instanceof SyntaxError ? 'SyntaxError' : `${error.name}: ${error.message}`;
    this.ctx.waitUntil(this.env.STATS.get(this.env.STATS.idFromName('stats')).fault(text.slice(0, 200)).catch(() => {}));
  }

  async create(code, hash, body) {
    if (this.isOver()) this.game = null;
    if (this.game) return fail(409, 'code_taken');
    need(isInt(body.media_count, 3, 20) && isInt(body.pool_count ?? 0, 0, 60), 'invalid_rules');
    const rules = readRules(body);
    this.sql.exec(`
      create table if not exists game (id integer primary key, data text not null);
      create table if not exists blobs (id text primary key, player text not null, size integer not null);
      create table if not exists chunks (blob text not null, position integer not null, data blob not null, primary key (blob, position));
      `);
    this.game = {
      code, status: 'waiting', media_count: body.media_count, ...rules, videos: body.videos === true || body.photos === false,
      photos: body.photos !== false, hide_count: body.hide_count === true,
      // Photos offered by each player: his phone draws among them and only sends media_count of them.
      pool_count: body.pool_count ?? 0,
      players: [], media: [], round: null, emptySince: Date.now(), closeAt: null,
    };
    try {
      const me = this.addPlayer(hash, body);
      me.hasKey = true;
      this.game.host = me.id;
      await this.changed();
      return json({ player: me.id, status: 'waiting' }, 201);
    } catch (error) {
      this.game = null;
      throw error;
    }
  }

  addPlayer(hash, body) {
    const nickname = this.nickname(body, hash);
    need(isText(body.public_key, 300), 'invalid_key');
    const player = {
      id: crypto.randomUUID(), hash, nickname, avatar: 'monster:0', publicKey: body.public_key,
      hasKey: false, gameKey: null, status: 'connected', score: 0, awaySince: Date.now(),
      team: this.smallerTeam(), streak: 0, stats: newStats(), title: null,
    };
    this.game.players.push(player);
    return player;
  }

  smallerTeam() {
    const second = this.active().filter(player => player.team === 1).length;
    return second < this.active().length - second ? 1 : 0;
  }

  nickname(body, hash) {
    const nickname = typeof body.nickname === 'string' ? body.nickname.trim() : '';
    need(nickname.length >= 1 && nickname.length <= 24, 'invalid_nickname');
    need(!this.game.players.some(player => player.hash !== hash
      && player.nickname.toLowerCase() === nickname.toLowerCase()), 'nickname_already_used');
    return nickname;
  }

  /** A group of friends uses the same code again: its previous ranking gives way once everybody has left. */
  isOver() {
    return this.game?.status === 'finished' && !this.ctx.getWebSockets().some(socket => socket.readyState === WebSocket.OPEN);
  }

  async join(hash, body) {
    need(!this.isOver(), 'game_not_found');
    const game = this.game;
    let me = game.players.find(player => player.hash === hash);
    need(me?.status !== 'kicked', 'player_kicked');
    const resuming = game.status === 'playing' && me && this.isActive(me);
    if (!resuming) {
      need(game.status === 'waiting', 'game_already_started');
      need(game.players.filter(player => this.isActive(player) && player !== me).length < MAX_PLAYERS, 'game_full');
      if (me) {
        // He chooses his photos again.
        me.nickname = this.nickname(body, hash);
        me.status = 'connected';
        this.forgetPhotos(me);
      } else {
        me = this.addPlayer(hash, body);
      }
    }
    if (isText(body.public_key, 300) && body.public_key !== me.publicKey) {
      me.publicKey = body.public_key;
      me.hasKey = false;
      me.gameKey = null;
    }
    me.awaySince = Date.now();
    await this.changed();
    return json({ player: me.id, status: game.status, mode: 'photos', media_count: game.media_count,
      pool_count: game.pool_count ?? 0, tiebreak: game.tiebreak === true, videos: game.videos === true,
      photos: game.photos !== false, hide_count: game.hide_count === true });
  }

  // ---- Encrypted photos

  saveBlob(id, me, body) {
    need(this.game.status === 'waiting', 'game_already_started');
    need(body.byteLength > 0 && body.byteLength <= MAX_BLOB_BYTES, 'photo_too_large');
    const known = this.sql.exec('select player, size from blobs where id = ?', id).toArray()[0];
    if (known) return known.player === me.id && known.size === body.byteLength ? json({ ok: true }) : fail(409, 'already_exists');
    const usage = this.sql.exec(
      'select coalesce(sum(size), 0) as bytes, coalesce(sum(player = ?), 0) as mine from blobs', me.id).one();
    // Each photo has a light twin, and may be sent again after a failure; plus the avatar.
    need(usage.mine < (this.game.media_count + 1) * 4 + 2, 'too_many_photos');
    need(usage.bytes + body.byteLength <= MAX_GAME_BYTES, 'game_storage_full');
    this.ctx.storage.transactionSync(() => {
      this.sql.exec('insert into blobs values (?, ?, ?)', id, me.id, body.byteLength);
      for (let start = 0, position = 0; start < body.byteLength; start += CHUNK_BYTES, position++) {
        this.sql.exec('insert into chunks values (?, ?, ?)', id, position, body.slice(start, start + CHUNK_BYTES));
      }
    });
    return json({ ok: true }, 201);
  }

  /** Avatars at any time; a photo only during its own round. */
  readBlob(id) {
    const avatar = this.game.players.some(player => this.isActive(player) && player.avatar === 'image:' + id);
    const media = this.game.round && this.game.media.find(item => item.id === this.game.round.media);
    if (!avatar && media?.id !== id && media?.light !== id) return fail(403, 'not_its_round');
    const blob = this.sql.exec('select size from blobs where id = ?', id).toArray()[0];
    if (!blob) return fail(404, 'not_found');
    const body = new Uint8Array(blob.size);
    let offset = 0;
    for (const row of this.sql.exec('select data from chunks where blob = ? order by position', id)) {
      body.set(new Uint8Array(row.data), offset);
      offset += row.data.byteLength;
    }
    return new Response(body, { headers: { 'Content-Type': 'application/octet-stream', 'Cache-Control': 'no-store' } });
  }

  forgetPhotos(player) {
    this.game.media = this.game.media.filter(media => media.owner !== player.id);
    this.sql.exec('delete from chunks where blob in (select id from blobs where player = ?)', player.id);
    this.sql.exec('delete from blobs where player = ?', player.id);
  }

  // ---- Permanent connection

  async connect(request, me) {
    if (request.headers.get('Upgrade')?.toLowerCase() !== 'websocket') return fail(426, 'websocket_required');
    for (const old of this.ctx.getWebSockets(me.id)) old.close(4000, 'replaced');
    const [client, server] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(server, [me.id]);
    server.serializeAttachment({ player: me.id, since: Date.now() });
    me.awaySince = null;
    await this.changed();
    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(socket, message) {
    this.messages++;
    let call;
    let quiet;
    try {
      need(typeof message === 'string' && message.length < 5000, 'invalid_message');
      call = JSON.parse(message);
      const me = this.game?.players.find(player => player.id === socket.deserializeAttachment().player);
      need(me && this.isActive(me), 'player_not_found');
      need(Object.hasOwn(ACTIONS, call.do), 'unknown_action');
      quiet = await ACTIONS[call.do](this, me, call) === QUIET;
      socket.send(JSON.stringify({ n: call.n, ok: true }));
    } catch (error) {
      this.fault(error);
      socket.send(JSON.stringify({ n: call?.n, error: error.message }));
      return;
    }
    if (!quiet) await this.changed();
  }

  async webSocketClose(socket) {
    // Completes the closing handshake, otherwise the phone waits for it.
    try { socket.close(); } catch (error) { /* already closed */ }
    await this.disconnected(socket);
  }

  async webSocketError(socket) {
    await this.disconnected(socket);
  }

  async disconnected(socket) {
    const me = this.game?.players.find(player => player.id === socket.deserializeAttachment()?.player);
    if (!me || me.awaySince || this.sockets(me).some(other => other !== socket)) return;
    me.awaySince = Date.now();
    await this.changed();
  }

  sockets(player) {
    return this.ctx.getWebSockets(player.id).filter(socket => socket.readyState === WebSocket.OPEN);
  }

  tell(message, players = this.active()) {
    const text = JSON.stringify(message);
    for (const player of players) for (const socket of this.sockets(player)) socket.send(text);
  }

  /** True when the same call was made less than delay ms ago. */
  tooSoon(key, delay) {
    const now = Date.now();
    if (now - (this.lastCalls.get(key) ?? 0) < delay) return true;
    this.lastCalls.set(key, now);
    return false;
  }

  /** Message of the owner of the server. */
  async notice(text) {
    if (this.game) this.tell({ notice: text });
  }

  // ---- Rules

  isActive(player) {
    return player.status !== 'left' && player.status !== 'kicked';
  }

  active() {
    return this.game.players.filter(player => this.isActive(player));
  }

  isPresent(player, grace = AWAY_IN_GAME) {
    return !player.awaySince || Date.now() - player.awaySince < grace;
  }

  startRound() {
    const game = this.game;
    const owners = new Set(this.active().map(player => player.id));
    const unused = game.media.filter(media => !media.used && owners.has(media.owner));
    let left = unused.filter(media => !media.spare);
    let only = null;
    if (!left.length) {
      // Spare photos decide between the players sharing the first place, preferably with someone else's photo.
      const best = Math.max(...this.active().map(player => player.score));
      const tied = this.active().filter(player => player.score === best).map(player => player.id);
      const neutral = unused.filter(media => !tied.includes(media.owner));
      left = neutral.length ? neutral : unused;
      if (!game.tiebreak || game.teams || tied.length < 2 || !left.length) {
        this.finish();
        return;
      }
      only = tied;
    }
    const media = left[random(left.length)];
    media.used = true;
    const first = game.status !== 'playing';
    game.status = 'playing';
    const finale = !only && game.finale === true && left.length === 1 && !first;
    const special = !only && (game.special === 'always' || (game.special === 'sometimes' && random(3) === 0));
    const mode = special ? this.pickMode(media) : null;
    const seconds = this.roundSeconds(mode);
    const delay = first && game.countdown ? COUNTDOWN : mode || finale || only ? INTRO : 0;
    game.round = {
      id: crypto.randomUUID(), number: (game.round?.number ?? 0) + 1, media: media.id,
      startedAt: Date.now() + delay, deadline: Date.now() + delay + seconds * SECOND, seconds,
      revealedAt: null, answers: {}, confirmed: [], first, finale, mode, only, gains: {}, nobody: false,
    };
  }

  /** One of the allowed special rounds that were played the least, so that every one of them comes up before any repeats. */
  pickMode(media) {
    const fitting = (this.game.modes ?? []).filter(mode => (media.kind !== 'video' || !PHOTO_MODES.includes(mode))
      && (this.active().length > 2 || !CROWD_MODES.includes(mode)));
    if (!fitting.length) return null;
    const fresh = fitting.filter(mode => mode !== this.game.round?.mode);
    const choice = fresh.length ? fresh : fitting;
    const played = this.game.played_modes ??= {};
    const least = Math.min(...choice.map(mode => played[mode] ?? 0));
    const rarest = choice.filter(mode => (played[mode] ?? 0) === least);
    const mode = rarest[random(rarest.length)];
    played[mode] = (played[mode] ?? 0) + 1;
    return mode;
  }

  roundSeconds(mode) {
    const seconds = this.game.response_seconds;
    if (mode === 'sprint') return Math.min(5, seconds);
    if (mode === 'bomb') return 4 + random(Math.max(1, seconds - 3));
    return seconds;
  }

  /** What an answer earns, before the special rules applied at the end of the round. */
  worth(spent) {
    const { mode } = this.game.round;
    if (mode === 'bomb') return 100;
    if (mode === 'patience') return Math.round(10 + spent * 90);
    return Math.max(1, Math.round((1 - spent) * 100));
  }

  /** Players who received the most votes, if at least two people agree. */
  mostAccused() {
    const votes = {};
    for (const { player } of Object.values(this.game.round.answers)) votes[player] = (votes[player] ?? 0) + 1;
    const most = Math.max(0, ...Object.values(votes));
    return most < 2 ? [] : Object.keys(votes).filter(id => votes[id] === most);
  }

  /** Special rule of the round: for each player, points of his answer and what comes on top, positive or negative. */
  twist(owner, guessers, right) {
    const { round } = this.game;
    const { mode } = round;
    const players = this.active();
    const result = new Map(this.game.players.map(player => [player.id, { points: round.answers[player.id]?.points ?? 0, extras: [] }]));
    const multiply = (id, factor, kind) => {
      const mine = result.get(id);
      if (!mine.points) return;
      mine.points = Math.round(mine.points * factor);
      mine.extras.push({ kind, factor, points: 0 });
    };
    const add = (id, kind, points) => result.get(id).extras.push({ kind, points });
    if (round.only) return result;
    if (mode === 'first') {
      right.forEach((id, index) => {
        if (index) result.get(id).points = 0;
        result.get(id).extras.push({ kind: index ? 'late' : 'first', points: 0 });
      });
    } else if (mode === 'allin') {
      for (const { id } of guessers) {
        if (right.includes(id)) multiply(id, 2, 'allin');
        else if (round.answers[id]) add(id, 'lost', -LOSS);
      }
    } else if (mode === 'thief' && right.length) {
      const victim = this.game.players.find(player => player.id === owner);
      const share = Math.min(THEFT, Math.floor(victim.score / right.length));
      if (share > 0) {
        for (const id of right) add(id, 'thief', share);
        add(owner, 'robbed', -share * right.length);
      }
    } else if (mode === 'jackpot') {
      const factor = 1 + random(5);
      for (const { id } of players) multiply(id, factor, 'jackpot');
    } else if (mode === 'robin') {
      const scores = players.map(player => player.score);
      const [low, high] = [Math.min(...scores), Math.max(...scores)];
      for (const player of high > low ? players : []) {
        if (player.score === low) multiply(player.id, 2, 'poor');
        if (player.score === high) multiply(player.id, 0.5, 'rich');
      }
    } else if (mode === 'solo') {
      for (const id of right) Object.assign(result.get(id), { points: Math.round(200 / right.length), extras: [{ kind: 'solo', factor: right.length, points: 0 }] });
    } else if (mode === 'trap') {
      const fooled = Object.entries(round.answers).filter(([id, answer]) => id !== owner && answer.player !== owner).length;
      if (fooled) add(owner, 'trap', TRAP * fooled);
    } else if (mode === 'crowd') {
      const accused = this.mostAccused();
      for (const [id, mine] of result) {
        mine.points = 0;
        if (accused.includes(round.answers[id]?.player)) mine.extras.push({ kind: 'crowd', points: 100 });
      }
    } else if (mode === 'scapegoat') {
      for (const id of this.mostAccused()) if (result.has(id)) add(id, 'scapegoat', -LOSS);
    }
    return result;
  }

  /** Players expected to answer. In a tiebreak the owner knows too much. */
  expected() {
    const { only, media } = this.game.round;
    if (!only) return this.active();
    const owner = this.game.media.find(item => item.id === media).owner;
    return this.active().filter(player => only.includes(player.id) && player.id !== owner);
  }

  reveal(now) {
    const game = this.game;
    const round = game.round;
    const owner = game.media.find(media => media.id === round.media).owner;
    const guessers = this.expected().filter(player => player.id !== owner);
    const right = Object.keys(round.answers).filter(id => id !== owner && round.answers[id].player === owner);
    round.revealedAt = now;
    round.gains = {};
    round.nobody = guessers.length > 0 && !right.length;
    const twists = this.twist(owner, guessers, right);
    for (const player of game.players) {
      const answer = round.answers[player.id];
      const found = right.includes(player.id);
      const bonuses = [];
      player.stats = { ...newStats(), ...player.stats };
      if (player.id === owner) {
        for (const [id, other] of Object.entries(round.answers)) if (id !== owner && other.player !== owner) player.stats.fooled++;
        player.stats.photos++;
        if (round.nobody) player.stats.unseen++;
        if (guessers.length && right.length === guessers.length) player.stats.caught++;
        if (round.nobody && (round.only ? round.only.includes(owner) : game.bonuses)) bonuses.push({ kind: 'ghost', points: GHOST_BONUS });
      } else if (guessers.includes(player) || answer) {
        player.streak = found ? (player.streak ?? 0) + 1 : 0;
        player.stats.streak = Math.max(player.stats.streak, player.streak);
        player.stats[found ? 'right' : 'wrong']++;
        this.noteGuess(player, answer, found, owner);
        if (right[0] === player.id && guessers.length > 1) player.stats.fastest++;
        if (found && game.bonuses && !round.only) {
          if (right[0] === player.id && guessers.length > 1) bonuses.push({ kind: 'fastest', points: FASTEST_BONUS });
          if (player.streak > 1) bonuses.push({ kind: 'streak', points: Math.min(50, 10 * (player.streak - 1)), length: player.streak });
        }
      }
      if (player.id !== owner) player.stats.accused += Object.values(round.answers).filter(other => other.player === player.id).length;
      const { points: earned, extras } = twists.get(player.id);
      const total = earned * (round.finale ? 2 : 1) + [...bonuses, ...extras].reduce((sum, bonus) => sum + bonus.points, 0);
      // Nobody goes below zero.
      const points = Math.max(total, -player.score);
      round.gains[player.id] = { points, earned, bonuses, extras };
      player.score += points;
    }
    const played = game.media.filter(media => !media.spare);
    if (!game.half && played.filter(media => media.used).length * 2 >= played.length) {
      game.half = Object.fromEntries(this.active().map(player => [player.id, this.rank(player)]));
    }
  }

  rank(player) {
    return 1 + this.active().filter(other => other.score > player.score).length;
  }

  /** What the titles need to know about one guess. */
  noteGuess(player, answer, found, owner) {
    const { stats } = player;
    const { round } = this.game;
    stats.cold = found ? 0 : stats.cold + 1;
    stats.coldest = Math.max(stats.coldest, stats.cold);
    if (!answer) {
      stats.missed++;
      return;
    }
    if (answer.spent > 0.65) stats.slow++;
    if (!found && answer.spent < 0.2) stats.hasty++;
    if (answer.player === player.id) stats.mirror++;
    else stats.targets[answer.player] = (stats.targets[answer.player] ?? 0) + 1;
    if (!found) return;
    stats.spent += answer.spent;
    if (round.mode) stats.special++;
    if (round.finale) stats.finale = true;
    if (!stats.unmasked.includes(owner)) stats.unmasked.push(owner);
  }

  /** Two titles each at most. The order changes from one game to the next, the rare ones come first. */
  giveTitles() {
    const { game } = this;
    const players = this.active().filter(player => player.stats);
    for (const player of players) player.stats = { ...newStats(), ...player.stats };
    const best = Math.max(...players.map(player => player.score));
    const answers = ({ stats }) => stats.right + stats.wrong - stats.missed;
    const favourite = ({ stats }) => Math.max(0, ...Object.values(stats.targets));
    // A value above zero deserves the title; the highest one gets it.
    const rare = {
      perfect: ({ stats }) => stats.wrong === 0 && stats.right > 2 ? stats.right : 0,
      comeback: player => Math.max(0, (game.half?.[player.id] ?? 0) - this.rank(player) - (players.length > 4 ? 1 : 0)),
      unlucky: player => player.score < best && best - player.score <= 40 ? 41 - best + player.score : 0,
      transparent: ({ stats }) => stats.photos > 1 && stats.caught === stats.photos ? stats.caught : 0,
      chameleon: ({ stats }) => stats.unseen > 1 ? stats.unseen : 0,
      mirror: ({ stats }) => stats.mirror > 1 ? stats.mirror : 0,
      sleeper: ({ stats }) => stats.missed > 1 ? stats.missed : 0,
      zero: player => player.stats.right === 0 && answers(player) > 2 ? answers(player) : 0,
      obsessed: player => players.length > 2 && favourite(player) > 2 && favourite(player) > 0.6 * answers(player) ? favourite(player) : 0,
      stalker: ({ stats }) => players.length > 3 && stats.unmasked.length >= players.length - 1 ? stats.right : 0,
      streak: ({ stats }) => stats.streak > 2 ? stats.streak : 0,
    };
    const common = {
      ghost: ({ stats }) => stats.fooled > 1 ? stats.fooled : 0,
      sniper: ({ stats }) => stats.right > 1 ? 1 - stats.spent / stats.right : 0,
      lightning: ({ stats }) => stats.fastest > 1 ? stats.fastest : 0,
      finisher: ({ stats }) => stats.finale ? 1 : 0,
      eye: ({ stats }) => stats.special > 1 ? stats.special : 0,
      sloth: player => player.stats.slow > 1 && player.stats.slow * 2 > answers(player) ? player.stats.slow : 0,
      trigger: ({ stats }) => stats.hasty > 1 ? stats.hasty : 0,
      cold: ({ stats }) => stats.coldest > 2 ? stats.coldest : 0,
      suspect: ({ stats }) => stats.accused > 1 ? stats.accused : 0,
      angel: ({ stats }) => stats.photos > 1 && stats.accused === 0 ? 1 : 0,
      detective: ({ stats }) => stats.right,
      lost: ({ stats }) => stats.wrong,
    };
    const shuffled = titles => {
      const list = Object.entries(titles);
      for (let i = list.length - 1; i > 0; i--) {
        const other = random(i + 1);
        [list[i], list[other]] = [list[other], list[i]];
      }
      return list;
    };
    const order = [...shuffled(rare), ...shuffled(common)];
    for (const player of players) player.titles = [];
    for (const most of [1, 2]) {
      for (const [title, value] of order) {
        if (players.some(player => player.titles.includes(title))) continue;
        const winner = players.filter(player => player.titles.length < most && value(player) > 0)
          .sort((a, b) => value(b) - value(a))[0];
        winner?.titles.push(title);
      }
    }
    for (const player of players) {
      if (!player.titles.length) player.titles.push('tourist');
      player.title = player.titles[0];
    }
  }

  setPaused(paused) {
    const game = this.game;
    if (paused === Boolean(game.pausedAt)) return;
    if (paused) {
      game.pausedAt = Date.now();
      return;
    }
    const shift = Date.now() - game.pausedAt;
    game.pausedAt = null;
    game.round.startedAt += shift;
    game.round.deadline += shift;
    if (game.round.revealedAt) game.round.revealedAt += shift;
  }

  /** Time as seen by the round: it stops during a pause. */
  now() {
    return this.game.pausedAt ?? Date.now();
  }

  finish() {
    if (this.game.status === 'playing') this.giveTitles();
    this.game.status = 'finished';
    this.game.pausedAt = null;
    this.game.round = null;
    this.game.media = [];
    this.game.closeAt = Date.now() + KEEP_RANKING;
    this.sql.exec('delete from chunks');
    this.sql.exec('delete from blobs');
  }

  nextRoundAt() {
    return this.game.round.revealedAt + Math.max(3, this.game.next_delay_seconds) * SECOND;
  }

  replaceHost(grace) {
    const game = this.game;
    const host = game.players.find(player => player.id === game.host);
    if (this.isActive(host) && this.isPresent(host, grace)) return;
    const next = this.active().find(player => !player.awaySince) ?? (this.isActive(host) ? host : this.active()[0]);
    game.host = next.id;
  }

  /** Same players, same rules, new photos. */
  replay() {
    this.game.half = null;
    const game = this.game;
    for (const player of game.players) {
      player.score = 0;
      player.streak = 0;
      player.stats = newStats();
      player.titles = null;
      player.title = null;
      if (!this.isActive(player)) continue;
      player.status = this.isPresent(player) ? 'connected' : 'left';
      // The pictures were deleted with the photos: each phone sends its own again.
      if (player.avatar.startsWith('image:')) player.avatar = 'monster:0';
    }
    game.status = 'waiting';
    game.round = null;
    game.media = [];
    game.closeAt = null;
  }

  /** Order of the owner: the game stops and nothing is kept. */
  async purge() {
    for (const socket of this.ctx.getWebSockets()) {
      try {
        socket.send(JSON.stringify({ closed: 'closed_by_owner' }));
        socket.close(4003, 'game_over');
      } catch (error) { /* already closed */ }
    }
    this.game = null;
    await this.ctx.storage.deleteAlarm();
    await this.ctx.storage.deleteAll();
  }

  /** Applies everything that is due. */
  advance() {
    const game = this.game;
    const now = Date.now();
    for (const player of this.active()) {
      if (player.awaySince) continue;
      for (const socket of this.sockets(player)) {
        const last = this.ctx.getWebSocketAutoResponseTimestamp(socket)?.getTime() ?? 0;
        if (now - Math.max(last, socket.deserializeAttachment().since) > SILENT_SOCKET) socket.close(4002, 'silent');
      }
      if (!this.sockets(player).length) player.awaySince = now;
    }
    const connected = this.active().some(player => !player.awaySince);
    game.emptySince = connected ? null : game.emptySince ?? now;
    if (game.status === 'finished') {
      // Someone must be able to launch another game.
      if (this.active().length) this.replaceHost(AWAY_IN_GAME);
      else game.closeAt = now;
      return;
    }
    if (!this.active().length || (game.emptySince && now - game.emptySince >= ABANDONED)) {
      this.finish();
      game.closeAt = now;
      return;
    }
    this.replaceHost(game.status === 'playing' ? AWAY_IN_GAME : AWAY_IN_LOBBY);
    if (game.status !== 'playing' || game.pausedAt) return;
    const round = game.round;
    const present = this.active().filter(player => this.isPresent(player));
    if (!round.revealedAt) {
      const expected = this.expected().filter(player => this.isPresent(player));
      if (now >= round.deadline || (present.length && expected.every(player => round.answers[player.id]))) this.reveal(now);
    } else if (now >= this.nextRoundAt() && present.length && (game.progression === 'automatic'
      || (game.progression === 'all_confirm' && present.every(player => round.confirmed.includes(player.id))))) {
        this.startRound();
      }
  }

  /** Date of the next thing to do without any player action. */
  nextAlarm() {
    const game = this.game;
    const now = Date.now();
    if (game.closeAt) {
      const away = this.active().filter(player => player.awaySince).map(player => player.awaySince + AWAY_IN_GAME);
      return Math.min(game.closeAt, ...away.filter(date => date > now));
    }
    const dates = [now + 3 * MINUTE];
    if (game.emptySince) dates.push(game.emptySince + ABANDONED);
    const grace = game.status === 'playing' ? AWAY_IN_GAME : AWAY_IN_LOBBY;
    for (const player of this.active()) if (player.awaySince) dates.push(player.awaySince + grace);
    if (game.round && !game.round.revealedAt && !game.pausedAt) dates.push(game.round.deadline);
    if (game.round?.revealedAt && !game.pausedAt && game.progression !== 'host_controlled') dates.push(this.nextRoundAt());
    return Math.min(...dates.filter(date => date > now));
  }

  persist() {
    this.game.requests = this.requests;
    this.game.messages = this.messages;
    this.sql.exec('insert or replace into game values (1, ?)', JSON.stringify(this.game));
  }

  /** Saves, plans the next alarm, and tells every phone. */
  async changed() {
    this.advance();
    this.persist();
    await this.ctx.storage.setAlarm(Math.max(this.nextAlarm(), Date.now() + 50));
    if (!this.game) return;
    for (const player of this.active()) {
      const sockets = this.sockets(player);
      if (!sockets.length) continue;
      const message = JSON.stringify({ state: this.view(player) });
      for (const socket of sockets) socket.send(message);
    }
    await this.report();
  }

  async alarm() {
    this.requests++;
    if (!this.game) return;
    if (this.game.closeAt && Date.now() >= this.game.closeAt) {
      for (const socket of this.ctx.getWebSockets()) socket.close(4003, 'game_over');
      await this.report();
      this.game = null;
      await this.ctx.storage.deleteAll();
      return;
    }
    await this.changed();
  }

  /** Only what this player may know: neither the owner nor the key of the next photos. */
  view(me) {
    const game = this.game;
    const round = game.round;
    const media = round && game.media.find(item => item.id === round.media);
    const owners = new Set(this.active().map(player => player.id));
    const view = {
      status: game.status, mode: 'photos', progression: game.progression, media_count: game.media_count,
      pool_count: game.pool_count ?? 0, photos: game.photos !== false, hide_count: game.hide_count === true,
      response_seconds: game.response_seconds, next_delay_seconds: game.next_delay_seconds,
      screenshots_allowed: game.screenshots_allowed, countdown: game.countdown === true, bonuses: game.bonuses === true,
      finale: game.finale === true, tiebreak: game.tiebreak === true, teams: game.teams === true, videos: game.videos === true,
      special: game.special ?? 'never', modes: game.modes ?? [], name: game.name ?? '', paused: Boolean(game.pausedAt),
      me: me.id, is_host: game.host === me.id, has_key: me.hasKey, game_key: me.gameKey,
      needs_key: me.hasKey ? this.active().filter(player => !player.hasKey)
        .map(player => ({ id: player.id, public_key: player.publicKey })) : [],
      players: this.active().map(player => ({
        id: player.id, nickname: player.nickname, avatar: player.avatar, status: player.status,
        is_host: game.host === player.id, score: player.score, away: Boolean(player.awaySince),
        team: player.team ?? 0, streak: player.streak ?? 0, title: player.title ?? null, titles: player.titles ?? null,
      })),
    };
    if (game.teams) {
      // Average, so that a team with one more player has no advantage.
      view.team_scores = [0, 1].map(team => {
        const members = this.active().filter(player => (player.team ?? 0) === team);
        return members.length ? Math.round(members.reduce((sum, player) => sum + player.score, 0) / members.length) : 0;
      });
    }
    if (round) {
      const revealed = round.revealedAt !== null;
      view.round = {
        id: round.id, number: round.number, kind: media.kind ?? 'photo', path: round.media, light: media.light, key: media.key,
        total: game.media.filter(item => !item.spare && (item.used || owners.has(item.owner))).length,
        // The bomb says nothing about its own time.
        remaining_ms: Math.max(0, (round.mode === 'bomb' ? round.startedAt + game.response_seconds * SECOND : round.deadline) - this.now()),
        duration_ms: (round.mode === 'bomb' ? game.response_seconds : round.seconds ?? game.response_seconds) * SECOND, starts_in_ms: Math.max(0, round.startedAt - this.now()), revealed,
        first: round.first === true, finale: round.finale === true, mode: round.mode ?? null, tiebreak: Boolean(round.only),
        can_answer: this.expected().includes(me),
        waiting: revealed ? [] : this.expected().filter(player => !round.answers[player.id]).map(player => player.id),
        answered: Boolean(round.answers[me.id]), confirmed: round.confirmed.includes(me.id),
        owner_id: revealed ? media.owner : null,
        my_points: revealed ? round.gains?.[me.id]?.points ?? 0 : null,
        my_bonuses: revealed ? round.gains?.[me.id]?.bonuses ?? [] : [], nobody: revealed && round.nobody,
        my_earned: revealed ? round.gains?.[me.id]?.earned ?? 0 : null, my_extras: revealed ? round.gains?.[me.id]?.extras ?? [] : [],
        live_votes: !revealed && round.mode === 'live'
          ? Object.entries(round.answers).map(([player, answer]) => ({ player, guess: answer.player })) : null,
        votes: revealed ? Object.entries(round.answers).map(([player, answer]) => ({ player, guess: answer.player })) : [],
      };
    }
    return view;
  }

  /** Numbers only: never a nickname or a photo. */
  async report() {
    const game = this.game;
    const players = this.active().filter(player => !player.awaySince).length;
    const ready = game.status === 'waiting' ? this.active().filter(player => player.status === 'ready').length : 0;
    const key = `${players} ${game.status} ${ready}`;
    if (key === game.reported && this.requests < 25 && Date.now() - game.reportedAt < 60 * MINUTE) return;
    const { requests, messages } = this;
    const bytes = this.sql.exec('select coalesce(sum(size), 0) as bytes from blobs').one().bytes;
    try {
      await this.env.STATS.get(this.env.STATS.idFromName('stats')).report(this.ctx.id.toString(), players,
        game.status, bytes, requests + Math.ceil(messages / 20) + 1, players ? null : game.emptySince ?? Date.now());
    } catch (error) {
      // Never disturbs a game: sent again with the next change.
      return;
    }
    // Other calls may have arrived in the meantime.
    this.requests -= requests;
    this.messages -= messages;
    game.reported = key;
    game.reportedAt = Date.now();
    if (this.game === game) this.persist();
  }
}

/** Returned by the actions that do not change the game: nothing to save. */
const QUIET = Symbol('quiet');

const ACTIONS = {
  set_avatar(room, me, { avatar }) {
    need(isText(avatar, 60) && (/^monster:\d{1,2}$/.test(avatar)
      || (avatar.startsWith('image:') && UUID.test(avatar.slice(6)))), 'invalid_avatar');
    me.avatar = avatar;
  },
  share_key(room, me, { player, data }) {
    const target = room.game.players.find(other => other.id === player);
    need(me.hasKey && target && isText(data, 300), 'invalid_key');
    if (target.hasKey) return;
    target.gameKey = { from: me.publicKey, data };
    target.hasKey = true;
  },
  register_media(room, me, { id, key, light = null, kind = 'photo', spare = false }) {
    const game = room.game;
    if (game.media.some(media => media.id === id && media.owner === me.id)) return;
    need(game.status === 'waiting', 'game_already_started');
    need(UUID.test(id) && isText(key, 300) && (light === null || UUID.test(light)), 'invalid_photo');
    need(kind === 'photo' || (kind === 'video' && game.videos), 'invalid_photo');
    const isSpare = spare === true;
    need(game.media.filter(media => media.owner === me.id && Boolean(media.spare) === isSpare).length < (isSpare ? 1 : game.media_count), 'too_many_photos');
    for (const blob of light ? [id, light] : [id]) {
      need(room.sql.exec('select 1 from blobs where id = ? and player = ?', blob, me.id).toArray().length, 'photo_not_found');
    }
    game.media.push({ id, light, owner: me.id, key, used: false, kind, spare: isSpare });
  },
  ready(room, me) {
    need(room.game.status === 'waiting', 'game_already_started');
    need(room.game.media.filter(media => media.owner === me.id && !media.spare).length === room.game.media_count, 'media_not_ready');
    me.status = 'ready';
  },
  start(room, me) {
    need(room.game.host === me.id, 'host_required');
    need(room.game.status === 'waiting', 'game_already_started');
    need(room.active().length >= 2, 'two_players_required');
    need(room.active().every(player => player.status === 'ready'), 'players_not_ready');
    need(!room.game.teams || new Set(room.active().map(player => player.team ?? 0)).size === 2, 'empty_team');
    room.startRound();
  },
  answer(room, me, { round: id, player }) {
    const round = room.game.round;
    need(round && round.id === id && !round.revealedAt, 'round_not_active');
    need(!room.game.pausedAt, 'game_paused');
    need(room.expected().includes(me), 'not_in_tiebreak');
    need(Date.now() < round.deadline, 'answer_deadline_passed');
    need(room.active().some(other => other.id === player), 'invalid_guess_player');
    if (round.answers[me.id]) return;
    const spent = Math.max(0, (Date.now() - round.startedAt) / (round.deadline - round.startedAt));
    const right = room.game.media.find(media => media.id === round.media).owner === player;
    round.answers[me.id] = { player, spent, points: right ? room.worth(spent) : 0 };
  },
  confirm(room, me, { round: id }) {
    const round = room.game.round;
    if (round?.id === id && round.revealedAt && !round.confirmed.includes(me.id)) round.confirmed.push(me.id);
  },
  next(room, me) {
    need(room.game.host === me.id, 'host_required');
    if (room.game.round?.revealedAt && !room.game.pausedAt) room.startRound();
  },
  pause(room, me, { paused }) {
    need(room.game.host === me.id, 'host_required');
    need(room.game.status === 'playing', 'round_not_active');
    room.setPaused(paused === true);
  },
  set_rules(room, me, { rules }) {
    need(room.game.host === me.id, 'host_required');
    need(room.game.status === 'waiting', 'game_already_started');
    need(rules && typeof rules === 'object', 'invalid_rules');
    Object.assign(room.game, readRules(rules));
  },
  give_host(room, me, { player }) {
    need(room.game.host === me.id, 'host_required');
    const target = room.active().find(other => other.id === player);
    need(target && !target.awaySince, 'invalid_player');
    room.game.host = target.id;
  },
  set_team(room, me, { team, player = me.id }) {
    need(room.game.status === 'waiting', 'game_already_started');
    need(player === me.id || room.game.host === me.id, 'host_required');
    const target = room.active().find(other => other.id === player);
    need(target && isInt(team, 0, 1), 'invalid_player');
    target.team = team;
  },
  react(room, me, { emoji }) {
    need(isInt(emoji, 0, REACTIONS - 1), 'invalid_reaction');
    if (!room.tooSoon('react ' + me.id, 400)) room.tell({ reaction: { player: me.id, emoji } });
    return QUIET;
  },
  nudge(room, me, { player }) {
    const target = room.active().find(other => other.id === player);
    need(target && target !== me, 'invalid_player');
    if (!room.tooSoon('nudge ' + player, 5 * SECOND)) room.tell({ nudge: me.id }, [target]);
    return QUIET;
  },
  captured(room, me) {
    if (!room.tooSoon('captured ' + me.id, 2 * SECOND)) room.tell({ captured: me.id });
    return QUIET;
  },
  async replay(room, me) {
    need(room.game.host === me.id, 'host_required');
    if (room.game.status === 'waiting') return;
    need(room.game.status === 'finished', 'game_already_started');
    const refusal = await room.env.STATS.get(room.env.STATS.idFromName('stats')).admit(null);
    need(!refusal, refusal);
    // Other calls may have been handled in the meantime.
    if (room.game?.status === 'finished') room.replay();
  },
  kick(room, me, { player }) {
    need(room.game.host === me.id, 'host_required');
    const target = room.active().find(other => other.id === player);
    need(target && target !== me, 'invalid_player');
    target.status = 'kicked';
    if (room.game.status === 'waiting') room.forgetPhotos(target);
    for (const socket of room.sockets(target)) {
      // Told explicitly: the closing itself may take a while to reach the phone.
      socket.send(JSON.stringify({ closed: 'player_kicked' }));
      socket.close(4001, 'player_kicked');
    }
  },
  leave(room, me) {
    me.status = 'left';
    if (room.game.status === 'waiting') room.forgetPhotos(me);
  },
};

/** Live numbers and daily quota. */
export class Stats extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec(`
      create table if not exists rooms (id text primary key, players integer not null, status text not null, bytes integer not null, at integer not null);
      create table if not exists days (day text primary key, requests integer not null default 0, games integer not null default 0, peak integer not null default 0);
      create table if not exists flags (name text primary key, value integer not null);
      create table if not exists texts (name text primary key, value text not null, at integer not null);
      create table if not exists bugs (id integer primary key autoincrement, message text not null, info text not null, at integer not null);
      create table if not exists faults (id integer primary key autoincrement, message text not null, at integer not null);
      `);
    if (!this.sql.exec("select 1 from pragma_table_info('rooms') where name = 'empty_since'").toArray().length) {
      this.sql.exec('alter table rooms add column empty_since integer');
    }
    this.addresses = new Map();
    this.reporters = new Map();
    this.hour = 0;
  }

  today() {
    return new Date().toISOString().slice(0, 10);
  }

  count(requests, games = 0, peak = 0) {
    this.sql.exec(`insert into days values (?, ?, ?, ?) on conflict (day) do update set
      requests = requests + excluded.requests, games = games + excluded.games, peak = max(peak, excluded.peak)`,
      this.today(), requests, games, peak);
  }

  /** A game without any connected player is neither playing nor waiting: it is about to be deleted. */
  live() {
    return this.sql.exec(`select coalesce(sum(players), 0) as players,
      coalesce(sum(players > 0 and status = 'playing'), 0) as playing,
      coalesce(sum(players > 0 and status = 'waiting'), 0) as waiting,
      coalesce(sum(players = 0), 0) as empty,
      coalesce(sum(case when players = 0 then bytes end), 0) as empty_bytes,
      max(case when players = 0 then coalesce(empty_since, at) + ${ABANDONED} end) as empty_until,
      coalesce(sum(bytes), 0) as bytes from rooms where at > ?`, Date.now() - 3 * 60 * MINUTE).one();
  }

  /** Reason to refuse a new game, or null. */
  admit(address) {
    const hour = Math.floor(Date.now() / (60 * MINUTE));
    if (hour !== this.hour) this.addresses.clear();
    this.hour = hour;
    // No address for a new game with the same players.
    const games = address ? (this.addresses.get(address) ?? 0) + 1 : 0;
    if (address) this.addresses.set(address, games);
    if (games > GAMES_PER_HOUR_AND_ADDRESS) return 'too_many_games';
    if (this.paused()) return 'games_paused';
    const requests = this.sql.exec('select requests from days where day = ?', this.today()).toArray()[0]?.requests ?? 0;
    if (requests >= DAILY_REQUESTS * STOP_AT || this.live().bytes >= STORAGE_BYTES * STOP_AT) return 'server_full';
    this.count(1);
    return null;
  }

  report(room, players, status, bytes, requests, emptySince) {
    const known = this.sql.exec('select 1 from rooms where id = ?', room).toArray().length;
    if (status === 'finished') this.sql.exec('delete from rooms where id = ?', room);
    else this.sql.exec('insert or replace into rooms (id, players, status, bytes, at, empty_since) values (?, ?, ?, ?, ?, ?)',
      room, players, status, bytes, Date.now(), emptySince);
    this.count(requests, known || status === 'finished' ? 0 : 1, this.live().players);
  }

  text(name) {
    return this.sql.exec('select value, at from texts where name = ?', name).toArray()[0];
  }

  setText(name, value) {
    this.sql.exec('insert or replace into texts values (?, ?, ?)', name, value, Date.now());
  }

  /** The first phone using a key becomes its only phone. Changing the key frees it. */
  async checkDevice(owner, device, time, sign, method, body) {
    const bound = JSON.parse(this.text('device')?.value ?? 'null');
    const known = bound?.owner === owner ? bound.device : null;
    if (!device) return known ? 'other_device' : null;
    if (known && known !== device) return 'other_device';
    if (!(Math.abs(Date.now() - Number(time)) < 5 * MINUTE)) return 'wrong_clock';
    try {
      if (!await signed(device, sign, `${method}\n${time}\n${body}`)) return 'wrong_signature';
    } catch (error) {
      return 'wrong_signature';
    }
    if (!known) this.setText('device', JSON.stringify({ owner, device }));
    return null;
  }

  /** Shown for one day. */
  message() {
    const row = this.text('message');
    return row?.value && Date.now() - row.at < 24 * 60 * MINUTE ? { text: row.value, id: row.at } : { text: '', id: 0 };
  }

  async setMessage(text) {
    this.setText('message', text);
    if (!text) return;
    const ids = this.sql.exec('select id from rooms where players > 0').toArray();
    await Promise.allSettled(ids.map(({ id }) => this.env.ROOMS.get(this.env.ROOMS.idFromString(id)).notice(text)));
  }

  fault(message) {
    this.sql.exec('insert into faults (message, at) values (?, ?)', message, Date.now());
    this.sql.exec('delete from faults where id <= (select max(id) from faults) - 20');
  }

  /** Report written by a player. Reason to refuse it, or null. */
  bug(address, message, info) {
    const hour = Math.floor(Date.now() / (60 * MINUTE));
    const known = this.reporters.get(address);
    const sent = known?.hour === hour ? known.sent + 1 : 1;
    if (this.reporters.size > 1000) this.reporters.clear();
    this.reporters.set(address, { hour, sent });
    if (sent > BUGS_PER_HOUR_AND_ADDRESS) return 'too_many_bugs';
    this.sql.exec('insert into bugs (message, info, at) values (?, ?, ?)', message, info, Date.now());
    this.sql.exec('delete from bugs where id <= (select max(id) from bugs) - 50');
    this.count(1);
    return null;
  }

  clearBugs() {
    this.sql.exec('delete from bugs');
  }

  /** From the average cost of the games of the week. */
  gamesLeft(days) {
    const games = days.reduce((sum, day) => sum + day.games, 0);
    const requests = days.reduce((sum, day) => sum + day.requests, 0);
    const used = days.find(day => day.day === this.today())?.requests ?? 0;
    return Math.max(0, Math.floor((DAILY_REQUESTS * STOP_AT - used) / (games ? requests / games : 150)));
  }

  paused() {
    return this.sql.exec("select value from flags where name = 'paused'").toArray()[0]?.value === 1;
  }

  setPaused(paused) {
    this.sql.exec("insert or replace into flags values ('paused', ?)", paused ? 1 : 0);
  }

  /** Stops every known game and deletes its photos. */
  async purge() {
    const ids = this.sql.exec('select id from rooms').toArray().map(row => row.id);
    let games = 0;
    let errors = 0;
    for (let i = 0; i < ids.length; i += 20) {
      await Promise.all(ids.slice(i, i + 20).map(async id => {
        try {
          await this.env.ROOMS.get(this.env.ROOMS.idFromString(id)).purge();
          this.sql.exec('delete from rooms where id = ?', id);
          games++;
        } catch (error) {
          errors++;
        }
      }));
    }
    this.count(ids.length);
    return { games, errors };
  }

  summary() {
    this.sql.exec('delete from rooms where at < ?', Date.now() - 3 * 60 * MINUTE);
    this.count(2);
    const days = this.sql.exec('select day, requests, games, peak from days order by day desc limit 7').toArray();
    return {
      ...this.live(), paused: this.paused(), requests_limit: DAILY_REQUESTS, bytes_limit: STORAGE_BYTES,
      days, games_left: this.gamesLeft(days), message: this.message().text,
      bugs: this.sql.exec('select message, info, at from bugs order by id desc limit 20').toArray(),
      faults: this.sql.exec('select message, at from faults order by id desc limit 5').toArray(),
    };
  }
}
