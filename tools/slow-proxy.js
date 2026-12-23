// HTTPS proxy limited to a given speed, to test slow connections: node slow-proxy.js 8899 1000 (kbit/s)
const http = require('http');
const net = require('net');
const fs = require('fs');
const port = +process.argv[2] || 8899;
const slowRate = (+process.argv[3] || 1000) * 125;
const flag = process.argv[4]; // optional: stays fast until this file exists
const next = { down: 0, up: 0 };
const total = { down: 0, up: 0 };
setInterval(() => console.log(`recu ${total.down} envoye ${total.up}`), 2000);

// All connections share the same line; the source is paused so that nothing piles up here.
function relay(from, to, way) {
  from.on('data', (chunk) => {
    from.pause();
    total[way] += chunk.length;
    const bytesPerSecond = flag && !fs.existsSync(flag) ? 12500000 : slowRate;
    const now = Date.now();
    next[way] = Math.max(now, next[way]) + (chunk.length / bytesPerSecond) * 1000;
    setTimeout(() => {
      if (!to.destroyed) to.write(chunk);
      from.resume();
    }, next[way] - now);
  });
  from.on('close', () => to.destroy());
  from.on('error', () => to.destroy());
}

const server = http.createServer((req, res) => res.writeHead(501).end());
server.on('connect', (req, client) => {
  const [host, targetPort] = req.url.split(':');
  const target = net.connect({ host, port: +targetPort || 443, highWaterMark: 8192 }, () => {
    client.write('HTTP/1.1 200 OK\r\n\r\n');
    relay(target, client, 'down');
    relay(client, target, 'up');
  });
  target.on('error', () => client.destroy());
});
server.listen(port, '127.0.0.1');
