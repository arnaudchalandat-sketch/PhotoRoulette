// Full games against the server. Local by default; node test.mjs https://... tests a deployed one.
import { createHash, generateKeyPairSync, randomBytes, randomUUID, sign } from 'node:crypto';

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
const http = async (method, path, token, body, headers = {}) => {
  const response = await fetch(base + path, { method, body, headers: { Authorization: `Bearer ${token}`, ...headers } });
  const bytes = Buffer.from(await response.arrayBuffer());
  let data = {};
  try { data = JSON.parse(bytes); } catch { /* photo */ }
  return { status: response.status, bytes, data };
};

class Player {
  constructor(name) { this.name = name; this.token = randomBytes(32).toString('hex'); this.calls = new Map(); this.n = 0; this.events = []; }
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
      else if (message.reaction || message.nudge || message.captured || message.notice) this.events.push(message);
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
  async send(count = 3, spare = false) {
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
    if (spare) {
      this.spare = randomUUID();
      await http('PUT', `/games/${this.code}/blobs/${this.spare}`, this.token, Buffer.from('spare'));
      const answer = await this.call('register_media', { id: this.spare, key: 'spare', spare: true });
      if (answer.error) throw new Error(answer.error);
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

  // Bonuses, special rounds, votes, pause, reactions, teams and tiebreak.
  const rules = { response_seconds: 30, countdown: true, bonuses: true, finale: true, tiebreak: true, special: 'always', modes: ['blur', 'bw'],
    videos: true, name: 'Les potes', progression: 'host_controlled' };
  const trio = () => ['Ana', 'Bob', 'Cleo'].map(name => new Player(name));
  const gather = async (group, extra) => {
    const room = newCode();
    if ((await group[0].create(room, { ...rules, ...extra })).status !== 201) throw new Error('create');
    await group[0].connect();
    for (const player of group.slice(1)) { await player.join(room); await player.connect(); }
    return room;
  };
  let players = trio(); [ana, bob, cleo] = players;
  code = await gather(players);
  check('unknown mode refused', (await new Player('Zed').create(newCode(), { special: 'always', modes: ['magic'] })).data.error === 'invalid_rules');
  check('rules visible by guests', bob.state.name === 'Les potes' && bob.state.bonuses && bob.state.special === 'always' && bob.state.videos);
  check('rules changed by a guest refused', (await bob.call('set_rules', { rules })).error === 'host_required');
  check('rules changed by the host', !(await ana.call('set_rules', { rules: { ...rules, name: 'Nouveau', next_delay_seconds: 0 } })).error
    && (await cleo.until(state => state.name === 'Nouveau')).media_count === 3);
  await ana.call('give_host', { player: bob.state.me });
  check('host role given', (await bob.until(state => state.is_host)).is_host && !(await ana.until(state => !state.is_host)).is_host);
  await bob.call('give_host', { player: ana.state.me });
  await ana.until(state => state.is_host);
  await bob.call('react', { emoji: 3 });
  await ana.call('nudge', { player: cleo.state.me });
  await sleep(300);
  check('reaction seen by all', ana.events.some(event => event.reaction?.emoji === 3 && event.reaction.player === bob.state.me));
  check('nudge seen by its target only', cleo.events.some(event => event.nudge) && !bob.events.some(event => event.nudge));
  check('invalid reaction refused', (await bob.call('react', { emoji: 99 })).error === 'invalid_reaction');
  for (const player of players) await player.send(3, true);
  check('second spare refused', (await ana.call('register_media', { id: ana.photos[0].light, key: 'x', spare: true })).error === 'too_many_photos');
  await ana.call('start');
  let state = await ana.until(s => s.round);
  check('countdown before the first round', state.round.first && state.round.starts_in_ms > 2000 && ['blur', 'bw'].includes(state.round.mode));
  await ana.call('pause', { paused: true });
  state = await bob.until(s => s.paused);
  const frozen = state.round.remaining_ms;
  check('answer refused during the pause', (await bob.call('answer', { round: state.round.id, player: bob.state.me })).error === 'game_paused');
  await sleep(1200);
  await ana.call('pause', { paused: false });
  state = await bob.until(s => !s.paused);
  check('time stops during the pause', Math.abs(state.round.remaining_ms - frozen) < 500);
  const ownerOf = id => players.find(player => [...player.photos.map(photo => photo.id), player.spare].includes(id));
  // Nobody ever finds: only the owner earns points, the same for everybody.
  for (let n = 1; n <= 9; n++) {
    state = await ana.until(s => s.round?.number === n);
    const owner = ownerOf(state.round.path);
    const others = players.filter(player => player !== owner);
    await Promise.all(players.map(player => player.until(s => s.round?.number === n)));
    if (n === 1) {
      await others[0].call('answer', { round: state.round.id, player: others[0].state.me });
      check('players still expected', (await owner.until(s => s.round.waiting.length === 2)).round.waiting.includes(owner.state.me));
      await others[1].call('answer', { round: state.round.id, player: others[0].state.me });
    } else for (const player of others) await player.call('answer', { round: state.round.id, player: player.state.me });
    // Same guess for himself: 0 points in every round.
    await owner.call('answer', { round: state.round.id, player: others[0].state.me });
    state = await owner.until(s => s.round?.number === n && s.round.revealed);
    if (n === 1) {
      check('votes shown', state.round.votes.length === 3 && state.round.votes.every(vote => vote.guess));
      check('nobody found: bonus for the owner', state.round.nobody && state.round.my_points === 50 && state.round.my_bonuses[0].kind === 'ghost');
    }
    if (n === 9) check('last round doubled', state.round.finale);
    await ana.call('next');
  }
  state = await ana.until(s => s.round?.number === 10);
  check('tiebreak between equal players', state.round.tiebreak && state.players.every(player => player.score === 150));
  const spareOwner = ownerOf(state.round.path);
  await Promise.all(players.map(player => player.until(s => s.round?.number === 10)));
  check('the owner does not take part in his tiebreak', !spareOwner.state.round.can_answer
    && (await spareOwner.call('answer', { round: state.round.id, player: spareOwner.state.me })).error === 'not_in_tiebreak');
  const [winner, loser] = players.filter(player => player !== spareOwner);
  await winner.call('answer', { round: state.round.id, player: spareOwner.state.me });
  await loser.call('answer', { round: state.round.id, player: loser.state.me });
  await ana.until(s => s.round?.revealed && s.round.number === 10);
  await ana.call('next');
  state = await ana.until(s => s.status === 'finished');
  const top = [...state.players].sort((a, b) => b.score - a.score);
  check('tiebreak decides', top[0].id === winner.state.me && top[0].score > top[1].score);
  check('titles given', state.players.every(player => player.title) && state.players.every(player => player.titles[0] === player.title && player.titles.length < 3)
    && new Set(state.players.flatMap(player => player.titles)).size === state.players.flatMap(player => player.titles).length);
  for (const player of players) { await player.call('leave'); player.socket.close(); }
  await sleep(500);
  check('a finished room gives its code back', (await new Player('Ana').create(code)).status === 201);

  // Streaks, fastest player and teams.
  players = trio(); [ana, bob, cleo] = players;
  await gather(players, { countdown: false, special: 'never', teams: true, finale: false });
  check('teams balanced', new Set(ana.state.players.map(player => player.team)).size <= 2 && cleo.state.players.length === 3);
  for (const player of players) await player.send();
  for (const player of players) await player.call('set_team', { team: 0 });
  check('empty team refused', (await ana.call('start')).error === 'empty_team');
  await bob.call('set_team', { team: 1 });
  await ana.call('start');
  const streaks = new Map();
  let bonusOk = true;
  for (let n = 1; n <= 4; n++) {
    state = await ana.until(s => s.round?.number === n);
    await Promise.all(players.map(player => player.until(s => s.round?.number === n)));
    const owner = ownerOf(state.round.path);
    const fast = players.find(player => player !== owner);
    for (const player of [fast, ...players.filter(player => player !== fast)]) await player.call('answer', { round: state.round.id, player: owner.state.me });
    for (const player of players) {
      const kinds = (await player.until(s => s.round?.number === n && s.round.revealed)).round.my_bonuses;
      if (player === owner) { bonusOk &&= !kinds.length; continue; }
      streaks.set(player, (streaks.get(player) ?? 0) + 1);
      bonusOk &&= kinds.some(bonus => bonus.kind === 'fastest') === (player === fast);
      bonusOk &&= kinds.some(bonus => bonus.kind === 'streak' && bonus.length === streaks.get(player)) === streaks.get(player) > 1;
    }
    await ana.call('next');
  }
  check('fastest and streak bonuses', bonusOk);
  const scores = ana.state.players;
  check('team score is an average', ana.state.team_scores[1] === scores.find(player => player.team === 1).score);
  for (const player of players) { await player.call('leave'); player.socket.close(); }

  // Spicy rounds: one game of nine rounds per rule, Ana always right, the others always wrong.
  const spicy = async (mode, extra = {}) => {
    players = trio(); [ana, bob, cleo] = players;
    const room = await gather(players, { countdown: false, bonuses: false, finale: false, modes: [mode], response_seconds: 10, ...extra });
    for (const player of players) await player.send();
    await ana.call('start');
    const round = await ana.until(s => s.round);
    await Promise.all(players.map(player => player.until(s => s.round)));
    return { room, round: round.round, owner: ownerOf(round.round.path) };
  };
  const vote = async (player, target) => player.call('answer', { round: player.state.round.id, player: target.state.me });
  const result = async player => (await player.until(s => s.round?.revealed)).round;
  const leave = async () => { for (const player of players) { await player.call('leave'); player.socket.close(); } };
  const others = owner => players.filter(player => player !== owner);

  if (!remote) {
    let { round, owner } = await spicy('allin', { hide_count: true, photos: false });
    check('hidden number and videos only announced', bob.state.hide_count === true && bob.state.photos === false && bob.state.videos === true);
    let [one, two] = others(owner);
    await vote(one, owner); await vote(two, two); await vote(owner, one);
    let mine = await result(one);
    check('double or nothing: doubled', mine.my_extras[0].kind === 'allin' && mine.my_points === mine.my_earned && mine.my_points > 100);
    check('double or nothing: never below zero', (await result(two)).my_extras[0].points === -50 && (await result(two)).my_points === 0
      && two.state.players.every(player => player.score >= 0));
    await leave();

    ({ round, owner } = await spicy('sprint'));
    check('sprint lasts five seconds', round.duration_ms === 5000 && round.starts_in_ms + 5200 > round.remaining_ms);
    await leave();
    ({ round, owner } = await spicy('bomb'));
    check('the bomb hides its time', round.duration_ms === 10000 && round.remaining_ms > 9500);
    await leave();

    ({ round, owner } = await spicy('first')); [one, two] = others(owner);
    await vote(one, owner); await vote(two, owner); await vote(owner, one);
    check('only the first one scores', (await result(one)).my_points > 0 && (await result(two)).my_points === 0);
    await leave();

    ({ round, owner } = await spicy('solo')); [one, two] = others(owner);
    await vote(one, owner); await vote(two, two); await vote(owner, one);
    check('alone to find: 200 points', (await result(one)).my_points === 200);
    await leave();

    ({ round, owner } = await spicy('trap')); [one, two] = others(owner);
    await vote(one, two); await vote(two, one); await vote(owner, one);
    check('trap: 40 points per fooled player', (await result(owner)).my_points === 80);
    await leave();

    ({ round, owner } = await spicy('live')); [one, two] = others(owner);
    await vote(one, two);
    check('votes seen live, without the truth', (await two.until(s => s.round.live_votes?.length === 1)).round.live_votes[0].guess === two.state.me
      && two.state.round.owner_id === null);
    await leave();

    ({ round, owner } = await spicy('crowd')); [one, two] = others(owner);
    await vote(one, two); await vote(two, owner); await vote(owner, two);
    check('the crowd is always right', (await result(one)).my_points === 100 && (await result(two)).my_points === 0 && (await result(owner)).my_points === 100);
    await leave();

    ({ round, owner } = await spicy('scapegoat')); [one, two] = others(owner);
    await vote(one, two); await vote(two, owner); await vote(owner, two);
    check('scapegoat loses points', (await result(two)).my_extras.some(extra => extra.kind === 'scapegoat' && extra.points === -50));
    await leave();

    ({ round, owner } = await spicy('jackpot')); [one, two] = others(owner);
    await vote(one, owner); await vote(two, two); await vote(owner, one);
    check('jackpot multiplies', (mine = await result(one)).my_extras[0].factor >= 1 && mine.my_extras[0].factor <= 5);
    await leave();

    // Two rules that depend on the scores: checked from the second round.
    for (const mode of ['thief', 'robin']) {
      ({ round, owner } = await spicy(mode, { next_delay_seconds: 0 })); [one, two] = others(owner);
      await vote(owner, owner); await vote(one, one); await vote(two, two);
      await result(ana); await ana.call('next');
      let seen = false;
      for (let n = 2; n <= 9 && !seen; n++) {
        state = await ana.until(s => s.round?.number === n);
        await Promise.all(players.map(player => player.until(s => s.round?.number === n)));
        const holder = ownerOf(state.round.path);
        const before = Object.fromEntries(state.players.map(player => [player.id, player.score]));
        for (const player of others(holder)) await vote(player, holder);
        await vote(holder, others(holder)[0]);
        const got = await Promise.all(players.map(result));
        const extras = got.flatMap(item => item.my_extras);
        if (mode === 'thief' && before[holder.state.me] >= 2) {
          seen = true;
          check('pickpocket: what is stolen is lost', extras.reduce((sum, extra) => sum + extra.points, 0) === 0 && extras.length === 3);
        }
        if (mode === 'robin' && extras.some(extra => extra.kind === 'poor')) { seen = true; check('Robin Hood helps the last one', true); }
        await ana.call('next');
      }
      if (!seen) check(mode + ' never happened', false);
      await leave();
    }
  }

  // Reports of the players.
  const report = (body, method = 'POST') => http(method, '/bug', 'none', JSON.stringify(body));
  check('empty report refused', (await report({ text: ' ', info: 'x' })).status === 400);
  if (!remote) {
    for (let i = 0; i < 5; i++) await report({ text: 'La roue est trop belle ' + i, info: '1.0.0, Android 16' });
    check('too many reports refused', (await report({ text: 'encore', info: 'x' })).data.error === 'too_many_bugs');
  }

  check('panel refused without the key', (await http('GET', '/admin', randomBytes(24).toString('hex'))).status === 403);
  if (!remote) {
    const panel = (await http('GET', '/admin', ownerKey)).data;
    check(`panel (${JSON.stringify(panel.days[0])})`, panel.days[0].games > 8 && panel.days[0].requests > 20);
    check('panel: abandoned game not counted as playing', panel.players === 0 && panel.playing === 0 && panel.empty >= 2
      && panel.empty_bytes > 6_000_000 && panel.empty_until > Date.now() && panel.empty_until < Date.now() + 6 * 60_000);
    check('games left estimated', panel.games_left > 0);
    const phone = () => {
      const pair = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
      const device = pair.publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
      return (method, body = '', time = Date.now()) => http(method, '/admin', ownerKey, body || undefined, { 'X-Device': device, 'X-Time': String(time),
        'X-Sign': sign('sha256', Buffer.from(`${method}\n${time}\n${createHash('sha256').update(body).digest('hex')}`), pair.privateKey).toString('base64') });
    };
    const mine = phone();
    check('old signature refused', (await mine('GET', '', Date.now() - 3_600_000)).data.error === 'wrong_clock');
    let signedOk = true;
    for (let i = 0; i < 20; i++) signedOk &&= (await mine('GET')).status === 200;
    check('signed requests accepted', signedOk);
    const bugs = (await mine('GET')).data.bugs;
    check('reports in the panel', bugs.length === 5 && bugs[0].message.endsWith('4') && bugs[0].info.startsWith('1.0.0'));
    check('reports cleared', (await mine('POST', '{"clear_bugs":true}')).data.bugs.length === 0);
    check('another phone refused', (await phone()('GET')).data.error === 'other_device');
    check('key alone refused', (await http('GET', '/admin', ownerKey)).data.error === 'other_device');
    const zoe = new Player('Zoe');
    await zoe.create(newCode()); await zoe.connect(); await sleep(300);
    await mine('POST', '{"message":"Bonjour à tous"}');
    await sleep(300);
    check('message to live games', zoe.events.some(event => event.notice === 'Bonjour à tous'));
    check('message to the home page', (await http('GET', '/version', 'none')).data.notice === 'Bonjour à tous');
    check('no bug recorded', (await mine('GET')).data.faults.length === 0);
    zoe.socket.send('{broken');
    await sleep(300);
    check('bug recorded without its content', (await mine('GET')).data.faults[0]?.message === 'SyntaxError');
    zoe.socket.close();
    await mine('POST', '{"paused":true}');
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
