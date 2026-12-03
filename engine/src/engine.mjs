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

export function createEngine({
  createBot, createBedrockBot, emit = () => {}, stopTimeoutMs = 3000,
  reconnectInitialDelayMs = 1000, reconnectMaxDelayMs = 30000,
  scheduleTimeout = setTimeout, cancelTimeout = clearTimeout
} = {}) {
  if (typeof createBot !== 'function') throw new TypeError('createBot precisa ser uma função.');
  if (createBedrockBot !== undefined && typeof createBedrockBot !== 'function') throw new TypeError('createBedrockBot precisa ser uma função.');
  if (!Number.isFinite(stopTimeoutMs) || stopTimeoutMs < 0) throw new TypeError('stopTimeoutMs precisa ser um número finito não negativo.');
  if (!Number.isFinite(reconnectInitialDelayMs) || reconnectInitialDelayMs < 0 || !Number.isFinite(reconnectMaxDelayMs) || reconnectMaxDelayMs < reconnectInitialDelayMs) {
    throw new TypeError('Os intervalos de reconexão precisam ser finitos e não negativos, com máximo >= inicial.');
  }
  if (typeof scheduleTimeout !== 'function' || typeof cancelTimeout !== 'function') throw new TypeError('Agendadores de timer inválidos.');
  const bots = new Map();
  let shuttingDown = false;
  let shutdownPromise;

  function event(bot, event, extra = {}) {
    emit({ type: 'event', botId: bot.id, event, state: bot.state, ...extra });
  }

  function setState(bot, state, eventName, extra = {}) {
    bot.state = state;
    event(bot, eventName, extra);
  }

  function isCurrent(bot, client, generation) {
    return bot.client === client && bot.generation === generation;
  }

  function scheduleReconnect(bot, generation) {
    if (!bot.reconnectEnabled || shuttingDown || bot.state === 'stopping' || bot.state === 'stopped' || bot.retryTimer || !isCurrent(bot, bot.client, generation)) return;
    // A retry may only replace a client after that exact client emitted a real end.
    if (bot.client && bot.endGeneration !== generation) return;
    const delay = Math.min(reconnectInitialDelayMs * (2 ** Math.min(bot.retryCount, 30)), reconnectMaxDelayMs);
    bot.retryCount += 1;
    bot.retryTimer = scheduleTimeout(() => {
      bot.retryTimer = null;
      if (!bot.reconnectEnabled || shuttingDown || bots.get(bot.id) !== bot || ['stopping', 'stopped'].includes(bot.state)) return;
      if (!isCurrent(bot, bot.client, generation) || (bot.client && bot.endGeneration !== generation)) return;
      // The old client is detached only after its real end event.
      bot.client = null;
      setState(bot, 'connecting', 'reconnecting', { attempt: bot.retryCount });
      try { createClient(bot); }
      catch {
        bot.lastError = 'START_FAILED';
        setState(bot, 'error', 'error', { code: 'START_FAILED', message: 'Não foi possível reconectar; uma nova tentativa será feita.' });
        scheduleReconnect(bot, bot.generation);
      }
    }, delay);
    bot.retryTimer?.unref?.();
  }

  function requestClientClose(bot, client, generation, reason) {
    if (!isCurrent(bot, client, generation)) return false;
    if (bot.closeRequestedGeneration === generation) return true;
    bot.closeRequestedGeneration = generation;
    try {
      if (typeof client.quit === 'function') client.quit(reason);
      else if (typeof client.end === 'function') client.end();
      else {
        bot.closeRequestedGeneration = null;
        return false;
      }
      return true;
    } catch {
      bot.closeRequestedGeneration = null;
      return false;
    }
  }

  function attach(bot, client) {
    const generation = ++bot.generation;
    bot.client = client;
    bot.terminalGeneration = null;
    bot.endGeneration = null;
    bot.closeRequestedGeneration = null;
    const current = () => isCurrent(bot, client, generation);
    const live = () => current() && bot.terminalGeneration !== generation;
    client.on('connect', () => {
      if (live() && bot.state === 'connecting') {
        bot.lastError = null;
        setState(bot, 'connected', 'connected');
      }
    });
    client.on('login', () => {
      if (live() && bot.state === 'connecting') {
        bot.lastError = null;
        setState(bot, 'connected', 'logged_in');
      }
    });
    client.on('spawn', () => {
      if (live() && ['connecting', 'connected', 'spawned'].includes(bot.state)) {
        bot.lastError = null;
        bot.retryCount = 0;
        setState(bot, 'spawned', 'spawned');
      }
    });
    client.on('health', () => {
      if (live() && bot.state === 'spawned') event(bot, 'health', {
        health: Number.isFinite(client.health) ? client.health : null,
        food: Number.isFinite(client.food) ? client.food : null
      });
    });
    client.on('kicked', () => {
      if (!live() || !['connecting', 'connected', 'spawned'].includes(bot.state)) return;
      bot.terminalGeneration = generation;
      setState(bot, 'disconnected', 'kicked');
      if (bot.reconnectEnabled) requestClientClose(bot, client, generation, 'Connection kicked');
    });
    client.on('end', () => {
      if (!current() || bot.endGeneration === generation) return;
      bot.endGeneration = generation;
      if (!['stopping', 'stopped'].includes(bot.state)) {
        bot.terminalGeneration = generation;
        setState(bot, 'disconnected', 'disconnected');
        scheduleReconnect(bot, generation);
      }
    });
    client.on('error', () => {
      // Never expose arbitrary protocol/dependency error text: it may contain credentials.
      if (!live() || !['connecting', 'connected', 'spawned'].includes(bot.state)) return;
      bot.terminalGeneration = generation;
      bot.lastError = 'BOT_ERROR';
      setState(bot, 'error', 'error', { code: 'BOT_ERROR', message: 'O bot encontrou um erro de conexão.' });
      if (bot.reconnectEnabled) requestClientClose(bot, client, generation, 'Connection error');
    });
  }

  function createClient(bot) {
    const client = bot.factory(bot.clientOptions);
    if (!client || typeof client.on !== 'function') throw new TypeError('Adaptador de bot inválido.');
    attach(bot, client);
  }

  function stopBot(bot, reason) {
    const hasPendingReconnect = Boolean(bot.retryTimer);
    const hasUnendedClient = Boolean(bot.client && bot.endGeneration !== bot.generation);
    if (!ACTIVE_STATES.has(bot.state) && !hasPendingReconnect && !hasUnendedClient) {
      return Promise.resolve({ botId: bot.id, state: bot.state, stopped: false });
    }
    if (bot.stopPromise) return bot.stopPromise;

    bot.reconnectEnabled = false;
    if (bot.retryTimer) {
      cancelTimeout(bot.retryTimer);
      bot.retryTimer = null;
    }
    if (!ACTIVE_STATES.has(bot.state)) {
      if (bot.client) requestClientClose(bot, bot.client, bot.generation, reason);
      setState(bot, 'stopped', 'stopped');
      return Promise.resolve({ botId: bot.id, state: bot.state, stopped: true, ...(bot.lastError ? { lastError: bot.lastError } : {}) });
    }

    bot.state = 'stopping';
    let finish;
    const ended = new Promise(resolve => { finish = resolve; });
    let timer;
    const finishOnce = () => {
      if (timer) cancelTimeout(timer);
      finish();
    };
    bot.stopPromise = ended.then(() => {
      setState(bot, 'stopped', 'stopped');
      return { botId: bot.id, state: bot.state, stopped: true, ...(bot.lastError ? { lastError: bot.lastError } : {}) };
    });

    if (!bot.client) finishOnce();
    else {
      timer = scheduleTimeout(finishOnce, stopTimeoutMs);
      timer.unref?.();
      try { bot.client.once?.('end', finishOnce); }
      catch {
        cancelTimeout(timer);
        bot.lastError = 'STOP_FAILED';
        finishOnce();
      }
    }

    event(bot, 'stopping');
    if (bot.client && !requestClientClose(bot, bot.client, bot.generation, reason)) bot.lastError = 'STOP_FAILED';
    return bot.stopPromise;
  }

  async function handle(request) {
    if (!request || typeof request !== 'object' || Array.isArray(request)) fail('INVALID_REQUEST', 'Cada linha deve conter um objeto JSON.');
    if (hasReservedKey(request)) fail('CREDENTIALS_FORBIDDEN', 'Não envie senhas, tokens ou segredos; use o fluxo seguro da Microsoft.');
    const command = request.command;

    if (command === 'start') {
      if (shuttingDown) fail('SHUTTING_DOWN', 'O engine está encerrando.');
      const id = validateBotId(request.botId);
      const options = validateStart(request);
      // JSONL start accepts reconnect:true to retry forever with capped exponential backoff; omitted/false stays off.
      if (request.reconnect !== undefined && typeof request.reconnect !== 'boolean') fail('INVALID_ARGUMENT', 'reconnect deve ser um booleano.');
      const botFactory = options.edition === 'java' ? createBot : createBedrockBot;
      if (!botFactory) fail('BEDROCK_UNAVAILABLE', 'Bedrock indisponível: configure um adaptador Bedboo externo por MINE_BOT_BEDBOO_MODULE.');
      const previous = bots.get(id);
      if (previous && (ACTIVE_STATES.has(previous.state) || previous.retryTimer)) fail('DUPLICATE_BOT', `Já existe um bot ativo ou aguardando reconexão com botId ${id}.`);
      const bot = {
        id, edition: options.edition, state: 'connecting', client: null, lastError: null,
        factory: botFactory, clientOptions: null, generation: 0, terminalGeneration: null, endGeneration: null, closeRequestedGeneration: null,
        reconnectEnabled: request.reconnect === true, retryCount: 0, retryTimer: null, stopPromise: null
      };
      bots.set(id, bot);
      event(bot, 'starting', { edition: options.edition, ...(bot.reconnectEnabled ? { reconnect: true } : {}) });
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
      bot.clientOptions = {
        host: options.host, port: options.port,
        ...(options.edition === 'java' && options.version !== undefined ? { version: options.version } : {}),
        username: options.auth.username, auth: options.auth.auth,
        ...(msaCallback ? { onMsaCode: msaCallback } : {})
      };
      try { createClient(bot); }
      catch {
        bot.lastError = 'START_FAILED';
        setState(bot, 'error', 'error', { code: 'START_FAILED', message: 'Não foi possível iniciar o bot; confira os parâmetros e a disponibilidade do servidor.' });
        if (bot.reconnectEnabled) scheduleReconnect(bot, bot.generation);
        fail('START_FAILED', 'Não foi possível iniciar o bot.');
      }
      return { botId: id, state: bot.state, message: bot.reconnectEnabled ? 'Conexão iniciada; reconexão automática habilitada.' : 'Conexão iniciada por comando explícito.' };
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
      return stopBot(bot, 'Engine stop requested');
    }

    fail('UNKNOWN_COMMAND', 'Comando desconhecido. Use start, stop, status ou send_chat.');
  }

  function shutdown() {
    if (shutdownPromise) return shutdownPromise;
    shuttingDown = true;
    shutdownPromise = Promise.all([...bots.values()]
      .filter(bot => ACTIVE_STATES.has(bot.state) || bot.retryTimer)
      .map(bot => stopBot(bot, 'Engine shutdown')))
      .then(() => undefined);
    return shutdownPromise;
  }

  return { handle, shutdown, maxLineBytes: MAX_LINE };
}

export function errorPayload(error) {
  if (error instanceof EngineError) return { code: error.code, message: error.message };
  return { code: 'INTERNAL_ERROR', message: 'Falha interna; detalhes foram omitidos para proteger dados sensíveis.' };
}
