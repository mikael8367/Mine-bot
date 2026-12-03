# Engine de bots (componente isolado)

Motor Node.js com seleção explícita entre bots **Java** (Mineflayer) e **Bedrock** (adaptador Bedboo fornecido de fora). Bedrock não é empacotado nem copiado para este projeto. Este diretório não altera o app Android e não comprova nem promete runtime Node no Android: o processo precisa ser hospedado por uma integração futura.

## Requisitos e execução

- Java: Node.js 22 ou superior; dependência fixada em `mineflayer@4.39.0` (ver `package-lock.json`).
- Bedrock: Bedboo exige Node.js 24 ou superior e deve ser usado dentro do workspace pnpm original; não está publicado no npm e suas dependências incluem patches do monorepo.
- Dentro deste diretório: `npm ci`, `npm run doctor` para verificar Node/Mineflayer e `npm start` para iniciar o motor Java. O diagnóstico só importa a biblioteca; não abre conexão.
- Em Android ARM64, uma rota experimental realista para provar o engine é executar esse diretório em Termux: instale Node com `pkg install nodejs`, confira `node --version` (precisa ser >=22), então rode `npm ci`, `npm run doctor` e `npm start`. Use Termux obtido de fonte oficial e mantenha a sessão em primeiro plano durante o teste; Android 12 pode encerrar processos em segundo plano. O pacote Termux varia com o tempo, portanto a verificação de versão é obrigatória.
- Isso é execução separada, não integração do app: o APK não hospeda Node, não inicia o processo e não envia comandos JSONL. A linha upstream antiga do nodejs-mobile (18.20.4) não atende ao requisito do Mineflayer; porém, o fork [digidem/nodejs-mobile](https://github.com/digidem/nodejs-mobile) agora publica Node 24 como `libnode.so` para Android ARM64, compatível em versão com Mineflayer 4.39.0. Portanto, embedding JNI é tecnicamente possível em princípio, mas ainda não foi implementado nem validado neste app. A release Node 24 requer Android API 24+, acima do `minSdk 23` atual. Uma integração real ainda precisa do bridge nativo, serviço/ciclo de vida Android, permissão de rede, assets `node_modules` preparados no build e conexão à interface; não inicie Node por subprocesso (Android não permite `child_process.spawn()` de forma confiável em app).
- O transporte RakNet padrão de Bedboo requer x64; não o trate como compatível com ARM/Android. O upstream documenta NetherNet como alternativa JavaScript pura, mas este adaptador não força nem valida transportes.
- A entrada é JSON Lines por `stdin`; cada resposta ou evento é um objeto JSON em uma única linha de `stdout`. Saída de diagnóstico de terceiros é silenciada para manter o protocolo limpo.
- Cada chamada `start` inicia uma conexão **somente porque recebeu esse comando**. O processo não conecta bots automaticamente ao iniciar.

## Comandos (um objeto JSON por linha)

### Iniciar — Java Edition

```json
{"id":"r1","command":"start","botId":"meu-bot","edition":"java","host":"mc.exemplo.net","port":25565,"version":"1.20.4","auth":{"type":"offline","username":"BotTeste"}}
```

`edition` é obrigatório e usa `java` ou `bedrock` em minúsculas. Para Java, `port` é opcional (padrão 25565) e `version` é opcional. `botId` aceita letras/números, ponto, hífen e sublinhado, com até 64 caracteres.

A reconexão automática é opcional: adicione `"reconnect":true` ao comando `start`. Ela fica desligada por padrão e tenta novamente sem limite de tentativas, com espera crescente de 1 a 30 segundos. `stop` e o encerramento do motor cancelam as tentativas. Após erro ou expulsão, uma nova conexão só é tentada quando o cliente antigo confirmar encerramento; se isso não acontecer, não há reconexão, evitando clientes simultâneos. Não existe limite de tempo de funcionamento imposto pelo motor; o servidor e o sistema operacional ainda podem encerrar a conexão. A opção ainda não está integrada à interface Android.

Autenticação Microsoft:

```json
{"id":"r2","command":"start","botId":"conta-ms","edition":"java","host":"mc.exemplo.net","auth":{"type":"microsoft","username":"conta@example.com"}}
```

A autenticação Microsoft usa o fluxo de dispositivo da biblioteca. Se o Mineflayer fornecer um código, o engine emite `authentication_required` com URL/código para o chamador apresentar. Não envie senha, token ou segredo: propriedades com esses nomes são rejeitadas e nenhuma senha é aceita. O engine não imprime objetos de requisição, detalhes de erro de terceiros ou credenciais.

### Iniciar — Bedrock Edition (adaptador externo)

```json
{"id":"b1","command":"start","botId":"bedrock-bot","edition":"bedrock","host":"bds.exemplo.net","username":"BotBedrock","auth":"offline"}
```

`port` é opcional e usa `19132`, conforme a API Bedboo. Offline é o padrão e exige servidor BDS com `online-mode=false`; `username` é obrigatório, não pode conter caracteres de controle e é limitado a 16 caracteres nesse modo. A API oficial também documenta `auth:"microsoft"`; nesse caso `username` é obrigatório, limitado a 254 caracteres e funciona como chave do cache de token (não é validado como gamertag/e-mail pelo engine). Não há entrada de senha nem suporte próprio a cache/conta. Uma callback oficial `onMsaCode`, caso seja enviada pelo adaptador, é sanitizada e vira `authentication_required`.

Não envie `version` em Bedrock: este engine não escolhe nem declara compatibilidade de protocolo; a versão/família padrão é a do Bedboo externo realmente instalado. O upstream lista versões suportadas no README/documentação oficial; consulte-os junto à cópia instalada.

O adaptador pode ser passado diretamente como `createEngine({ createBot, createBedrockBot })`. No processo JSONL, configure `MINE_BOT_BEDBOO_MODULE` com caminho **absoluto** do arquivo de entrada do módulo externo (ou URL `file:`). Ele deve exportar `createBot` nomeado ou em `default.createBot`; carregadores bare package names e caminhos relativos são recusados. O arquivo deve continuar dentro do workspace pnpm Bedboo, que resolve suas próprias dependências. O código não clona, instala nem copia Bedboo. Sem módulo válido, `start` para Bedrock falha com `BEDROCK_UNAVAILABLE`, sem afetar Java.

### Estado, parar e chat

```json
{"id":"r3","command":"status"}
{"id":"r4","command":"status","botId":"meu-bot"}
{"id":"r5","command":"send_chat","botId":"meu-bot","message":"Olá!"}
{"id":"r6","command":"stop","botId":"meu-bot"}
```

Chat só é enviado depois do evento `spawn`; mensagens com `/` e caracteres de controle são recusadas. Não há API para executar comandos arbitrários, administrar o servidor ou conceder privilégios. O engine não pode garantir as permissões que um servidor remoto conceda ao próprio usuário autenticado.

## Protocolo

Respostas: `{"type":"response","id":"r1","ok":true,"result":{...}}`. Falhas incluem `ok:false` e `error:{code,message}`; JSON inválido e linhas acima de 64 KiB são recusados. `status` sem `botId` lista os estados conhecidos. Eventos assíncronos: `{"type":"event","botId":"...","event":"spawned","state":"spawned"}`; eventos de conexão, autenticação, saúde, erro e desconexão atualizam o estado sem retransmitir texto arbitrário do servidor. Identificadores de bot ativos duplicados são rejeitados; IDs encerrados podem ser usados novamente.

## Testes

`npm test` (ou `node --test`) executa testes locais com `node:test` e mocks EventEmitter dos adaptadores Java/Bedrock. Os testes não iniciam rede nem servidor Minecraft. Uma conexão Bedrock real requer Bedboo instalado separadamente no workspace pnpm compatível; nenhum APK foi criado e nenhum bot foi conectado neste trabalho.

Referências upstream: [repositório Bedboo](https://github.com/LiteLDev/bedboo), [documentação/API](https://levimc.org/bedboo/reference/api) e [conexão a servidor](https://levimc.org/bedboo/guide/connecting).
