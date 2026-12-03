# Mine-bot

Aplicativo Android para organizar perfis de bots de Minecraft, com motor Node.js experimental separado.

## No aplicativo
- Abas inferiores Início, Bots e Logs.
- Criação, edição e exclusão de vários perfis locais, com nome, endereço, porta, edição Java ou Bedrock e versão.
- Migração dos perfis anteriores sem apagá-los. Os logs locais registram ações do aplicativo; não são eventos de conexão.

## Situação da conexão
**O aplicativo Android ainda não inicia nem conecta bots.** O motor experimental em `engine/` usa Mineflayer para Java, mas não está conectado à interface Android nem distribuído como runtime Android. Não houve teste real de conexão a servidor ou no Android. Bedrock requer um adaptador externo compatível; o Bedboo não está incluído, e sua compatibilidade com Android ARM ainda não foi comprovada. Selecionar Bedrock no perfil não habilita a conexão.

Uma rota de runtime embarcado passou a ser tecnicamente possível: o fork [digidem/nodejs-mobile](https://github.com/digidem/nodejs-mobile) publica Node.js 24 (`libnode.so`) para Android ARM64, e o Mineflayer fixado aqui requer Node.js >=22. Isso **não é uma integração pronta**: ainda faltam o bridge JNI/serviço Android, empacotar a engine e dependências npm em tempo de desenvolvimento, adaptar o ciclo de vida/saída JSONL e ligar a interface aos comandos. Essa biblioteca exige Android 7+ (API 24), enquanto este app ainda declara API 23; o app também não declara permissão de rede. Não foi possível compilar nem executar em Android neste ambiente. Bedboo continua fora de escopo para uma alegação de suporte ARM real.

O motor é executado separadamente com Node.js 22 ou superior e usa comandos JSON Lines. Consulte `engine/README.md` para as instruções, os testes e os limites de segurança. Não insira senhas nos perfis e use bots apenas em servidores onde há autorização.

## Projeto Android
Java nativo; Android 6.0+ (API 23); SDK de compilação 35; Android Gradle Plugin 8.6.1; JDK 17; Gradle 8.7. Não há wrapper Gradle. Para verificar sem criar APK, execute `gradle testDebugUnitTest lintDebug` com o SDK configurado. Nesta etapa o app não solicita acesso à rede.
