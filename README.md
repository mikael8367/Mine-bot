# Mine-bot

Aplicativo Android para organizar perfis de bots de Minecraft, com motor Node.js experimental separado.

## No aplicativo
- Abas inferiores Início, Bots e Logs.
- Criação, edição e exclusão de vários perfis locais, com nome, endereço, porta, edição Java ou Bedrock e versão.
- Migração dos perfis anteriores sem apagá-los. Os logs locais registram ações do aplicativo; não são eventos de conexão.

## Situação da conexão
**O aplicativo Android ainda não inicia nem conecta bots.** O motor experimental em `engine/` usa Mineflayer para Java, mas não está conectado à interface Android nem distribuído como runtime Android. Não houve teste real de conexão a servidor ou no Android. Bedrock requer um adaptador externo compatível; o Bedboo não está incluído, e sua compatibilidade com Android ARM ainda não foi comprovada. Selecionar Bedrock no perfil não habilita a conexão.

O motor é executado separadamente com Node.js 22 ou superior e usa comandos JSON Lines. Consulte `engine/README.md` para as instruções, os testes e os limites de segurança. Não insira senhas nos perfis e use bots apenas em servidores onde há autorização.

## Projeto Android
Java nativo; Android 6.0+ (API 23); SDK de compilação 35; Android Gradle Plugin 8.6.1; JDK 17; Gradle 8.7. Não há wrapper Gradle. Para verificar sem criar APK, execute `gradle testDebugUnitTest lintDebug` com o SDK configurado. Nesta etapa o app não solicita acesso à rede.
