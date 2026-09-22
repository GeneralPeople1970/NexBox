# Vendored native runtime sources

This is the runtime subset used by NexBox, not a complete upstream development checkout.
Source files, headers, required CMake helpers and license notices are retained.

- [LSPlant](https://github.com/LSPosed/LSPlant) and its DexBuilder dependency provide ART hooks.
- [parallel-hashmap](https://github.com/greg7mdp/parallel-hashmap), version 2.0.0, supplies headers
  to DexBuilder. Its website/PDF/media, CI, benchmarks, examples and upstream tests are omitted.
- [xDL](https://github.com/hexhacking/xdl) provides native symbol lookup.

The parent CMake project explicitly disables the omitted parallel-hashmap tests and examples.
NexBox's own JVM and native instrumentation tests remain in their normal test source sets;
independent guest application and module APKs belong to the separate NexProbe project.

Pinned revisions, modifications, bundled licenses and remaining notice gaps are recorded in
[xposed-licenses/SOURCES.txt](../../assets/xposed-licenses/SOURCES.txt). Preserve all license
notices when updating a dependency and review the required source closure before importing files.
