# Mine-bot Java/Android integration source bundle

This folder stores a Base64-split ZIP because GitHub RPC payloads are limited. Reconstruct: concatenate `part-001.b64`, `part-002.b64`, ... in numeric order into one Base64 string; decode to `source-bundle.zip`; check its SHA-256 against `manifest.json`; unzip. Each source file SHA-256 and byte length are listed in the manifest. All files are preserved under their original project-relative paths.
