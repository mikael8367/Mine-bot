# Mine-bot

Aplicativo Android para organizar perfis de bots de Minecraft, com motor Node.js experimental separado.

## No aplicativo
- Abas inferiores Início, Bots e Logs.
- Criação, edição e exclusão de vários perfis locais, com nome, endereço, porta, edição Java ou Bedrock e versão.
- Migração dos perfis anteriores sem apagá-los. Os logs locais registram ações do aplicativo; não são eventos de conexão.

## Situação da conexão
**A conexão dos bots no app ainda não foi validada.** O projeto contém um runtime experimental Android/JNI para Node.js 24 e scripts para preparar Mineflayer, mas a integração do serviço/UI e o comportamento no dispositivo precisam de validação. Não houve teste de conexão real a servidor nem build Android nesta etapa. Bedrock requer um adaptador externo compatível; Bedboo não é incluído nem validado em Android/ARM.

A configuração atual usa API mínima 24, ABI `arm64-v8a` e declara `android.permission.INTERNET`. O runtime embutido usa `nodejs-mobile` Node 24 e Mineflayer requer Node.js >=22; preparar/buildar exige Node/npm, rede, SDK/NDK Android, CMake e espaço considerável. Consulte `ANDROID-NODE-RUNTIME.md` para o escopo e limitações. Não foi criado APK nem comprovado funcionamento em aparelho.

O motor é executado separadamente com Node.js 22 ou superior e usa comandos JSON Lines. Consulte `engine/README.md` para as instruções, os testes e os limites de segurança. Não insira senhas nos perfis e use bots apenas em servidores onde há autorização.

## Projeto Android
Java nativo; Android 7.0+ (API 24); SDK de compilação 35; Android Gradle Plugin 8.6.1; JDK 17; configuração ARM64. Não há wrapper Gradle. A tarefa de preparação do runtime exige Node.js 22+, npm, rede e SDK/NDK/CMake configurados. Nenhum build Android foi validado nesta etapa.
