# CloudCode CCPA Continuation Protocol Specification

Extracted from Google Antigravity binary (`agy`).
Subsystem: `google3/third_party/jetski/model_api/backends/components/continuation/`
API Method: `streamGenerateContentWithContinuationFromCCPA`

## 1. Verified Upstream Symbols (23 Symbols)
| Symbol Name | Verification Status |
|---|---|
| `streamGenerateContentWithContinuationFromCCPA` | Verified Present in `.rodata` |
| `openNextCCPAContinuationLeg` | Verified Present in `.rodata` |
| `classifyCCPAMidStreamRetryError` | Verified Present in `.rodata` |
| `NewOrchestrator` | Verified Present in `.rodata` |
| `NewMasterStreamTracker` | Verified Present in `.rodata` |
| `CloneCCPARequestWithContinuationToken` | Verified Present in `.rodata` |
| `CopyReflectFieldsExcept` | Verified Present in `.rodata` |
| `classifyMasterFinishReasonKind` | Verified Present in `.rodata` |
| `isContinuationBudgetExhaustedError` | Verified Present in `.rodata` |
| `SleepForMidStreamRetry` | Verified Present in `.rodata` |
| `RecordCandidate` | Verified Present in `.rodata` |
| `LatestContinuationToken` | Verified Present in `.rodata` |
| `EvaluateLegEnd` | Verified Present in `.rodata` |
| `shouldContinueOnLegEnd` | Verified Present in `.rodata` |
| `ClearSuppressedMaxTokensStopReason` | Verified Present in `.rodata` |
| `commitLegBoundaryTokens` | Verified Present in `.rodata` |
| `resetCurrentLegCounters` | Verified Present in `.rodata` |
| `EvaluateDialError` | Verified Present in `.rodata` |
| `canResumeOnError` | Verified Present in `.rodata` |
| `recordMidStreamRetry` | Verified Present in `.rodata` |
| `NewSyntheticMaxTokensResponse` | Verified Present in `.rodata` |
| `RecordResponse` | Verified Present in `.rodata` |
| `applyUsageOutcome` | Verified Present in `.rodata` |

## 2. HTTP SSE Wire Protocol

### Endpoint
`POST https://cloudaicompanion.googleapis.com/v1internal:streamGenerateContent?alt=sse`

### Initial Leg Request Structure
```json
{
  "project": "aicode-consumers",
  "model": "gemini-3.8-flash",
  "request": {
    "contents": [
      {
        "role": "user",
        "parts": [ { "text": "Analyze the codebase..." } ]
      }
    ],
    "systemInstruction": {
      "parts": [ { "text": "You are Antigravity..." } ]
    },
    "tools": [ ... ]
  }
}
```
*Note: In the initial leg, `continuationToken` is omitted.*

### Continuation Leg Request Structure (`CloneCCPARequestWithContinuationToken`)
```json
{
  "project": "aicode-consumers",
  "model": "gemini-3.8-flash",
  "request": {
    "contents": [ ... ],
    "systemInstruction": { ... },
    "tools": [ ... ],
    "continuationToken": "<OPAQUE_SIGNED_TOKEN_FROM_PRIOR_LEG>"
  }
}
```

### SSE Chunk Response Structure with Continuation Checkpoint
```json
{
  "response": {
    "candidates": [
      {
        "content": {
          "role": "model",
          "parts": [ { "text": "..." } ]
        },
        "finishReason": "MAX_TOKENS",
        "continuationToken": "CgsIkZ-0...<SIGNED_BASE64_BLOB>"
      }
    ],
    "usageMetadata": {
      "promptTokenCount": 14250,
      "candidatesTokenCount": 8192,
      "totalTokenCount": 22442
    }
  }
}
```

## 3. Continuation State Machine & Component Interaction

### Components
1. **`continuation.Orchestrator`**:
   - Manages continuation leg loops and mid-stream retry lifecycle.
   - Evaluates leg end conditions (`EvaluateLegEnd`, `shouldContinueOnLegEnd`).
   - Suppresses premature stop reasons (`ClearSuppressedMaxTokensStopReason`).
   - Manages mid-stream retries with backoff (`EvaluateDialError`, `canResumeOnError`, `recordMidStreamRetry`, `SleepForMidStreamRetry`).
2. **`continuation.MasterStreamTracker`**:
   - Aggregates token usage across all legs (`RecordResponse`, `applyUsageOutcome`).
   - Generates synthetic finish responses when budget is exhausted (`NewSyntheticMaxTokensResponse`).

### State Transitions
1. **[IDLE]** -> Caller initiates `streamGenerateContentWithContinuationFromCCPA`.
2. **[LEG_INIT]** -> Orchestrator initializes `MasterStreamTracker`. If continuation leg, clones request via `CloneCCPARequestWithContinuationToken`.
3. **[STREAMING_CHUNKS]** -> Parses SSE events. Chunks pass through:
   - Extracted `continuationToken` stored as `latestContinuationToken`.
   - `MasterStreamTracker.RecordResponse(resp)` tallies candidates tokens.
4. **[STREAM_EOF / LEG_END]** -> `EvaluateLegEnd()` checks `finishReason`:
   - If `finishReason == "MAX_TOKENS"` AND `latestContinuationToken != null` AND output token budget remaining:
     - `ClearSuppressedMaxTokensStopReason()` suppresses client termination.
     - `commitLegBoundaryTokens()` records leg usage.
     - `resetCurrentLegCounters()` prepares for next leg.
     - Calls `openNextCCPAContinuationLeg()` and loops to **[LEG_INIT]**.
   - If `finishReason == "STOP"` or no token:
     - `MasterStreamTracker.applyUsageOutcome()` finalizes net metrics.
     - Emits finished event and terminates turn normally.
5. **[NETWORK_ERROR / DIAL_ERROR]** -> `EvaluateDialError(err)`:
   - `classifyCCPAMidStreamRetryError(err)` checks if transient (429, 500, 503, EOF).
   - If `canResumeOnError()` (`latestContinuationToken != null` AND retries < 3):
     - `recordMidStreamRetry()`
     - `SleepForMidStreamRetry()` (exponential backoff: 1000ms * 2^(retry-1)).
     - Re-dials with `latestContinuationToken`.
   - Otherwise, fails turn with terminal error.
