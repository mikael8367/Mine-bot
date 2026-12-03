import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { createEngine } from '../src/engine.mjs';

function harness() {
  const clients = [];
  const output = [];
  const engine = createEngine({
    emit: value => output.push(value),
    createBot: options => {
      const client = new EventEmitter();
      client.options = options;
      client.chatLog = [];
      client.chat = message => client.chatLog.push(message);
      client.quit = () => client.emit('end');
      clients.push(client);
      return client;
    }
  });
  return { engine, clients, output };
}
const offline = { type: 'offline', username: 'Mikael_Test' };
const start = (botId = 'alpha', extra = {}) => ({ command: 'start', botId, edition: 'java', host: 'localhost', auth: offline, ...extra });

test('starts Java bot explicitly with validated options and emits lifecycle updates', async () => {
  const { engine, clients, output } = harness();
  const result = await engine.handle(start());
  assert.equal(result.state, 'connecting');
  assert.equal(clients.length, 1);
  assert.equal(clients[0].options.auth, 'offline');
  assert.equal(clients[0].options.username, 'Mikael_Test');
  clients[0].emit('connect');
  clients[0].emit('spawn');
  assert.equal((await engine.handle({ command: 'status', botId: 'alpha' })).state, 'spawned');
  assert.deepEqual(output.map(item => item.event), ['starting', 'connected', 'spawned']);
});

test('reports Bedrock unavailable without an injected Bedboo adapter', async () => {
  const { engine, clients } = harness();
  await assert.rejects(engine.handle({ command: 'start', botId: 'alpha', edition: 'bedrock', host: 'localhost', username: 'BedrockBot' }), { code: 'BEDROCK_UNAVAILABLE' });
  assert.equal(clients.length, 0);
  assert.deepEqual(await engine.handle({ command: 'status' }), { bots: [] });
});

test('starts Bedrock through injected adapter with official default port and common events', async () => {
  const clients = [];
  const output = [];
  const engine = createEngine({
    createBot: () => { throw new Error('Java factory must not run'); },
    createBedrockBot: options => {
      const client = new EventEmitter();
      client.options = options;
      client.health = 18;
      client.food = 17;
      clients.push(client);
      return client;
    },
    emit: value => output.push(value)
  });
  const result = await engine.handle({ command: 'start', botId: 'bedrock-1', edition: 'bedrock', host: 'bds.example', username: 'BedrockBot' });
  assert.equal(result.state, 'connecting');
  assert.deepEqual(clients[0].options, { host: 'bds.example', port: 19132, username: 'BedrockBot', auth: 'offline' });
  assert.deepEqual(output[0], { type: 'event', botId: 'bedrock-1', event: 'starting', state: 'connecting', edition: 'bedrock' });

  clients[0].emit('login');
  clients[0].emit('connect');
  clients[0].emit('spawn');
  clients[0].emit('health');
  clients[0].emit('kicked', 'untrusted-token=must-not-leak');
  clients[0].emit('end');
  assert.deepEqual(output.map(item => item.event), ['starting', 'logged_in', 'spawned', 'health', 'kicked', 'disconnected']);
  assert.equal(output.find(item => item.event === 'health').health, 18);
  assert.equal(JSON.stringify(output).includes('must-not-leak'), false);
  assert.equal((await engine.handle({ command: 'status', botId: 'bedrock-1' })).state, 'disconnected');
});

test('validates Bedrock usernames and refuses unverified version/auth options', async () => {
  const { engine, clients } = harness();
  const bedrock = { command: 'start', botId: 'bedrock', edition: 'bedrock', host: 'localhost', username: 'BedrockBot' };
  await assert.rejects(engine.handle({ ...bedrock, username: '12345678901234567' }), { code: 'INVALID_ARGUMENT' });
  await assert.rejects(engine.handle({ ...bedrock, username: 'bad\nname' }), { code: 'INVALID_ARGUMENT' });
  await assert.rejects(engine.handle({ ...bedrock, version: '1.21.1' }), { code: 'INVALID_ARGUMENT' });
  await assert.rejects(engine.handle({ ...bedrock, auth: 'mojang' }), { code: 'INVALID_ARGUMENT' });
  assert.equal(clients.length, 0);
});

test('passes only documented Bedrock Microsoft auth and redacts callbacks/errors', async () => {
  const output = [];
  let client;
  const engine = createEngine({
    createBot: () => { throw new Error('Java factory must not run'); },
    createBedrockBot: options => { client = new EventEmitter(); client.options = options; return client; },
    emit: value => output.push(value)
  });
  await engine.handle({ command: 'start', botId: 'bedrock-ms', edition: 'bedrock', host: 'bds.example', username: 'cache-key', auth: 'microsoft' });
  assert.equal(client.options.auth, 'microsoft');
  assert.equal(client.options.username, 'cache-key');
  assert.equal(typeof client.options.onMsaCode, 'function');
  client.options.onMsaCode({ user_code: 'ABCD-EFGH', verification_uri: 'https://www.microsoft.com/link' });
  client.emit('error', new Error('refreshToken=private-value'));
  assert.equal(JSON.stringify(output).includes('private-value'), false);
  assert.equal(JSON.stringify(output).includes('ABCD-EFGH'), true);
  assert.equal(output.find(item => item.event === 'error').message, 'O bot encontrou um erro de conexão.');
});

test('blocks credentials, invalid hosts, invalid ports and duplicate active IDs', async () => {
  const { engine, clients } = harness();
  await assert.rejects(engine.handle(start('alpha', { auth: { ...offline, password: 'must-not-leak' } })), { code: 'CREDENTIALS_FORBIDDEN' });
  await assert.rejects(engine.handle(start('alpha', { host: 'bad host' })), { code: 'INVALID_ARGUMENT' });
  await assert.rejects(engine.handle(start('alpha', { port: 65536 })), { code: 'INVALID_ARGUMENT' });
  await engine.handle(start());
  await assert.rejects(engine.handle(start()), { code: 'DUPLICATE_BOT' });
  assert.equal(clients.length, 1);
});

test('Microsoft auth passes only account identifier and provides safe device-code event', async () => {
  const { engine, clients, output } = harness();
  await engine.handle(start('ms', { auth: { type: 'microsoft', username: 'mikael@example.com' } }));
  const options = clients[0].options;
  assert.equal(options.auth, 'microsoft');
  assert.equal(options.username, 'mikael@example.com');
  assert.equal('password' in options, false);
  options.onMsaCode({ user_code: 'ABCD-EFGH', verification_uri: 'https://www.microsoft.com/link' });
  const event = output.find(item => item.event === 'authentication_required');
  assert.equal(event.userCode, 'ABCD-EFGH');
  assert.equal(event.url, 'https://www.microsoft.com/link');
  assert.equal(JSON.stringify(output).includes('password'), false);
});

test('chat is allowed only after spawn; slash commands and control characters are blocked', async () => {
  const { engine, clients } = harness();
  await engine.handle(start());
  await assert.rejects(engine.handle({ command: 'send_chat', botId: 'alpha', message: 'hello' }), { code: 'BOT_NOT_READY' });
  clients[0].emit('spawn');
  await engine.handle({ command: 'send_chat', botId: 'alpha', message: 'Olá mundo' });
  assert.deepEqual(clients[0].chatLog, ['Olá mundo']);
  await assert.rejects(engine.handle({ command: 'send_chat', botId: 'alpha', message: '/op Mikael' }), { code: 'CHAT_COMMANDS_DISABLED' });
  await assert.rejects(engine.handle({ command: 'send_chat', botId: 'alpha', message: 'linha\nextra' }), { code: 'INVALID_ARGUMENT' });
  assert.deepEqual(clients[0].chatLog, ['Olá mundo']);
});

test('stops bot, marks disconnect and permits explicit restart with same ID', async () => {
  const { engine, clients } = harness();
  await engine.handle(start());
  const stopped = await engine.handle({ command: 'stop', botId: 'alpha' });
  assert.equal(stopped.state, 'stopped');
  assert.equal(clients[0].listenerCount('end'), 1);
  assert.equal((await engine.handle({ command: 'status', botId: 'alpha' })).state, 'stopped');
  await engine.handle(start());
  assert.equal(clients.length, 2);
});

test('keeps multiple bot IDs separate and strips unsafe server error details', async () => {
  const { engine, clients, output } = harness();
  await engine.handle(start('one'));
  await engine.handle(start('two'));
  clients[0].emit('error', new Error('token=private-secret'));
  const states = await engine.handle({ command: 'status' });
  assert.deepEqual(states.bots.map(bot => bot.botId), ['one', 'two']);
  assert.equal(JSON.stringify(output).includes('private-secret'), false);
});

test('shutdown closes every active bot and ignores stale spawn events', async () => {
  const { engine, clients } = harness();
  await engine.handle(start('one'));
  await engine.handle(start('two'));
  await engine.shutdown();
  clients[0].emit('spawn');
  assert.equal((await engine.handle({ command: 'status', botId: 'one' })).state, 'stopped');
  assert.equal((await engine.handle({ command: 'status', botId: 'two' })).state, 'stopped');
  await assert.rejects(engine.handle(start('three')), { code: 'SHUTTING_DOWN' });
});

test('concurrent stop requests share one teardown and do not leak end listeners', async () => {
  const clients = [];
  const engine = createEngine({
    stopTimeoutMs: 1000,
    createBot: () => {
      const client = new EventEmitter();
      client.quitCalls = 0;
      client.quit = () => { client.quitCalls += 1; };
      clients.push(client);
      return client;
    }
  });
  await engine.handle(start());
  const stopping = { command: 'stop', botId: 'alpha' };
  const first = engine.handle(stopping);
  const second = engine.handle(stopping);
  assert.equal(clients[0].quitCalls, 1);
  assert.equal(clients[0].listenerCount('end'), 2);
  clients[0].emit('end');
  assert.deepEqual(await first, await second);
  assert.equal(clients[0].listenerCount('end'), 1);
  assert.equal((await engine.handle({ command: 'status', botId: 'alpha' })).state, 'stopped');
});

test('shutdown is idempotent and waits for an already-running stop', async () => {
  const clients = [];
  const engine = createEngine({
    stopTimeoutMs: 1000,
    createBot: () => {
      const client = new EventEmitter();
      client.quitCalls = 0;
      client.quit = () => { client.quitCalls += 1; };
      clients.push(client);
      return client;
    }
  });
  await engine.handle(start());
  const userStop = engine.handle({ command: 'stop', botId: 'alpha' });
  const shutdown = engine.shutdown();
  assert.equal(engine.shutdown(), shutdown);
  assert.equal(clients[0].quitCalls, 1);
  clients[0].emit('end');
  await Promise.all([userStop, shutdown]);
  assert.equal((await engine.handle({ command: 'status', botId: 'alpha' })).state, 'stopped');
  assert.equal(clients[0].listenerCount('end'), 1);
});

test('rejects invalid stop timeout configuration', () => {
  assert.throws(() => createEngine({ createBot: () => ({}), stopTimeoutMs: Number.NaN }), TypeError);
  assert.throws(() => createEngine({ createBot: () => ({}), stopTimeoutMs: -1 }), TypeError);
});

test('disconnect/error status is observable without exposing dependency messages', async () => {
  const { engine, clients, output } = harness();
  await engine.handle(start());
  clients[0].emit('error', new Error('refreshToken=private'));
  const current = await engine.handle({ command: 'status', botId: 'alpha' });
  assert.equal(current.state, 'error');
  assert.equal(current.lastError, 'BOT_ERROR');
  clients[0].emit('spawn');
  assert.equal((await engine.handle({ command: 'status', botId: 'alpha' })).state, 'error');
  assert.equal(JSON.stringify(output).includes('private'), false);
});

function manualTimers() {
  const timers = [];
  return {
    timers,
    scheduleTimeout(callback, delay) {
      const timer = { callback, delay, cancelled: false, ran: false, unref() {} };
      timers.push(timer);
      return timer;
    },
    cancelTimeout(timer) { timer.cancelled = true; },
    runNext() {
      const timer = timers.find(item => !item.cancelled && !item.ran);
      assert.ok(timer, 'expected a pending timer');
      timer.ran = true;
      timer.callback();
      return timer;
    }
  };
}

test('reconnection is off by default and the start option must be boolean', async () => {
  const { engine, clients, output } = harness();
  await assert.rejects(engine.handle(start('bad-option', { reconnect: 'yes' })), { code: 'INVALID_ARGUMENT' });
  await engine.handle(start());
  clients[0].emit('end');
  assert.equal(clients.length, 1);
  assert.equal((await engine.handle({ command: 'status', botId: 'alpha' })).state, 'disconnected');
  assert.equal('reconnect' in output[0], false);
});

test('reconnect retries indefinitely with capped backoff and ignores stale client events', async () => {
  const timers = manualTimers();
  const clients = [];
  const output = [];
  const engine = createEngine({
    reconnectInitialDelayMs: 100,
    reconnectMaxDelayMs: 250,
    scheduleTimeout: timers.scheduleTimeout,
    cancelTimeout: timers.cancelTimeout,
    emit: value => output.push(value),
    createBot: () => { const client = new EventEmitter(); clients.push(client); return client; }
  });
  const result = await engine.handle(start('retry', { reconnect: true }));
  assert.match(result.message, /reconexão automática habilitada/);
  assert.equal(output[0].reconnect, true);

  clients[0].emit('error', new Error('accessToken=do-not-log'));
  clients[0].emit('end');
  clients[0].emit('end');
  assert.equal(timers.timers.length, 1, 'error and end schedule only one retry');
  await assert.rejects(engine.handle(start('retry', { reconnect: true })), { code: 'DUPLICATE_BOT' });
  assert.equal(JSON.stringify(output).includes('do-not-log'), false);

  const delays = [];
  for (let retry = 0; retry < 5; retry += 1) {
    const timer = timers.runNext();
    delays.push(timer.delay);
    assert.equal(clients.length, retry + 2);
    if (retry === 0) {
      clients[0].emit('spawn');
      assert.equal((await engine.handle({ command: 'status', botId: 'retry' })).state, 'connecting');
      clients[1].emit('spawn');
      const recovered = await engine.handle({ command: 'status', botId: 'retry' });
      assert.equal(recovered.state, 'spawned');
      assert.equal(recovered.lastError, undefined);
    }
    clients[retry + 1].emit('end');
  }
  assert.deepEqual(delays, [100, 100, 200, 250, 250]);
  assert.equal(output.filter(item => item.event === 'spawned').length, 1);
  assert.equal(JSON.stringify(output).includes('do-not-log'), false);
});

test('explicit stop and shutdown cancel pending reconnects, including timer races', async () => {
  const timers = manualTimers();
  const clients = [];
  const engine = createEngine({
    scheduleTimeout: timers.scheduleTimeout,
    cancelTimeout: timers.cancelTimeout,
    createBot: () => { const client = new EventEmitter(); client.quit = () => client.emit('end'); clients.push(client); return client; }
  });
  await engine.handle(start('user-stop', { reconnect: true }));
  clients[0].emit('end');
  const userRetry = timers.timers[0];
  const stopped = await engine.handle({ command: 'stop', botId: 'user-stop' });
  assert.equal(stopped.state, 'stopped');
  assert.equal(userRetry.cancelled, true);
  userRetry.callback();
  assert.equal(clients.length, 1);

  await engine.handle(start('shutdown-stop', { reconnect: true }));
  clients[1].emit('end');
  const shutdownRetry = timers.timers[1];
  await engine.shutdown();
  assert.equal(shutdownRetry.cancelled, true);
  shutdownRetry.callback();
  assert.equal(clients.length, 2);
  assert.equal((await engine.handle({ command: 'status', botId: 'shutdown-stop' })).state, 'stopped');
});

test('Bedrock adapter receives the same opt-in retry behavior', async () => {
  const timers = manualTimers();
  const clients = [];
  const engine = createEngine({
    createBot: () => { throw new Error('Java factory must not run'); },
    createBedrockBot: options => { const client = new EventEmitter(); client.options = options; clients.push(client); return client; },
    scheduleTimeout: timers.scheduleTimeout,
    cancelTimeout: timers.cancelTimeout
  });
  await engine.handle({ command: 'start', botId: 'bedrock-retry', edition: 'bedrock', host: 'bds.example', username: 'BedrockBot', reconnect: true });
  clients[0].emit('end');
  timers.runNext();
  assert.equal(clients.length, 2);
  assert.deepEqual(clients[1].options, clients[0].options);
  assert.equal((await engine.handle({ command: 'status', botId: 'bedrock-retry' })).state, 'connecting');
});

test('factory failures during retries stay redacted and are retried again', async () => {
  const timers = manualTimers();
  const clients = [];
  const output = [];
  let calls = 0;
  const engine = createEngine({
    scheduleTimeout: timers.scheduleTimeout,
    cancelTimeout: timers.cancelTimeout,
    emit: value => output.push(value),
    createBot: () => {
      calls += 1;
      if (calls === 2) throw new Error('password=private');
      const client = new EventEmitter();
      clients.push(client);
      return client;
    }
  });
  await engine.handle(start('factory-retry', { reconnect: true }));
  clients[0].emit('end');
  timers.runNext();
  assert.equal((await engine.handle({ command: 'status', botId: 'factory-retry' })).state, 'error');
  assert.equal(JSON.stringify(output).includes('private'), false);
  timers.runNext();
  assert.equal(calls, 3);
  assert.equal(clients.length, 2);
  assert.equal((await engine.handle({ command: 'status', botId: 'factory-retry' })).state, 'connecting');
});

test('error and kicked request client closure but retry only after a real end', async () => {
  for (const terminalEvent of ['error', 'kicked']) {
    const timers = manualTimers();
    const clients = [];
    const engine = createEngine({
      scheduleTimeout: timers.scheduleTimeout,
      cancelTimeout: timers.cancelTimeout,
      createBot: () => {
        const client = new EventEmitter();
        client.closeCalls = 0;
        client.quit = () => { client.closeCalls += 1; };
        clients.push(client);
        return client;
      }
    });

    await engine.handle(start(`wait-${terminalEvent}`, { reconnect: true }));
    clients[0].emit(terminalEvent, new Error('safe-redaction-check'));
    assert.equal(clients[0].closeCalls, 1);
    assert.equal(timers.timers.length, 0, `${terminalEvent} alone must not schedule a retry`);
    assert.equal(clients.length, 1, 'a replacement must not overlap the old client');

    clients[0].emit('end');
    assert.equal(timers.timers.length, 1);
    timers.runNext();
    assert.equal(clients.length, 2);
  }
});

test('stop with a pending reconnect closes the ended client and cancels its retry', async () => {
  const timers = manualTimers();
  const clients = [];
  const engine = createEngine({
    scheduleTimeout: timers.scheduleTimeout,
    cancelTimeout: timers.cancelTimeout,
    createBot: () => {
      const client = new EventEmitter();
      client.closeCalls = 0;
      client.quit = () => { client.closeCalls += 1; };
      clients.push(client);
      return client;
    }
  });

  await engine.handle(start('stop-pending', { reconnect: true }));
  clients[0].emit('end');
  const retry = timers.timers[0];
  const result = await engine.handle({ command: 'stop', botId: 'stop-pending' });
  assert.equal(result.state, 'stopped');
  assert.equal(retry.cancelled, true);
  assert.equal(clients[0].closeCalls, 1);
  retry.callback();
  assert.equal(clients.length, 1);
});
