// PR_SERVER (http://127.0.0.1:8787) targets another server, PR_NAME changes the nickname.
// Joins a lobby as a real encrypted player: node tools/robot.mjs <code> <picture.jpg> [seconds] [games]
import { createCipheriv, createDecipheriv, createHash, createPrivateKey, createPublicKey, diffieHellman, generateKeyPairSync, randomBytes, randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';

const { WebSocket } = createRequire(new URL('../relay/package.json', import.meta.url))('ws');
const [code, picture, seconds = '300', games = '1'] = process.argv.slice(2);
const server = process.env.PR_SERVER ?? 'https://photoroulette.photoroulette-jeu.workers.dev';
const nickname = process.env.PR_NAME ?? 'Robot';
const token = randomBytes(32).toString('hex');
const headers = { Authorization: `Bearer ${token}` };
const pair = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
const myPublic = pair.publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
const shared = other => createHash('sha256').update('photoroulette game key').update(diffieHellman({
  privateKey: pair.privateKey, publicKey: createPublicKey({ key: Buffer.from(other, 'base64'), type: 'spki', format: 'der' }),
})).digest();
const encrypt = (key, data) => {
  const iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', key, iv);
  return Buffer.concat([iv, cipher.update(data), cipher.final(), cipher.getAuthTag()]);
};
const decrypt = (key, data) => {
  const decipher = createDecipheriv('aes-256-gcm', key, data.subarray(0, 12));
  decipher.setAuthTag(data.subarray(-16));
  return Buffer.concat([decipher.update(data.subarray(12, -16)), decipher.final()]);
};
const isPicture = data => data.subarray(0, 2).toString('hex') === 'ffd8' || data.subarray(1, 4).toString() === 'PNG';
const log = (...args) => console.log(new Date().toISOString().slice(11, 19), ...args);

const joined = await fetch(`${server}/games/${code}/join`, { method: 'POST', headers, body: JSON.stringify({ nickname, public_key: myPublic }) });
const game = await joined.json();
log('join', joined.status, JSON.stringify(game));
if (!joined.ok) process.exit(1);

const socket = new WebSocket(`${server.replace(/^http/, 'ws')}/games/${code}/ws`, { headers });
let n = 0;
let gameKey;
let last = '';
let finished = 0;
let status = '';
const done = new Set();
const calls = new Map();
const call = (action, args = {}) => new Promise(resolve => {
  calls.set(++n, resolve);
  socket.send(JSON.stringify({ n, do: action, ...args }));
});
const once = (key, task) => { if (!done.has(key)) { done.add(key); task().catch(error => log('FAIL', key, error.message)); } };

async function sendPhotos() {
  for (let i = 0; i < game.media_count; i++) {
    const id = randomUUID();
    const key = randomBytes(32);
    const put = await fetch(`${server}/games/${code}/blobs/${id}`, { method: 'PUT', headers, body: encrypt(key, readFileSync(picture)) });
    const answer = await call('register_media', { id, key: encrypt(gameKey, key).toString('base64') });
    if (!put.ok || answer.error) throw new Error(`photo ${put.status} ${answer.error}`);
  }
  log('ready', JSON.stringify(await call('ready')));
}

async function check(round) {
  const key = decrypt(gameKey, Buffer.from(round.key, 'base64'));
  for (const id of [round.path, round.light].filter(Boolean)) {
    const raw = Buffer.from(await (await fetch(`${server}/games/${code}/blobs/${id}`, { headers })).arrayBuffer());
    log(`round ${round.number}: ${raw.length} bytes, readable on the server: ${isPicture(raw)}, decrypted: ${isPicture(decrypt(key, raw))}`);
  }
}

socket.on('message', data => {
  if (data.toString() === 'pong') return;
  const message = JSON.parse(data);
  if (message.n) { calls.get(message.n)?.(message); calls.delete(message.n); return; }
  const state = message.state;
  if (!state) { log('closed', message.closed); return; }
  const summary = `${state.status} host=${state.is_host} round=${state.round?.number ?? '-'} revealed=${state.round?.revealed ?? '-'} ${state.players.map(p => `${p.nickname}/${p.status}/${p.score}`).join(' ')}`;
  if (summary !== last) log(summary);
  last = summary;
  if (state.game_key && !gameKey) {
    gameKey = decrypt(shared(state.game_key.from), Buffer.from(state.game_key.data, 'base64'));
    log('game key received');
  }
  if (gameKey && state.status === 'waiting') once('photos ' + finished, sendPhotos);
  for (const other of gameKey ? state.needs_key : []) {
    once('key ' + other.public_key, () => call('share_key', { player: other.id, data: encrypt(shared(other.public_key), gameKey).toString('base64') }));
  }
  const round = state.round;
  if (round && !round.revealed) {
    once('check ' + round.id, () => check(round));
    once('answer ' + round.id, () => call('answer', { round: round.id, player: state.players[Math.floor(Math.random() * state.players.length)].id }));
  }
  if (round?.revealed) once('confirm ' + round.id, () => call('confirm', { round: round.id }));
  if (state.status === 'finished' && status !== 'finished') {
    log('FINISHED', ++finished);
    if (finished >= Number(games)) setTimeout(() => process.exit(0), 500);
  }
  status = state.status;
});
socket.on('close', closeCode => { log('socket closed', closeCode); process.exit(1); });
socket.on('error', error => log('socket error', error.message));
setInterval(() => socket.readyState === 1 && socket.send('ping'), 20000);
setTimeout(() => { log('TIMEOUT'); process.exit(1); }, Number(seconds) * 1000);
