# Integração Android do motor: experimental

Este diretório contém uma cópia de trabalho, sem substituir o aplicativo principal. Os arquivos estão planos: Java e AndroidManifest.xml pertencem a app/src/main, CMakeLists.txt e node_bridge.cpp a app/src/main/cpp, build.gradle a app/, android-main.mjs a engine/src e os scripts a scripts/.

NÃO está pronto para uso: controles desativados; execução no Android, bibliotecas nativas e conexão real não foram testadas. Somente Java offline foi esboçado; Bedrock e login Microsoft não foram integrados. É preciso corrigir ciclo de vida do Node depois de parar bots, confirmação real de parada, receptor de eventos no Android anterior ao 13 e recuperação após morte do processo. Não aplicar esses arquivos ao app principal sem revisar e testar. 24 testes existentes do engine passaram; eles não comprovam a integração Android. Nenhum APK foi gerado.
