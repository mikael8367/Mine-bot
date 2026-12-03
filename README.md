# Mine-bot

Base inicial de um aplicativo Android para, futuramente, colocar bots em servidores de Minecraft.

## O que já existe
- Interface nativa com abas inferiores **Início** e **Configurações**.
- Cadastro e validação de um perfil local com endereço, porta e nome do bot.
- Perfil salvo no dispositivo, sem senhas. A porta sugerida é 25565, mas pode ser alterada.

## Limitações importantes
Esta é apenas a base: **ainda não conecta a servidores nem cria bots**. Edição do Minecraft, protocolo, versões, autenticação, controle de bots e execução em segundo plano ainda precisam ser definidos e implementados. Use bots apenas em servidores onde você tem autorização e respeite as regras do servidor.

## Projeto
Android nativo em Java; Android 6.0+ (API 23); SDK de compilação 35; Android Gradle Plugin 8.6.1; JDK 17; Gradle 8.7. Não há wrapper Gradle neste projeto ainda. Abra o projeto no Android Studio ou use uma instalação do Gradle 8.7 com o SDK Android 35 configurado. Para verificar sem criar APK, execute `gradle testDebugUnitTest lintDebug`. O aplicativo não solicita acesso à rede nesta etapa.
