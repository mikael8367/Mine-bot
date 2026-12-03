import net from 'node:net';
import { createEngine, errorPayload } from './engine.mjs';
import { consumeJsonLines } from './jsonl-input.mjs';

const port = Number(process.argv[2]);
const token = process.argv[3];
if (!Number.isInteger(port) || port < 1 || port > 65535 || typeof token !== 'string' || !/^[A-Za-z0-9_-]{40,64}$/.test(token)) {
  process.exit(2);
}

// The Java host supplies a fresh loopback port and 256-bit one-run capability token.
// No bot command is accepted until the host authenticates this connection.
const socket = net.createConnection({ host: '127.0.0.1', port });
socket.setNoDelay(true);
let engine;
let exiting = false;
let stopReading = () => {};
const MAX_OUTPUT_LINE_BYTES = 64 * 1024;
const write = value => {
  if (socket.destroyed || !socket.writable) return;
  try {
    let payload = JSON.stringify(value);
    if (typeof payload !== 'string') return;
    if (Buffer.byteLength(payload, 'utf8') > MAX_OUTPUT_LINE_BYTES) {
      if (value?.type !== 'response') return;
      payload = JSON.stringify({
        type: 'response', id: value.id ?? null, ok: false,
        error: { code: 'OUTPUT_TOO_LARGE', message: 'Resposta excede o limite de 64 KiB.' }
      });
    }
    socket.write(`${payload}\n`);
  } catch { /* host is already gone */ }
};
for (const method of ['log', 'info', 'debug', 'warn', 'error']) console[method] = () => {};

function finish(code = 0) {
  if (exiting) return;
  exiting = true;
  stopReading();
  Promise.resolve().then(() => engine?.shutdown()).catch(() => {}).finally(() => {
    try { socket.end(); } catch { /* best effort */ }
    const timer = setTimeout(() => process.exit(code), 5000);
    timer.unref?.();
    socket.once('close', () => process.exit(code));
  });
}

socket.once('connect', async () => {
  try {
    socket.write(`${JSON.stringify({ type: 'hello', token })}\n`);
    // The Java side replies only after checking the exact token.
    const chunks = [];
    const handshake = await new Promise((resolve, reject) => {
      let size = 0;
      const onData = chunk => {
        size += chunk.length;
        if (size > 1024) { cleanup(); reject(new Error('handshake')); return; }
        chunks.push(chunk);
        const joined = Buffer.concat(chunks);
        const newline = joined.indexOf(0x0a);
        if (newline !== -1) {
          cleanup();
          resolve(joined.subarray(0, newline).toString('utf8'));
          if (newline + 1 < joined.length) socket.unshift(joined.subarray(newline + 1));
        }
      };
      const onClose = () => { cleanup(); reject(new Error('handshake')); };
      const cleanup = () => { socket.removeListener('data', onData); socket.removeListener('close', onClose); };
      socket.on('data', onData);
      socket.once('close', onClose);
    });
    if (handshake !== '{"type":"hello_ack"}') throw new Error('handshake');

    const enqueue = value => write(value);
    try {
      const { createBot } = await import('mineflayer');
      engine = createEngine({ createBot, emit: enqueue });
    } catch {
      write({ type: 'fatal', code: 'ENGINE_FAILURE', message: 'Não foi possível iniciar o motor de bots.' });
      finish(1);
      return;
    }

    let queue = Promise.resolve();
    const enqueueLine = line => {
      queue = queue.then(async () => {
        let request;
        try { request = JSON.parse(line); } catch {
          write({ type: 'response', id: null, ok: false, error: { code: 'INVALID_JSON', message: 'Linha não contém JSON válido.' } });
          return;
        }
        const id = typeof request?.id === 'string' && request.id.length <= 128
          ? request.id : (Number.isSafeInteger(request?.id) ? request.id : null);
        try {
          const result = await engine.handle(request);
          write({ type: 'response', id, ok: true, result });
        } catch (error) {
          write({ type: 'response', id, ok: false, error: errorPayload(error) });
        }
      }).catch(() => {
        write({ type: 'fatal', code: 'ENGINE_FAILURE', message: 'Falha interna no motor.' });
        finish(1);
      });
    };
    const enqueueOversized = () => {
      queue = queue.then(() => write({ type: 'response', id: null, ok: false,
        error: { code: 'LINE_TOO_LARGE', message: 'Linha excede o limite de 64 KiB.' } }));
    };

    stopReading = consumeJsonLines(socket, {
      maxLineBytes: engine.maxLineBytes,
      onLine: enqueueLine,
      onLineTooLarge: enqueueOversized,
      onEnd: () => { void queue.finally(() => finish(0)); }
    });
    write({ type: 'bridge', state: 'ready' });
    socket.on('error', () => finish(1));
  } catch {
    write({ type: 'fatal', code: 'BRIDGE_HANDSHAKE_FAILED', message: 'Falha ao autenticar o canal local.' });
    finish(1);
  }
});

socket.on('error', () => {
  if (!exiting) process.exitCode = 1;
  finish(1);
});
for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => finish(signal === 'SIGINT' ? 130 : 143));
