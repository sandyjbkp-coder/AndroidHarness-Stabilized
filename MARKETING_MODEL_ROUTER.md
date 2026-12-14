# Marketing Model Router — Design (Phase 0)

Provider-independent AI routing surface for the marketing module.
Code: `app/src/main/java/com/androidharness/app/marketing/ai/`

## Interface

`MarketingModelRouter` (`MarketingModelRouter.kt`) exposes five operations:

| Method | Purpose | Phase-0 behaviour |
|--------|---------|-------------------|
| `generateText(TextRequest)` | Ad copy, summaries, drafts | Throws `MarketingModelNotConfiguredException` |
| `analyzeImage(ImageRef, prompt)` | Creative/vision review | Throws (not configured) |
| `analyzeMarketingData(MarketingAnalysisRequest)` | Joined campaign+lead+sheet analysis | Throws (not configured) |
| `generateReport(ReportRequest)` | Weekly digests, narrated reports | Throws (not configured) |
| `executeToolCall(ToolCallRequest)` | Provider-driven tool use via harness `ToolRegistry` | Audits the attempt, then throws |

`UnconfiguredMarketingModelRouter` is the Phase-0 implementation wired in
`marketing/core/MarketingModule.kt`. It performs **no inference** and makes
no claim that AI works. `supports(capability)` returns `false` for all.

## Routing rules (`MarketingRoutingRules.kt`)

Pure, testable decisions (no I/O):

- `TOOL_CALLING` → `NONE` in Phase 0 (mutating actions need approval plumbing first).
- Personal data (leads) → `LOCAL` tier unless `allowCloudWithPii` is explicitly set.
- Vision requests → `CLOUD` tier (vision-capable models).
- Everything else → `CLOUD` tier (existing harness `LlmProvider` stack).
- `isLargeContext(tokens)`: >32k tokens heuristic for future context splitting.

`MarketingInsightsRules` provides deterministic CPL/zero-conversion/creative-fatigue alerts — these run without any AI provider.

## Connecting a real provider (future phase, checklist)

1. Implement `MarketingModelRouter` over the existing `LlmProvider` stack
   (`llm/Llm.kt`, `OpenAiCompatProvider` for cloud or LAN/local servers).
2. Map `executeToolCall` onto `ToolRegistry` schemas; never execute tools
   outside the registry, and keep `CapabilityDialog` approval for mutations.
3. Wire tiers: LOCAL = OpenAI-compatible local server preset (Ollama/LM
   Studio/llama.cpp-server); CLOUD = configured provider in
   `ProviderRepository`. Credentials only via `KeyStoreManager`.
4. Replace `MarketingModule.modelRouter` with the real implementation and
   add provider-backed tests. Until step 4 is verified on-device, do not
   claim inference works.

## Non-goals (Phase 0)

- No bundled/on-device models (no GGUF/TFLite/ONNX in repo — see discovery §9).
- No embeddings/vector store (discovery §4) — FTS4-first in Phase 5.
