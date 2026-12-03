import { isAbsolute } from 'node:path';
import { pathToFileURL } from 'node:url';
import { createEngine, errorPayload } from './engine.mjs';
import { consumeJsonLines } from './jsonl-input.mjs';

async function loadBedrockFactory() {
  const configuredModule = process.env.MINE_BOT_BEDBOO_MODULE;
  if (!configuredModule) return undefined;
  try {
    let moduleUrl;
    if (configuredModule.startsWith('file:')) {
      const url = new URL(configuredModule);
      if (url.protocol !== 'file:') return undefined;
      moduleUrl = url.href;
    } else if (isAbsolute(configuredModule)) {
      moduleUrl = pathToFileURL(configuredModule).href;
    } else {
      return undefined;
    }
    const bedbooModule = await import(moduleUrl);
    const factory = bedbooModule.createBot ?? bedbooModule.default?.createBot;
    return typeof factory === 'function' ? factory : undefined;
  } catch {
    // Optional external Bedboo remains unavailable; never print module paths or errors.
    return undefined;
  }
}

const write = value => {
  try { process.stdout.write(`${JSON.stringify(value)}\n`); } catch { process.exitCode = 1; }
};

// Third-party protocol/auth libraries may use console.* for diagnostics. Keep stdout
// exclusively for JSON Lines and avoid relaying potentially sensitive library output.
for (const method of ['log', 'info', 'debug', 'warn', 'error']) console[method] = () => {};

let engine;
let exiting = false;
async function fatal() {
  if (exiting) return;
  exiting = true;
  process.exitCode = 1;
  write({ type: 'fatal', code: 'ENGINE_FAILURE', message: 'Falha interna; engine encerrado por segurança.' });
  try { await engine?.shutdown(); } catch { /* best effort */ }
}

try {
  const { createBot } = await import('mineflayer');
  const createBedrockBot = await loadBedrockFactory();
  engine = createEngine({ createBot, createBedrockBot, emit: write });
} catch {
  write({ type: 'fatal', code: 'DEPENDENCY_UNAVAILABLE', message: 'Mineflayer indisponível. Instale as dependências do engine antes de iniciar.' });
  process.exitCode = 1;
  process.exit();
}

process.on('uncaughtException', () => { void fatal(); });
process.on('unhandledRejection', () => { void fatal(); });

let queue = Promise.resolve();
function enqueueLine(line) {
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
  }).catch(() => { void fatal(); });
}

function enqueueOversizedLine() {
  queue = queue.then(() => {
    write({ type: 'response', id: null, ok: false, error: { code: 'LINE_TOO_LARGE', message: 'Linha excede o limite de 64 KiB.' } });
  }).catch(() => { void fatal(); });
}

const stopReading = consumeJsonLines(process.stdin, {
  maxLineBytes: engine.maxLineBytes,
  onLine: enqueueLine,
  onLineTooLarge: enqueueOversizedLine,
  onEnd: () => {
    queue.finally(async () => {
      await engine.shutdown();
      if (process.exitCode === undefined) process.exitCode = 0;
    });
  }
});

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => {
    if (exiting) return;
    exiting = true;
    process.exitCode = signal === 'SIGINT' ? 130 : 143;
    stopReading();
    process.stdin.pause();
    void engine.shutdown().finally(() => process.exit());
  });
}
