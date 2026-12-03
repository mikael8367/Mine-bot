# Adapter Java: representação em partes base64

Para conservar bytes exatos dentro do limite de envio, `AmethystRuntimeAdapter.java` está codificado em Base64 em `.b64.part001` e `.b64.part002`. Una os conteúdos na ordem dos nomes, decodifique Base64 e grave como `app/src/main/java/com/mikael/minebot/runtime/AmethystRuntimeAdapter.java`. O SHA-256 no `MANIFEST-SHA256.txt` corresponde aos bytes decodificados do arquivo original. O caminho do adapter no manifesto é o nome lógico do arquivo restaurado; esta nota e as partes indicam o armazenamento físico.
