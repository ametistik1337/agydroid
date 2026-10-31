# Dispatch: Milestone 2 Explorer 3 (Tool Approval UI & ViewModel Gate Binding)

## Objective
Analyze and detail interactive tool approval UI and ViewModel wiring:
1. `ToolStatus` additions in `Models.kt`:
   - Add `AWAITING_APPROVAL` and `REJECTED` to `enum class ToolStatus`.
2. `ToolCard.kt` UI updates:
   - When `tool.status == ToolStatus.AWAITING_APPROVAL`:
     - Display an attention indicator (GeminiAmber outline / pulse).
     - Show action buttons: "Approve" (Accent background, onAccent text) and "Reject" (Danger text / surfaceVariant bg).
     - On tap, invoke `onApprove(tool)` or `onReject(tool)`.
3. `ChatViewModel.kt` Gate Binding:
   - Implement `ToolApprovalGate` using `ConcurrentHashMap<String, CompletableDeferred<Boolean>>`.
   - Provide `approveToolCall(toolCallId: String)` and `rejectToolCall(toolCallId: String)`.
   - When user clicks Approve/Reject in `ToolCard`, update tool status in UI and complete the deferred coroutine to resume `NativeAgentEngine`.
   - Wire `setExecutionMode(mode)` to persist in current session.

## Mandatory Reading
- ORIGINAL_REQUEST.md: /home/ametist1337/projects/agydroid/.agents/teamwork/ORIGINAL_REQUEST.md
- PROJECT.md: /home/ametist1337/projects/agydroid/PROJECT.md
- Existing tests: `app/src/test/java/dev/borich/agydroid/tier1/ExecutionModeFeatureTest.kt`

## Scope & Boundaries
- READ-ONLY. Do not modify implementation files.
- Provide exact code snippets and integration details.
- Write handoff report to `/home/ametist1337/projects/agydroid/.agents/teamwork/explorer_m2_3/handoff.md`.


## 2026-10-31T09:33:13Z
[Message] sender=251672ba-1d6f-4660-91c1-cc74726c7240
Context: Explorer M2-3 status check
Content: Explorer M2-1 and Explorer M2-2 have completed and delivered their handoffs. Please wrap up your findings on ToolCard interactive UI, ToolStatus states, and ChatViewModel ToolApprovalGate binding, deliver handoff.md, and send your report.
Action: Deliver handoff.md and notify parent.
