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
  assert.equal(clients[0].listenerCount('end') > 0, true);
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
