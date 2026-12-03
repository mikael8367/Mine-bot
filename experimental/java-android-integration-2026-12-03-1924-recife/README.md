# Mine-bot experimental backup — 2026-12-03 19:24 Recife

This is an additive, complete source-tree snapshot captured on branch `main`. It is stored as a ZIP encoded in ordered Base64 segments (`part-001.b64`, etc.). No existing files or branches are changed.

## Reconstruct
1. Concatenate every `part-NNN.b64` in ascending numeric order (no separators).
2. Base64-decode the result to `snapshot.zip`.
3. Verify archive SHA-256 against `manifest.json` (`archive_sha256`).
4. Extract the ZIP. Verify each extracted regular file against its `sha256` in the manifest.

The ZIP includes the full current project source tree, including the latest Java/Android integration, test files, and resource XML present at capture time. Generated caches/build output and credentials are excluded.
