import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { createEngine } from '../src/engine.mjs';
const req = {command:'start', botId:'alpha', edition:'java', host:'localhost', auth:{type:'offline',username:'Mikael'}};
test('a confirmed prior disconnect can be stopped and restarted', async () => {
  const clients=[]; const events=[];
  const engine=createEngine({createBot:()=>{const c=new EventEmitter(); c.quit=()=>c.emit('end'); clients.push(c); return c}, emit:e=>events.push(e)});
  await engine.handle(req); clients[0].emit('end');
  assert.equal((await engine.handle({command:'status',botId:'alpha'})).state,'disconnected');
  assert.equal((await engine.handle({command:'stop',botId:'alpha'})).stopped,true);
  assert.equal(events.at(-1).event,'stopped');
  await engine.handle(req); assert.equal(clients.length,2);
});
test('failed factory with no client can be stopped without a fake network connection', async () => {
  const events=[]; const engine=createEngine({createBot:()=>{throw Error('failure')}, emit:e=>events.push(e)});
  await assert.rejects(engine.handle(req),{code:'START_FAILED'});
  const result=await engine.handle({command:'stop',botId:'alpha'});
  assert.equal(result.stopped,true); assert.equal(events.at(-1).event,'stopped');
});
