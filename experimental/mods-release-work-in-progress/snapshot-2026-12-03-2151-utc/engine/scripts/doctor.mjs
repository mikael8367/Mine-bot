const MIN_NODE_MAJOR = 22;
const nodeMajor = Number.parseInt(process.versions.node.split('.')[0], 10);

console.log(`Node.js ${process.versions.node} (${process.platform}/${process.arch})`);

if (!Number.isInteger(nodeMajor) || nodeMajor < MIN_NODE_MAJOR) {
  console.error(`ERRO: este engine exige Node.js >= ${MIN_NODE_MAJOR}, conforme mineflayer@4.39.0.`);
  process.exitCode = 1;
} else {
  try {
    const mineflayer = await import('mineflayer');
    if (typeof mineflayer.createBot !== 'function') throw new Error('createBot indisponível');
    console.log('OK: dependência Mineflayer carregada. Nenhuma conexão foi iniciada.');
  } catch {
    console.error('ERRO: Mineflayer não pôde ser carregado. Execute npm ci dentro de engine/.');
    process.exitCode = 1;
  }
}

if (process.arch !== 'arm64') {
  console.warn('AVISO: este processo não está rodando em ARM64; isso não valida o aparelho Android.');
}
