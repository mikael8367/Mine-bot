# Integração Android com nodejs-mobile

## Implementado

- `AndroidNodeRuntime` hospeda o Node no processo Android com `node::Start()` em thread dedicada e fornece `start()`, `send(jsonLine)` e `stop()` para uma futura chamada do serviço/UI.
- O transporte Java ↔ Node é JSON Lines sobre um socket TCP de loopback, limitado a `127.0.0.1`, porta efêmera e token aleatório de 256 bits por execução. O handshake é autenticado antes de iniciar Mineflayer; linhas têm limite de 64 KiB e callbacks são entregues na thread principal.
- `engine/src/android-main.mjs` reutiliza `createEngine`, `errorPayload` e `consumeJsonLines`; o EOF enviado por `stop()` pede encerramento ordenado dos bots.
- `scripts/prepare-node-android.sh` baixa o release fixo `digidem/nodejs-mobile` `v24.20.0-0`, valida SHA-256 e arquitetura AArch64, roda `npm ci` conforme o lockfile e estagia apenas assets/runtime necessários. O ZIP temporário é removido; biblioteca/header/assets gerados estão no `.gitignore`.
- Gradle limita o app a `arm64-v8a` e executa a preparação antes de `preBuild`. O CMake liga o JNI à API real `node::Start(argc, argv)` e ao `libnode.so` importado.

## Preparação/build

Use host de build com Node.js 22+ e npm, `curl`, `unzip`, Python 3, `readelf`, Android SDK/NDK e CMake 3.22.1. O `preBuild` baixa o ZIP ARM/Android de ~78 MB e instala as dependências de runtime; isso requer rede e espaço temporário suficiente. A biblioteca não é adicionada ao Git.

## Limitações e validação

- O host Java, a ponte JNI e os scripts de preparação existem, mas `MainActivity`, `BotRuntimeService` e o adaptador de runtime ficam fora do escopo desta auditoria. A instanciação/encaminhamento de comandos e o ciclo de vida do serviço não foram confirmados; não trate isso como integração funcional pronta.
- O manifesto atual já declara `android.permission.INTERNET`; ela permite a conexão do Mineflayer a servidores e não é uma permissão em tempo de execução. Essa declaração não comprova conectividade real.
- `minSdk` é 24 e o único ABI configurado é `arm64-v8a`; Android mais antigo, x86 e ARM 32-bit não são suportados por esta configuração.
- O runtime é Java/Mineflayer. Bedrock/Bedboo não é empacotado nem validado em Android/ARM. `node::Start()` é singleton do processo: agora a classe bloqueia uma segunda instância de runtime, e não há reinício do Node após sua primeira chamada.
- A atualização dos assets ocorre por staging e substituição; os scripts também preservam a versão anterior em falha de troca e rejeitam links simbólicos externos na árvore de dependências. Ainda dependem de espaço em disco para o ZIP, Node/npm, CMake, NDK e SDK Android.
- Não foi feito build Android nem teste em aparelho nesta auditoria. Portanto compilação/link JNI com o `libnode.so` real, compatibilidade do Mineflayer no Android, inicialização, autenticação, tráfego de rede, memória e estabilidade permanecem sem validação. Os testes JS mockados não substituem isso.
- O ambiente desta auditoria não tem repositório Git nesta pasta, Gradle wrapper/instalação detectável ou Android SDK; está sem espaço (menos de 100 MB disponíveis), tem Node 20.19.2 e não tem npm. O script exige Node >=22 e npm. Não foi criado APK nem baixado o runtime.
