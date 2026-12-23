'use strict';

document.documentElement.classList.add('js');

const INK = '#1e1240';
const YELLOW = '#ffd02e';
const PINK = '#ff76b1';
const BLUE = '#62c6ff';
const GREEN = '#55df90';
const ORANGE = '#ff9152';
const LILAC = '#bba1ff';
const COLORS = [PINK, BLUE, YELLOW, GREEN, ORANGE, LILAC];
const TURN = Math.PI * 2;
const calm = matchMedia('(prefers-reduced-motion: reduce)');
const $ = (selector) => document.querySelector(selector);

/* ---------- Monsters, ported from Ui.java ---------- */

function monsterSeed(index) {
  const quarter = Math.floor(index / 4);
  const shape = index % 4;
  const eyes = (index + quarter) % 3;
  const mouth = (Math.floor(index / 2) + Math.floor(index / 5)) % 4;
  const top = (index + quarter) % 4;
  return shape + 4 * eyes + 12 * mouth + 48 * top + 192 * (index % 3);
}

function paint(ctx, color) {
  ctx.fillStyle = color;
  ctx.fill();
  ctx.strokeStyle = INK;
  ctx.stroke();
}

function disc(ctx, x, y, r, color) {
  ctx.beginPath();
  ctx.arc(x, y, r, 0, TURN);
  paint(ctx, color);
}

function line(ctx, x1, y1, x2, y2) {
  ctx.beginPath();
  ctx.moveTo(x1, y1);
  ctx.lineTo(x2, y2);
  ctx.strokeStyle = INK;
  ctx.stroke();
}

function roundBox(ctx, x, y, w, h, r) {
  ctx.beginPath();
  ctx.moveTo(x + r, y);
  ctx.arcTo(x + w, y, x + w, y + h, r);
  ctx.arcTo(x + w, y + h, x, y + h, r);
  ctx.arcTo(x, y + h, x, y, r);
  ctx.arcTo(x, y, x + w, y, r);
  ctx.closePath();
}

function eye(ctx, x, y, r, look) {
  disc(ctx, x, y, r, '#fff');
  ctx.beginPath();
  ctx.arc(x + r * look, y + r * 0.1, r * 0.5, 0, TURN);
  ctx.fillStyle = INK;
  ctx.fill();
}

function monster(ctx, cx, cy, r, color, seed) {
  const shape = seed % 4;
  const eyes = Math.floor(seed / 4) % 3;
  const mouth = Math.floor(seed / 12) % 4;
  const top = Math.floor(seed / 48) % 4;
  const bodyY = cy + r * 0.16;
  const bodyR = r * 0.74;
  ctx.lineCap = 'round';
  ctx.lineJoin = 'round';
  ctx.lineWidth = r * 0.09;

  if (top === 0) {
    line(ctx, cx, bodyY - bodyR, cx + r * 0.12, cy - r * 0.78);
    disc(ctx, cx + r * 0.12, cy - r * 0.8, r * 0.13, '#fff');
  } else if (top === 3) {
    for (let i = -1; i <= 1; i++) {
      line(ctx, cx + i * r * 0.1, bodyY - bodyR * 0.95, cx + i * r * 0.28, cy - r * 0.86);
    }
  } else {
    for (const side of [-1, 1]) {
      if (top === 1) {
        ctx.beginPath();
        ctx.moveTo(cx + side * r * 0.62, cy - r * 0.18);
        ctx.lineTo(cx + side * r * 0.66, cy - r * 0.9);
        ctx.lineTo(cx + side * r * 0.18, cy - r * 0.5);
        ctx.closePath();
        paint(ctx, color);
      } else {
        disc(ctx, cx + side * r * 0.52, cy - r * 0.48, r * 0.26, color);
      }
    }
  }

  if (shape === 1) {
    roundBox(ctx, cx - bodyR, bodyY - bodyR, bodyR * 2, bodyR * 1.98, bodyR * 0.55);
  } else {
    ctx.beginPath();
    for (let angle = 0; angle < 360; angle += 5) {
      const a = (angle * Math.PI) / 180;
      const bump = shape === 2 ? 1 + 0.06 * Math.cos(9 * a) : 1;
      ctx.lineTo(
        cx + Math.cos(a) * bodyR * bump * (shape === 3 ? 1.08 : 1),
        bodyY + Math.sin(a) * bodyR * bump * (shape === 3 ? 0.9 : 1),
      );
    }
    ctx.closePath();
  }
  paint(ctx, color);

  const eyeY = bodyY - r * 0.2;
  const look = ((Math.floor(seed / 192) % 3) - 1) * 0.3;
  if (eyes === 1) {
    eye(ctx, cx, eyeY, r * 0.31, look);
  } else {
    const size = eyes === 0 ? r * 0.21 : r * 0.16;
    eye(ctx, cx - r * 0.29, eyeY, size, look);
    eye(ctx, cx + r * 0.29, eyeY, eyes === 0 ? size * 1.2 : size, look);
    if (eyes === 2) eye(ctx, cx, eyeY - r * 0.18, size, look);
  }

  const mouthY = bodyY + r * 0.24;
  if (mouth === 1) {
    ctx.beginPath();
    ctx.ellipse(cx, mouthY + r * 0.01, r * 0.34, r * 0.31, 0, 0, Math.PI);
    ctx.closePath();
    paint(ctx, INK);
    ctx.fillStyle = '#fff';
    ctx.fillRect(cx - r * 0.22, mouthY, r * 0.19, r * 0.12);
    ctx.fillRect(cx + r * 0.03, mouthY, r * 0.19, r * 0.12);
  } else if (mouth === 3) {
    disc(ctx, cx, mouthY + r * 0.1, r * 0.12, INK);
  } else {
    if (mouth === 2) {
      roundBox(ctx, cx, mouthY + r * 0.08, r * 0.24, r * 0.32, r * 0.12);
      paint(ctx, '#ff5470');
    }
    ctx.beginPath();
    ctx.ellipse(cx, mouthY - r * 0.02, r * 0.32, r * 0.2, 0, Math.PI / 18, (Math.PI * 17) / 18);
    ctx.strokeStyle = INK;
    ctx.stroke();
  }
}

/** Matches the canvas to its size on screen and returns its context, in CSS pixels. */
function prepare(canvas) {
  const ratio = Math.min(3, devicePixelRatio || 1);
  const width = canvas.clientWidth;
  const height = canvas.clientHeight;
  if (canvas.width !== Math.round(width * ratio) || canvas.height !== Math.round(height * ratio)) {
    canvas.width = Math.round(width * ratio);
    canvas.height = Math.round(height * ratio);
  }
  const ctx = canvas.getContext('2d');
  ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
  ctx.clearRect(0, 0, width, height);
  return { ctx, width, height };
}

function drawMonsters() {
  for (const canvas of document.querySelectorAll('canvas[data-monster]')) {
    if (!canvas.clientWidth) continue;
    const index = +canvas.dataset.monster;
    const { ctx, width, height } = prepare(canvas);
    monster(ctx, width / 2, height / 2, (Math.min(width, height) / 2) * 0.96, COLORS[index % 6], monsterSeed(index));
  }
}

/* ---------- Roulette ---------- */

const wheel = $('#wheel');
const wheelCanvas = wheel.querySelector('canvas');
const riders = [4, 13, 6, 11, 2, 17];
let angle = 12;
let speed = 10;
let last = 0;
let frame = 0;
let wheelVisible = true;

function drawWheel() {
  const { ctx, width } = prepare(wheelCanvas);
  const dp = width / 300;
  const cx = width / 2;
  const r = width / 2 - 4 * dp;
  const cy = 16 * dp + r;
  const inner = r - 18 * dp;

  ctx.fillStyle = INK;
  for (const y of [cy + 6 * dp, cy]) {
    ctx.beginPath();
    ctx.arc(cx, y, r, 0, TURN);
    ctx.fill();
  }

  ctx.save();
  ctx.translate(cx, cy);
  ctx.rotate((angle * Math.PI) / 180);
  ctx.lineJoin = 'round';
  ctx.lineWidth = 3 * dp;
  for (let i = 0; i < 6; i++) {
    const start = ((i * 60 - 120) * Math.PI) / 180;
    ctx.beginPath();
    ctx.moveTo(0, 0);
    ctx.arc(0, 0, inner, start, start + Math.PI / 3);
    ctx.closePath();
    paint(ctx, COLORS[i]);
  }
  for (let i = 0; i < 6; i++) {
    ctx.save();
    ctx.rotate((i * Math.PI) / 3);
    monster(ctx, 0, -inner * 0.65, inner * 0.27, COLORS[(i + 3) % 6], monsterSeed(riders[i]));
    ctx.restore();
  }
  for (let i = 0; i < 18; i++) {
    const a = (i * Math.PI) / 9;
    ctx.beginPath();
    ctx.arc(Math.cos(a) * (r - 9 * dp), Math.sin(a) * (r - 9 * dp), 3.5 * dp, 0, TURN);
    ctx.fillStyle = i % 2 ? '#fff' : YELLOW;
    ctx.fill();
  }
  ctx.restore();

  ctx.lineWidth = 3 * dp;
  disc(ctx, cx, cy, inner * 0.26, '#fff');
  disc(ctx, cx, cy, inner * 0.17, BLUE);
  disc(ctx, cx, cy, inner * 0.08, INK);
  ctx.beginPath();
  ctx.arc(cx + inner * 0.08, cy - inner * 0.08, inner * 0.035, 0, TURN);
  ctx.fillStyle = '#fff';
  ctx.fill();

  ctx.beginPath();
  ctx.moveTo(cx - 16 * dp, 3 * dp);
  ctx.lineTo(cx + 16 * dp, 3 * dp);
  ctx.lineTo(cx, 38 * dp);
  ctx.closePath();
  paint(ctx, '#fff');
}

function turn(now) {
  const elapsed = last ? Math.min(50, now - last) / 1000 : 0;
  last = now;
  angle = (angle + speed * elapsed) % 360;
  speed = 10 + (speed - 10) * Math.exp(-elapsed * 1.1);
  drawWheel();
  frame = requestAnimationFrame(turn);
}

/** Runs only while the roulette can be seen. */
function refreshWheel() {
  cancelAnimationFrame(frame);
  last = 0;
  if (wheelVisible && !calm.matches) frame = requestAnimationFrame(turn);
  else drawWheel();
}

wheel.addEventListener('click', () => {
  speed = 700 + Math.random() * 500;
  if (calm.matches) {
    angle = Math.random() * 360;
    drawWheel();
  }
});
calm.addEventListener('change', refreshWheel);
new IntersectionObserver((entries) => {
  wheelVisible = entries.at(-1).isIntersecting;
  refreshWheel();
}).observe(wheel);

/* ---------- Invented pictures ---------- */

const picture = (label, content) => `<svg viewBox="0 0 300 300" role="img" aria-label="${label}">
  <g stroke="${INK}" stroke-width="5" stroke-linejoin="round" stroke-linecap="round">${content}</g></svg>`;

const PICTURES = {
  pasta: picture(
    'Une casserole de pâtes en feu',
    `
    <path fill="${BLUE}" stroke="none" d="M0 0h300v300H0z"/>
    <path fill="#fff" d="M-5 222h310v90H-5z"/>
    <path fill="none" d="M60 222v83M150 222v83M240 222v83M-5 264h310"/>
    <path fill="${ORANGE}" d="M70 150c-14-44 18-54 12-92 28 14 30 34 30 34s8-46 42-72c-6 34 22 44 20 72 0 0 10-10 10-28 32 26 34 60 20 86z"/>
    <path fill="${YELLOW}" d="M104 150c-8-26 14-34 16-54 18 12 18 26 18 26s10-14 12-26c18 16 20 38 10 54z"/>
    <path fill="none" stroke="${YELLOW}" stroke-width="9" d="M64 152c-12 10-20 26-12 44M212 152c14 8 14 30 6 40"/>
    <path fill="${PINK}" d="M52 150h172v52a24 24 0 0 1-24 24H76a24 24 0 0 1-24-24z"/>
    <path fill="${INK}" d="M224 160h66v16h-66z"/>
    <path fill="none" stroke="#fff" stroke-width="7" d="M72 170v22"/>`,
  ),
  cat: picture(
    'Le museau d’un chat, beaucoup trop près',
    `
    <path fill="${LILAC}" stroke="none" d="M0 0h300v300H0z"/>
    <path fill="${ORANGE}" d="M22 150 6 4l104 58h80L294 4l-16 146c40 90-10 190-128 190S-18 240 22 150z"/>
    <path fill="${PINK}" d="m34 44 46 28-38 36zM266 44l-46 28 38 36z"/>
    <path fill="none" stroke-width="9" d="M150 64v34M122 70v22M178 70v22"/>
    <circle cx="88" cy="146" r="38" fill="${GREEN}"/><circle cx="212" cy="146" r="38" fill="${GREEN}"/>
    <ellipse cx="96" cy="146" rx="13" ry="30" fill="${INK}"/><ellipse cx="204" cy="146" rx="13" ry="30" fill="${INK}"/>
    <circle cx="101" cy="132" r="5" fill="#fff" stroke="none"/><circle cx="209" cy="132" r="5" fill="#fff" stroke="none"/>
    <path fill="${PINK}" d="M116 196h68l-34 36z"/>
    <path fill="none" d="M150 232c0 34-48 36-54 8M150 232c0 34 48 36 54 8M60 216-8 202M60 236l-68 12M240 216l68-14M240 236l68 12"/>`,
  ),
  alarm: picture(
    'Un réveil qui affiche midi moins dix, à côté d’un lit',
    `
    <path fill="${GREEN}" stroke="none" d="M0 0h300v300H0z"/>
    <path fill="#fff" d="M178 18h104v96H178z"/><path fill="${YELLOW}" d="M282 60a34 34 0 1 1-34-42h34z"/>
    <path fill="none" d="M230 18v96M178 66h104"/>
    <path fill="${ORANGE}" d="M-5 224h310v86H-5z"/>
    <path fill="none" d="m62 212-18 24M154 212l18 24"/>
    <path fill="${PINK}" d="M30 96a34 34 0 0 1 52-34zM186 96a34 34 0 0 0-52-34z"/>
    <circle cx="108" cy="146" r="80" fill="${PINK}"/><circle cx="108" cy="146" r="60" fill="#fff"/>
    <path fill="none" d="M108 94v8M108 190v8M56 146h8M152 146h8"/>
    <path fill="none" stroke-width="9" d="m108 146-6-34M108 146 72 120"/>
    <circle cx="108" cy="146" r="6" fill="${INK}"/>
    <path fill="${BLUE}" d="M206 224c0-34 24-48 52-48h47v48z"/>`,
  ),
  beach: picture(
    'Deux pieds au bord de la mer et un crabe',
    `
    <path fill="${BLUE}" stroke="none" d="M0 0h300v300H0z"/>
    <circle cx="232" cy="58" r="32" fill="${YELLOW}"/>
    <path fill="none" stroke="${YELLOW}" stroke-width="7" d="M232 8V-4M182 58h-12M282 58h12M196 22l-8-8M268 22l8-8"/>
    <path fill="#3d8fe0" d="M-5 110h310v80H-5z"/>
    <path fill="none" stroke="#fff" d="M20 138h44M126 130h36M214 142h52M80 160h34"/>
    <path fill="#ffe7a3" d="M-5 182c40-18 68 12 106 0s70-14 104 0 64 4 100-6v134H-5z"/>
    <path fill="#e9935f" d="M58 310c-14-48-26-84-14-104 8-14 22-8 28 0 8-10 20-6 22 4 10-4 18 2 18 12 10 0 14 10 10 20l-10 68zM242 310c14-48 26-84 14-104-8-14-22-8-28 0-8-10-20-6-22 4-10-4-18 2-18 12-10 0-14 10-10 20l10 68z"/>
    <path fill="${PINK}" d="M124 214a26 20 0 0 1 52 0z"/>
    <path fill="none" d="M136 194v-10M164 194v-10M124 208l-12-10M176 208l12-10"/>
    <circle cx="136" cy="180" r="5" fill="#fff"/><circle cx="164" cy="180" r="5" fill="#fff"/>`,
  ),
};

for (const slot of document.querySelectorAll('[data-picture]')) slot.innerHTML = PICTURES[slot.dataset.picture];

/* ---------- Playable round ---------- */

const PLAYERS = [
  { name: 'Léa', hint: 'cuisine au lance-flammes', monster: 4, picture: 'pasta' },
  { name: 'Tom', hint: 'vit chez son chat', monster: 13, picture: 'cat' },
  { name: 'Inès', hint: '« j’arrive dans 5 min »', monster: 6, picture: 'alarm' },
  { name: 'Malik', hint: 'en vacances, lui', monster: 11, picture: 'beach' },
];
const RIGHT = ['Dans le mille\u00a0!', 'Quel flair\u00a0!', 'T’as l’œil\u00a0!', 'Démasqué\u00a0!'];
const WRONG = ['Raté\u00a0!', 'Même pas proche…', 'Aïe aïe aïe', 'Bien tenté\u00a0!'];
const SECONDS = 12;

const tiles = $('#tiles');
const photo = $('#photo');
const bar = $('#timer i');
const clock = $('#timer span');
const says = $('#says');
const next = $('#next');
let order = [];
let round = -1;
let score = 0;
let deadline = 0;
let playing = false;

for (const player of PLAYERS) {
  const tile = document.createElement('button');
  tile.type = 'button';
  tile.className = 'tile';
  tile.disabled = true;
  tile.innerHTML = `<canvas data-monster="${player.monster}" aria-hidden="true"></canvas><span><b>${player.name}</b><small>${player.hint}</small></span>`;
  tile.addEventListener('click', () => answer(player));
  tiles.append(tile);
}

function shuffle(list) {
  const result = [...list];
  for (let i = result.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [result[i], result[j]] = [result[j], result[i]];
  }
  return result;
}

function showTime(left) {
  const part = left / (SECONDS * 1000);
  bar.style.transform = `scaleX(${part})`;
  bar.style.background = part > 0.5 ? GREEN : part > 0.25 ? YELLOW : ORANGE;
  clock.textContent = `${Math.ceil(left / 1000)} s`;
}

function tick() {
  if (!playing) return;
  const left = Math.max(0, deadline - performance.now());
  showTime(left);
  if (left) requestAnimationFrame(tick);
  else answer(null);
}

function startRound() {
  round++;
  if (round === 0 || round >= PLAYERS.length) {
    order = shuffle(PLAYERS);
    round = 0;
    score = 0;
  }
  photo.innerHTML = PICTURES[order[round].picture];
  for (const tile of tiles.children) {
    tile.disabled = false;
    tile.className = 'tile';
  }
  says.textContent = `Manche ${round + 1} sur ${PLAYERS.length}. Touche le coupable.`;
  next.hidden = true;
  tiles.firstElementChild.focus({ preventScroll: true });
  deadline = performance.now() + SECONDS * 1000;
  playing = true;
  tick();
}

function answer(choice) {
  if (!playing) return;
  playing = false;
  const owner = order[round];
  const spent = 1 - Math.max(0, deadline - performance.now()) / (SECONDS * 1000);
  const right = choice === owner;
  const points = right ? Math.max(1, Math.round((1 - spent) * 100)) : 0;
  score += points;
  PLAYERS.forEach((player, i) => {
    tiles.children[i].disabled = true;
    if (player === owner) tiles.children[i].classList.add('right');
    else if (player === choice) tiles.children[i].classList.add('wrong');
  });
  const pick = (list) => list[Math.floor(Math.random() * list.length)];
  const verdict = right
    ? `${pick(RIGHT)} +${points}\u00a0points.`
    : choice
      ? `${pick(WRONG)} C’était ${owner.name}.`
      : `Trop tard\u00a0! C’était ${owner.name}.`;
  const finished = round === PLAYERS.length - 1;
  says.textContent = finished ? `${verdict} Total\u00a0: ${score} sur 400.` : `${verdict} Score\u00a0: ${score}.`;
  next.textContent = finished ? 'Rejouer' : 'Manche suivante';
  next.hidden = false;
  next.focus({ preventScroll: true });
  if (right) confetti();
}

next.addEventListener('click', startRound);

/* ---------- Confetti ---------- */

function confetti() {
  if (calm.matches) return;
  $('.confetti')?.remove();
  const canvas = document.createElement('canvas');
  canvas.className = 'confetti';
  canvas.setAttribute('aria-hidden', 'true');
  document.body.append(canvas);
  const pieces = Array.from({ length: 90 }, (_, i) => ({
    x: Math.random(),
    y: -0.05 - Math.random() * 0.35,
    vx: Math.random() * 0.16 - 0.08,
    vy: 0.55 + Math.random() * 0.45,
    size: 7 + Math.random() * 7,
    spin: Math.random() * 10 - 5,
    color: COLORS[i % 6],
  }));
  const start = performance.now();
  const step = (now) => {
    const t = (now - start) / 1000;
    if (t > 2.6 || !canvas.isConnected) return canvas.remove();
    const { ctx, width, height } = prepare(canvas);
    for (const p of pieces) {
      ctx.save();
      ctx.translate((p.x + p.vx * t) * width, (p.y + p.vy * t) * height);
      ctx.rotate(p.spin * t);
      ctx.fillStyle = p.color;
      ctx.strokeStyle = INK;
      ctx.lineWidth = 1.5;
      ctx.fillRect(-p.size / 2, -p.size / 3, p.size, p.size / 1.5);
      ctx.strokeRect(-p.size / 2, -p.size / 3, p.size, p.size / 1.5);
      ctx.restore();
    }
    requestAnimationFrame(step);
  };
  requestAnimationFrame(step);
}

/* ---------- Copy of the fingerprint, sizes ---------- */

$('#copy').addEventListener('click', async (event) => {
  const button = event.currentTarget;
  try {
    await navigator.clipboard.writeText($('#hash').textContent.trim());
    button.textContent = 'Empreinte copiée';
  } catch {
    getSelection().selectAllChildren($('#hash'));
    button.textContent = 'Empreinte sélectionnée';
  }
});

drawMonsters();
let resizing = 0;
addEventListener('resize', () => {
  clearTimeout(resizing);
  resizing = setTimeout(() => {
    drawMonsters();
    refreshWheel();
  }, 120);
});
