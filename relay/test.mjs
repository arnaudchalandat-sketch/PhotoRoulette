// Full games against the server. Local by default; node test.mjs https://... tests a deployed one.
import { createHash, randomBytes, randomUUID } from 'node:crypto';

const remote = process.argv[2];
const ownerKey = randomBytes(24).toString('hex');
let server;
let base = remote;
if (!remote) {
  const { createTestHarness } = await import('wrangler');
  server = createTestHarness({ workers: [{
    configPath: new URL('wrangler.jsonc', import.meta.url),
    secrets: { OWNER_HASH: createHash('sha256').update(ownerKey).digest('hex') },
  }] });
  base = (await server.listen()).url.href.replace(/\/$/, '');
}
const { WebSocket } = await import('ws');

let failed = 0;
const check = (label, ok) => { console.log(`${ok ? 'ok' : 'FAIL'}: ${label}`); if (!ok) failed++; };
const sleep = ms => new Promise(done => setTimeout(done, ms));
const newCode = () => Array.from(randomBytes(6), byte => 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'[byte % 32]).join('');
const http = async (method, path, token, body) => {
  const response = await fetch(base + path, { method, body, headers: { Authorization: `Bearer ${token}` } });
  const bytes = Buffer.from(await response.arrayBuffer());
  let data = {};
  try { data = JSON.parse(bytes); } catch { /* photo */ }
  return { status: response.status, bytes, data };
};

class Player {
  constructor(name) { this.name = name; this.token = randomBytes(32).toString('hex'); this.calls = new Map(); this.n = 0; }
  async create(code, rules = {}) {
    this.code = code;
    return http('PUT', `/games/${code}`, this.token, JSON.stringify({ nickname: this.name, public_key: 'pk' + this.name,
      media_count: 3, response_seconds: 5, next_delay_seconds: 0, progression: 'automatic', ...rules }));
  }
  async join(code) {
    this.code = code;
    return http('POST', `/games/${code}/join`, this.token, JSON.stringify({ nickname: this.name, public_key: 'pk' + this.name }));
  }
  async connect() {
    this.socket = new WebSocket(`${base.replace(/^http/, 'ws')}/games/${this.code}/ws`, { headers: { Authorization: `Bearer ${this.token}` } });
    this.socket.on('message', data => {
      const message = JSON.parse(data);
      if (message.closed) this.told = message.closed;
      else if (message.state) this.state = message.state;
      else { this.calls.get(message.n)?.(message); this.calls.delete(message.n); }
    });
    this.socket.on('close', closeCode => { this.closed = closeCode; });
    this.socket.on('error', () => {});
    await this.until(state => state);
  }
  call(action, args = {}) {
    const n = ++this.n;
    return new Promise((done, stop) => {
      setTimeout(() => stop(new Error('timeout ' + action)), 8000).unref();
      this.calls.set(n, done);
      this.socket.send(JSON.stringify({ n, do: action, ...args }));
    });
  }
  async until(test, ms = 15000) {
    const end = Date.now() + ms;
    while (Date.now() < end) { if (this.state && test(this.state)) return this.state; await sleep(30); }
    throw new Error(`${this.name}: expected state never came`);
  }
  async send(count = 3) {
    this.photos = [];
    for (let i = 0; i < count; i++) {
      const photo = { id: randomUUID(), bytes: randomBytes(i ? 20_000 : 3_200_000) };
      const put = await http('PUT', `/games/${this.code}/blobs/${photo.id}`, this.token, photo.bytes);
      if (put.status !== 201) throw new Error('upload ' + put.status);
      photo.light = randomUUID();
      await http('PUT', `/games/${this.code}/blobs/${photo.light}`, this.token, Buffer.from('light ' + photo.id));
      const answer = await this.call('register_media', { id: photo.id, light: photo.light, key: 'key-' + photo.id });
      if (answer.error) throw new Error(answer.error);
      this.photos.push(photo);
    }
    return this.call('ready');
  }
}

try {
  let code = newCode();
  let [ana, bob, cleo] = ['Ana', 'Bob', 'Cleo'].map(name => new Player(name));
  check('unknown code refused', (await bob.join(newCode())).data.error === 'game_not_found');
  check('invalid pool refused', (await ana.create(newCode(), { pool_count: 61 })).data.error === 'invalid_rules');
  check('game created', (await ana.create(code, { pool_count: 15 })).status === 201);
  check('code already used', (await cleo.create(code)).status === 409);
  await ana.connect();
  check('nickname already used', (await Object.assign(new Player('ana')).join(code)).data.error === 'nickname_already_used');
  check('pool announced to guests', (await bob.join(code)).data.pool_count === 15); await bob.connect();
  check('pool kept in the state', bob.state.pool_count === 15 && bob.state.media_count === 3);
  const waiting = await ana.until(state => state.needs_key.length === 1);
  await ana.call('share_key', { player: waiting.needs_key[0].id, data: 'wrapped' });
  check('game key delivered', (await bob.until(state => state.has_key)).game_key.data === 'wrapped');
  check('ready without photos refused', (await bob.call('ready')).error === 'media_not_ready');
  await ana.send(); await bob.send();
  check('start by a guest refused', (await bob.call('start')).error === 'host_required');

  await cleo.join(code); await cleo.connect();
  await ana.call('kick', { player: cleo.state.me });
  await sleep(300);
  check('kicked player told and disconnected', cleo.told === 'player_kicked' && cleo.socket.readyState !== WebSocket.OPEN);
  check('kicked player cannot come back', (await cleo.join(code)).data.error === 'player_kicked');

  await bob.call('leave'); bob.socket.close();
  await bob.join(code); bob.state = null; await bob.connect();
  check('photos can be sent again after leaving', !(await bob.send()).error);
  check('photo refused before its round', (await http('GET', `/games/${code}/blobs/${bob.photos[0].id}`, ana.token)).status === 403);

  check('start', !(await ana.call('start')).error);
  const all = [...ana.photos, ...bob.photos];
  for (let n = 1; n <= 6; n++) {
    const state = await ana.until(s => s.round?.number === n);
    const photo = all.find(item => item.id === state.round.path);
    const got = await http('GET', `/games/${code}/blobs/${photo.id}`, ana.token);
    check(`round ${n}: photo intact, owner hidden`, got.bytes.equals(photo.bytes) && state.round.owner_id === null
      && state.round.key === 'key-' + photo.id);
    if (n === 1) {
      const other = all.find(item => item.id !== photo.id);
      const light = await http('GET', `/games/${code}/blobs/${state.round.light}`, ana.token);
      check('light version during its round', light.bytes.toString() === 'light ' + photo.id);
      check('light version of another photo refused', (await http('GET', `/games/${code}/blobs/${other.light}`, ana.token)).status === 403);
      check('another photo refused', (await http('GET', `/games/${code}/blobs/${other.id}`, ana.token)).status === 403);
    }
    if (n === 2) {
      bob.socket.terminate(); bob.state = null;
      check('return during the game', (await bob.join(code)).data.status === 'playing');
      await bob.connect();
    }
    await bob.until(s => s.round?.number === n);
    for (const player of [ana, bob]) await player.call('answer', { round: state.round.id, player: player.state.me });
    await ana.until(s => s.round?.number === n && s.round.revealed && s.round.owner_id);
  }
  const end = await ana.until(state => state.status === 'finished');
  check('game finished with scores', end.players.reduce((sum, player) => sum + player.score, 0) > 0);
  const gone = await Promise.all(all.map(photo => http('GET', `/games/${code}/blobs/${photo.id}`, ana.token)));
  check('photos gone at the end', gone.every(result => result.status === 403));
  if (server) {
    const storage = await server.getWorker().getDurableObjectStorage('ROOMS', { name: code });
    const rows = await storage.exec('select (select count(*) from blobs) + (select count(*) from chunks) as n');
    check('nothing left in storage', rows[0].n === 0);
  }

  // Another game with the same players.
  check('replay by a guest refused', (await bob.call('replay')).error === 'host_required');
  check('replay', !(await ana.call('replay')).error);
  const again = await bob.until(state => state.status === 'waiting');
  check('same players, scores back to zero', again.players.length === 2
    && again.players.every(player => player.score === 0 && player.status === 'connected'));
  await ana.send(); await bob.send();
  check('second game starts', !(await ana.call('start')).error);
  check('second game begins at round 1', (await bob.until(state => state.round)).round.number === 1);
  if (remote) {
    for (const player of [ana, bob]) { await player.call('leave'); player.socket.close(); }
  } else {
    const purge = (await http('POST', '/admin', ownerKey, '{"purge":true}')).data;
    check(`all media deleted (${JSON.stringify(purge.purged)})`, purge.purged.games === 1 && purge.purged.errors === 0 && purge.bytes === 0);
    await sleep(300);
    check('players told', ana.told === 'closed_by_owner' && bob.told === 'closed_by_owner');
    const storage = await server.getWorker().getDurableObjectStorage('ROOMS', { name: code });
    check('no table left', (await storage.exec("select count(*) as n from sqlite_master where name in ('game', 'blobs', 'chunks')"))[0].n === 0);
    check('purged game gone', (await ana.join(code)).data.error === 'game_not_found');
  }

  // The host leaves the ranking: someone else can launch the next game.
  code = newCode(); [ana, bob] = ['Ana', 'Bob'].map(name => new Player(name));
  await ana.create(code); await ana.connect(); await bob.join(code); await bob.connect();
  await ana.send(); await bob.send(); await ana.call('start');
  for (let n = 1; n <= 6; n++) {
    const state = await ana.until(s => s.round?.number === n);
    await bob.until(s => s.round?.number === n);
    for (const player of [ana, bob]) await player.call('answer', { round: state.round.id, player: player.state.me });
  }
  await bob.until(state => state.status === 'finished');
  await ana.call('leave'); ana.socket.close();
  await bob.until(state => state.is_host);
  check('replay after the departure of the host', !(await bob.call('replay')).error);
  check('the host who left is not kept', (await bob.until(state => state.status === 'waiting')).players.length === 1);
  await bob.call('leave'); bob.socket.close();
  check('version announced', Number.isInteger((await http('GET', '/version', 'none')).data.code));

  // A player and then the host vanish.
  code = newCode(); [ana, bob] = ['Ana', 'Bob'].map(name => new Player(name));
  await ana.create(code, { progression: 'host_controlled' }); await ana.connect();
  await bob.join(code); await bob.connect();
  await ana.send(); await bob.send(); await ana.call('start');
  await bob.until(state => state.round);
  if (!remote) {
    const live = (await http('GET', '/admin', ownerKey)).data;
    check('panel: one live game with its photos', live.players === 2 && live.playing === 1 && live.empty === 0 && live.bytes > 6_000_000);
  }
  ana.socket.terminate();
  await bob.until(state => state.round.revealed);
  const replaced = await bob.until(state => state.is_host, 45000);
  check('missing host replaced', replaced.is_host);
  await bob.call('next');
  check('game continues without him', (await bob.until(state => state.round.number === 2)).round.number === 2);
  await bob.call('leave'); bob.socket.close();

  check('panel refused without the key', (await http('GET', '/admin', randomBytes(24).toString('hex'))).status === 403);
  if (!remote) {
    const panel = (await http('GET', '/admin', ownerKey)).data;
    check(`panel (${JSON.stringify(panel.days[0])})`, panel.days[0].games === 5 && panel.days[0].requests > 20);
    check('panel: abandoned game not counted as playing', panel.players === 0 && panel.playing === 0 && panel.empty === 1
      && panel.empty_bytes > 6_000_000 && panel.empty_until > Date.now() && panel.empty_until < Date.now() + 6 * 60_000);
    await http('POST', '/admin', ownerKey, '{"paused":true}');
    check('new games paused', (await new Player('Zoe').create(newCode())).data.error === 'games_paused');
  }
} catch (error) {
  failed++;
  console.log('FAIL:', error.stack);
} finally {
  await server?.close();
}
console.log(`Failures: ${failed}`);
process.exit(failed ? 1 : 0);
