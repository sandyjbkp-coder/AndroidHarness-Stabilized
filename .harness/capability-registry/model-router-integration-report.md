# Model Router Integration Report — Phase 2.1

**Generated:** 2026-09-03  
**Package:** com.androidharness.app.ci.debug  
**Status:** Complete

## Model Router Capability

The Model Router is connected to the Capability Registry through the `MODEL_PROVIDER_ADAPTION` capability. Provider availability, model availability, and supported operations are exposed through registry lookup.

## Provider Inventory

| Provider | ID | Status | Authenticated | Available | Executable | Models |
|----------|----|--------|---------------|-----------|------------|--------|
| Adaption | MODEL_PROVIDER_ADAPTION | CONFIGURED | UNVERIFIED | YES | EXECUTABLE | 7 |

**API Endpoint:** https://api.prod.adaptionlabs.ai/api/v1  
**NPM Package:** @ai-sdk/openai-compatible  
**Auth Method:** API_KEY  
**Required Env:** ADAPTION_API_KEY  
**Auth Status:** UNVERIFIED (API key not provided)

## Model Inventory

| Model ID | Name | Family | Modalities | Tool Call | Structured Output | Attachment |
|----------|------|--------|------------|-----------|-------------------|------------|
| glm-5.2 | GLM-5.2 | glm | text→text | Yes | Yes | No |
| qwen3.8-27b | Qwen3.8 27B | qwen | text,image→text | Yes | Yes | Yes |
| glm-5.3-flash | GLM-5.3-Flash | glm-flash | text,image→text | Yes | Yes | Yes |
| gemma-4-26b-a4b-it | Gemma 4 26B A4B IT | gemma | text,image→text | Yes | Yes | Yes |
| gemma-4-31b-it | Gemma 4 31B IT | gemma | text,image→text | Yes | Yes | Yes |
| deepseek-v4-flash | DeepSeek V4 Flash 0731 | deepseek-flash | text→text | Yes | Yes | No |
| qwen3.5-397b | Qwen3.5 397B-A17B | qwen | text,image→text | Yes | Yes | Yes |

## Exposed Capabilities

| Capability | Status | Notes |
|------------|--------|-------|
| Text generation | Available | All 7 models support text generation |
| Image analysis | Available | 5 of 7 models support image input |
| Tool calling | Available | All 7 models support tool_call |
| Structured output | Available | All 7 models support structured_output |
| Reasoning support | Available | 4 of 7 models support reasoning |
| Authentication | Unverified | ADAPTION_API_KEY not provided |

## Security Rules

- API keys are never exposed in registry files
- Provider remains configured but unauthenticated until valid authorization exists
- No automatic external account connections
- No credential exposure in logs or history

## Integration with Registry

The Model Router is discoverable through:
- `search_capabilities("model")` → MODEL_PROVIDER_ADAPTION
- `get_capability("MODEL_PROVIDER_ADAPTION")` → full provider details
- `check_capability_dependencies("MODEL_PROVIDER_ADAPTION")` → ADAPTION_API_KEY required
- `check_capability_permissions("MODEL_PROVIDER_ADAPTION")` → INTERNET permission required

## Not Assumed Executable

The Adaption provider is registered and executable as a capability, but it is NOT assumed to be authenticated. Execution requests will be rejected by the permission validator until ADAPTION_API_KEY is provided and verified.
