# CloudCode CCPA Continuation Protocol

Extracted from Google Antigravity binary (`agy` v1.4.8).
Package: `google3/third_party/jetski/model_api/backends/components/continuation/`
Client: `google3/third_party/jetski/language_server/code_assist_client/codeassistclient`

## High-Level Objective
The continuation architecture enables transparent, multi-leg generation streams across Google Cloud Code PA (`streamGenerateContentWithContinuationFromCCPA`).
It handles:
1. Turn continuation when generation stops due to model token limits (`finishReason == "MAX_TOKENS"`).
2. Mid-stream checkpoint resumption with exponential backoff on transient network failures (HTTP 429, 500, 503, dial errors).
3. Cross-leg token usage accumulation and finishReason suppression.
