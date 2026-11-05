# Continuation Recovery & Error Matrix

| Scenario / Error | Trigger Condition | Orchestrator Action | Resulting State |
|---|---|---|---|
| Model hits token limit | `finishReason == "MAX_TOKENS"` and token present | `ClearSuppressedMaxTokensStopReason()`, commit leg boundary, clone request | Opens next leg seamlessly without notifying caller |
| Normal turn completion | `finishReason == "STOP"` or `"SAFETY"` | `MasterStreamTracker.applyUsageOutcome()`, finalize usage | Emits `SseEvent.Finished` with aggregated totals |
| Mid-stream HTTP 429/500/503 | Server returns error status mid-leg | `MidStreamRetryCount < MaxMidStreamRetries` (3), backoff `1000ms * 2^(retry-1)` | Resumes from `latestContinuationToken` |
| Mid-stream Connection Drop | Network socket disconnect or timeout | If checkpoint token exists, re-dial with token | Seamlessly resumes remaining generation |
| Retry Budget Exhausted | Retries exceed 3 or continuation count > 10 | `isContinuationBudgetExhaustedError()` | Emits terminal error to user session |
