# Continuation State Machine Diagram

```
       +---------------------------------------------+
       |                  [IDLE]                     |
       +---------------------------------------------+
                               | startStream()
                               v
       +---------------------------------------------+
       |                [LEG_INIT]                   |
       |  - CloneCCPARequestWithContinuationToken()  |
       |  - legIndex++                               |
       +---------------------------------------------+
                               |
                               v
       +---------------------------------------------+ <------+
       |           [STREAMING_CHUNKS]                |        |
       |  - Emit TextDelta / ToolCall / Thought      |        |
       |  - Orchestrator.RecordCandidate()           |        |
       |  - MasterStreamTracker.RecordResponse()     |        |
       |  - Update latestContinuationToken           |        |
       +---------------------------------------------+        |
             |                                  |             |
        (Stream EOF)                      (Dial/HTTP Err)     |
             |                                  |             |
             v                                  v             |
  +---------------------+            +--------------------+   |
  |  EvaluateLegEnd()   |            | EvaluateDialError()|   |
  +---------------------+            +--------------------+   |
      /              \                         |              |
 (MAX_TOKENS)      (STOP)              [canResumeOnError?]    |
     /                \                    /           \      |
    v                  v                 (Yes)         (No)   |
[Has Token &      [Legitimate Finish]      |             |    |
 Budget?]          - applyUsageOutcome()   v             v    |
    |              - Emit Finished       [SleepFor   [Emit    |
    v              - Exit                Retry]      Error]   |
[ClearSuppressed-                          |             |    |
 StopReason]                               +-------------+----+
[commitLegBoundaryTokens]
    |
    +-----> Loop to [LEG_INIT]
```
