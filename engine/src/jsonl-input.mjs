// Read newline-delimited input without letting a single unterminated line grow unbounded.
export function consumeJsonLines(input, { maxLineBytes, onLine, onLineTooLarge, onEnd }) {
  if (!Number.isInteger(maxLineBytes) || maxLineBytes < 1) throw new TypeError('maxLineBytes must be a positive integer.');
  if (typeof onLine !== 'function' || typeof onLineTooLarge !== 'function') throw new TypeError('Line callbacks are required.');

  let chunks = [];
  let lineBytes = 0;
  let oversized = false;
  let ended = false;

  function resetLine() {
    chunks = [];
    lineBytes = 0;
    oversized = false;
  }

  function dispatchLine() {
    if (oversized) onLineTooLarge();
    else onLine(Buffer.concat(chunks, lineBytes).toString('utf8'));
    resetLine();
  }

  function onData(chunk) {
    const buffer = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk);
    let start = 0;
    while (start < buffer.length) {
      const newline = buffer.indexOf(0x0a, start);
      const end = newline === -1 ? buffer.length : newline;
      const segmentLength = end - start;

      if (!oversized && segmentLength > 0) {
        if (lineBytes + segmentLength > maxLineBytes) {
          oversized = true;
          chunks = [];
          lineBytes = 0;
        } else {
          chunks.push(Buffer.from(buffer.subarray(start, end)));
          lineBytes += segmentLength;
        }
      }

      if (newline === -1) break;
      dispatchLine();
      start = newline + 1;
    }
  }

  function finish() {
    if (ended) return;
    ended = true;
    if (oversized || lineBytes > 0) dispatchLine();
    onEnd?.();
  }

  input.on('data', onData);
  input.once('end', finish);
  input.once('close', finish);
  return () => {
    input.removeListener('data', onData);
    input.removeListener('end', finish);
    input.removeListener('close', finish);
  };
}
