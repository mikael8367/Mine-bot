const MAX_LINE = 64 * 1024;
const RESERVED_KEYS = /password|passwd|token|secret|credential/i;
const ACTIVE_STATES = new Set(['connecting', 'connected', 'spawned', 'stopping']);

export class EngineError extends Error {
  constructor(code, message) {
    super(message);
    this.name = 'EngineError';
    this.code = code;
  }
}

function fail(code, message) {
  throw new EngineError(code, message);
}

function hasReservedKey(value, depth = 0) {
  if (!value || typeof value !== 'object' || depth > 8) return false;
  for (const [key, child] of Object.entries(value)) {
    if (RESERVED_KEYS.test(key) || hasReservedKey(child, depth + 1)) return true;
  }
  return false;
}

function text(value, field, maxLength) {
  if (typeof value !== 'string' || value.length < 1 || value.length > maxLength || /[\u0000-\u001f\u007f]/.test(value)) {
    fail('INVALID_ARGUMENT', `Campo ${field} inválido.`);
  }
  return value;
}

function validateBotId(value) {
  const id = text(value, 'botId', 64);
  if (!/^[A-Za-z0-9][A-Za-z0-9_.-]*$/.test(id)) fail('INVALID_ARGUMENT', 'botId deve usar letras, números, ponto, hífen ou sublinhado.');
  return id;
}

function validateStart(request) {
  const edition = request.edition;
  if (edition !== 'java' && edition !== 'bedrock') fail('INVALID_ARGUMENT', 'edition deve ser "java" ou "bedrock".');
  const host = text(request.host, 'host', 253);
  if (/\s/.test(host)) fail('INVALID_ARGUMENT', 'host inválido.');
  const port = request.port === undefined ? (edition === 'bedrock' ? 19132 : 25565) : request.port;
  if (!Number.isInteger(port) || port < 1 || port > 65535) fail('INVALID_ARGUMENT', 'port deve ser um inteiro entre 1 e 65535.');

  if (edition === 'bedrock') {
    if (request.version !== undefined) fail('INVALID_ARGUMENT', 'Não informe version para Bedrock; a versão do protocolo fica a cargo do Bedboo configurado.');
    const authType = request.auth === undefined ? 'offline' : request.auth;
    if (authType !== 'offline' && authType !== 'microsoft') fail('INVALID_ARGUMENT', 'Para Bedrock, auth deve ser "offline" ou "microsoft" conforme o Bedboo.');
    const username = text(request.username, 'username', authType === 'offline' ? 16 : 254);
    return { edition, host, port, auth: { username, auth: authType } };
  }

  let version;
  if (request.version !== undefined) version = text(request.version, 'version', 32);
  if (!request.auth || typeof request.auth !== 'object' || Array.isArray(request.auth)) fail('INVALID_ARGUMENT', 'auth deve indicar offline ou microsoft.');
  const authType = request.auth.type;
  let auth;
  if (authType === 'offline') {
    const username = text(request.auth.username, 'auth.username', 16);
    if (!/^[A-Za-z0-9_]{1,16}$/.test(username)) fail('INVALID_ARGUMENT', 'Nome offline deve ter 1–16 caracteres: letras, números ou _.');
    auth = { username, auth: 'offline' };
  } else if (authType === 'microsoft') {
    const username = text(request.auth.username, 'auth.username', 254);
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(username)) fail('INVALID_ARGUMENT', 'Para Microsoft, auth.username deve ser o e-mail da conta.');
    auth = { username, auth: 'microsoft' };
  } else {
    fail('INVALID_ARGUMENT', 'auth.type deve ser "offline" ou "microsoft".');
  }
  return { edition, host, port, version, auth };
}

function safeCode(value) {
  return typeof value === 'string' && /^[A-Z0-9-]{3,24}$/i.test(value) ? value : undefined;
}

export function createEngine({ createBot, createBedrockBot, emit = () => {}, stopTimeoutMs = 3000 } = {}) {
  if (typeof createBot !== 'function') throw new TypeError('createBot precisa ser uma função.');
  if (createBedrockBot !== undefined && typeof createBedrockBot !== 'function') throw new TypeError('createBedrockBot precisa ser uma função.');
  const bots = new Map();
  let shuttingDown = false;

  function event(bot, event, extra = {}) {
    emit({ type: 'event', botId: bot.id, event, state: bot.state, ...extra });
  }

  function setState(bot, state, eventName, extra = {}) {
    bot.state = state;
    event(bot, eventName, extra);
  }

  function attach(bot, client) {
    bot.client = client;
    client.on('connect', () => {
      if (bot.state === 'connecting') setState(bot, 'connected', 'connected');
    });
    client.on('login', () => {
      if (bot.state === 'connecting') setState(bot, 'connected', 'logged_in');
    });
    client.on('spawn', () => {
      if (['connecting', 'connected', 'spawned'].includes(bot.state)) setState(bot, 'spawned', 'spawned');
    });
    client.on('health', () => {
      if (bot.state === 'spawned') event(bot, 'health', {
        health: Number.isFinite(client.health) ? client.health : null,
        food: Number.isFinite(client.food) ? client.food : null
      });
    });
    client.on('kicked', () => {
      if (['connecting', 'connected', 'spawned'].includes(bot.state)) setState(bot, 'disconnected', 'kicked');
    });
    client.on('end', () => {
      if (bot.state !== 'stopped') setState(bot, 'disconnected', 'disconnected');
    });
    client.on('error', () => {
      // Never expose arbitrary protocol/dependency error text: it may contain credentials.
      if (['connecting', 'connected', 'spawned'].includes(bot.state)) {
        bot.lastError = 'BOT_ERROR';
        setState(bot, 'error', 'error', { code: 'BOT_ERROR', message: 'O bot encontrou um erro de conexão.' });
      }
    });
  }

  async function handle(request) {
    if (!request || typeof request !== 'object' || Array.isArray(request)) fail('INVALID_REQUEST', 'Cada linha deve conter um objeto JSON.');
    if (hasReservedKey(request)) fail('CREDENTIALS_FORBIDDEN', 'Não envie senhas, tokens ou segredos; use o fluxo seguro da Microsoft.');
    const command = request.command;

    if (command === 'start') {
      if (shuttingDown) fail('SHUTTING_DOWN', 'O engine está encerrando.');
      const id = validateBotId(request.botId);
      const options = validateStart(request);
      const botFactory = options.edition === 'java' ? createBot : createBedrockBot;
      if (!botFactory) fail('BEDROCK_UNAVAILABLE', 'Bedrock indisponível: configure um adaptador Bedboo externo por MINE_BOT_BEDBOO_MODULE.');
      const previous = bots.get(id);
      if (previous && ACTIVE_STATES.has(previous.state)) fail('DUPLICATE_BOT', `Já existe um bot ativo com botId ${id}.`);
      const bot = { id, edition: options.edition, state: 'connecting', client: null, lastError: null };
      bots.set(id, bot);
      event(bot, 'starting', { edition: options.edition });
      try {
        const msaCallback = options.auth.auth === 'microsoft' ? (info = {}) => {
          const code = safeCode(info.user_code);
          const url = typeof info.verification_uri === 'string' && /^https:\/\/(?:www\.)?microsoft\.com\//i.test(info.verification_uri)
            ? info.verification_uri.slice(0, 200) : 'https://www.microsoft.com/link';
          event(bot, 'authentication_required', {
            method: 'microsoft', url,
            ...(code ? { userCode: code } : {}),
            instructions: 'Conclua a autenticação Microsoft no endereço indicado. O engine não recebe nem registra sua senha.'
          });
        } : undefined;
        const clientOptions = {
          host: options.host, port: options.port,
          ...(options.edition === 'java' && options.version !== undefined ? { version: options.version } : {}),
          username: options.auth.username, auth: options.auth.auth,
          ...(msaCallback ? { onMsaCode: msaCallback } : {})
        };
        const client = botFactory(clientOptions);
        attach(bot, client);
      } catch {
        bot.lastError = 'START_FAILED';
        setState(bot, 'error', 'error', { code: 'START_FAILED', message: 'Não foi possível iniciar o bot; confira os parâmetros e a disponibilidade do servidor.' });
        fail('START_FAILED', 'Não foi possível iniciar o bot.');
      }
      return { botId: id, state: bot.state, message: 'Conexão iniciada por comando explícito.' };
    }

    if (command === 'status') {
      if (request.botId === undefined) return { bots: [...bots.values()].map(({ id, state, lastError }) => ({ botId: id, state, ...(lastError ? { lastError } : {}) })) };
      const id = validateBotId(request.botId);
      const bot = bots.get(id);
      if (!bot) fail('BOT_NOT_FOUND', `Bot ${id} não encontrado.`);
      return { botId: id, state: bot.state, ...(bot.lastError ? { lastError: bot.lastError } : {}) };
    }

    if (command === 'send_chat') {
      const id = validateBotId(request.botId);
      const bot = bots.get(id);
      if (!bot) fail('BOT_NOT_FOUND', `Bot ${id} não encontrado.`);
      if (bot.state !== 'spawned' || !bot.client) fail('BOT_NOT_READY', 'O bot precisa estar conectado e no mundo para enviar chat.');
      const message = text(request.message, 'message', 256);
      if (message.startsWith('/')) fail('CHAT_COMMANDS_DISABLED', 'Comandos de servidor não são aceitos; envie apenas texto de chat.');
      bot.client.chat(message);
      return { botId: id, sent: true };
    }

    if (command === 'stop') {
      const id = validateBotId(request.botId);
      const bot = bots.get(id);
      if (!bot) fail('BOT_NOT_FOUND', `Bot ${id} não encontrado.`);
      if (!ACTIVE_STATES.has(bot.state)) return { botId: id, state: bot.state, stopped: false };
      bot.state = 'stopping';
      event(bot, 'stopping');
      try {
        if (typeof bot.client?.quit === 'function') bot.client.quit('Engine stop requested');
        else if (typeof bot.client?.end === 'function') bot.client.end();
      } catch {
        bot.lastError = 'STOP_FAILED';
      }
      await new Promise(resolve => {
        if (!bot.client || bot.state === 'disconnected') return resolve();
        const timer = setTimeout(resolve, stopTimeoutMs);
        timer.unref?.();
        bot.client.once?.('end', () => { clearTimeout(timer); resolve(); });
      });
      setState(bot, 'stopped', 'stopped');
      return { botId: id, state: bot.state, stopped: true, ...(bot.lastError ? { lastError: bot.lastError } : {}) };
    }

    fail('UNKNOWN_COMMAND', 'Comando desconhecido. Use start, stop, status ou send_chat.');
  }

  async function shutdown() {
    if (shuttingDown) return;
    shuttingDown = true;
    await Promise.all([...bots.values()].filter(bot => ACTIVE_STATES.has(bot.state)).map(async bot => {
      bot.state = 'stopping';
      event(bot, 'stopping');
      try { bot.client?.quit?.('Engine shutdown'); } catch { /* best-effort teardown */ }
      await new Promise(resolve => {
        if (!bot.client || bot.state === 'disconnected') return resolve();
        const timer = setTimeout(resolve, stopTimeoutMs);
        timer.unref?.();
        bot.client.once?.('end', () => { clearTimeout(timer); resolve(); });
      });
      setState(bot, 'stopped', 'stopped');
    }));
  }

  return { handle, shutdown, maxLineBytes: MAX_LINE };
}

export function errorPayload(error) {
  if (error instanceof EngineError) return { code: error.code, message: error.message };
  return { code: 'INTERNAL_ERROR', message: 'Falha interna; detalhes foram omitidos para proteger dados sensíveis.' };
}
