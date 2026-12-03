import test from 'node:test';
import assert from 'node:assert/strict';
import { PassThrough } from 'node:stream';
import { consumeJsonLines } from '../src/jsonl-input.mjs';

test('bounds an unfinished oversized line, discards it, and resumes at the next line', async () => {
  const input = new PassThrough();
  const lines = [];
  let oversized = 0;
  const ended = new Promise(resolve => {
    consumeJsonLines(input, {
      maxLineBytes: 5,
      onLine: line => lines.push(line),
      onLineTooLarge: () => { oversized += 1; },
      onEnd: resolve
    });
  });

  input.write(Buffer.from('123'));
  input.write(Buffer.from('456\n'));
  input.write(Buffer.from([0xc3]));
  input.write(Buffer.from([0xa1, 0x0a]));
  input.end(Buffer.from('fim'));
  await ended;
  assert.equal(oversized, 1);
  assert.deepEqual(lines, ['á', 'fim']);
});

test('accepts a line at the exact byte limit and emits EOF only once', async () => {
  const input = new PassThrough();
  const lines = [];
  let endCount = 0;
  const ended = new Promise(resolve => {
    consumeJsonLines(input, {
      maxLineBytes: 4,
      onLine: line => lines.push(line),
      onLineTooLarge: () => assert.fail('line at limit was rejected'),
      onEnd: () => { endCount += 1; resolve(); }
    });
  });
  input.end(Buffer.from('test\n'));
  await ended;
  assert.deepEqual(lines, ['test']);
  assert.equal(endCount, 1);
});
