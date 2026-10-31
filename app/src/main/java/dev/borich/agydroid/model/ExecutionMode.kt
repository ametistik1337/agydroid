package dev.borich.agydroid.model

enum class ExecutionMode(val id: String, val badgeText: String, val label: String) {
    AUTO("auto", "AUTO", "Авто"),
    PLAN("plan", "PLAN", "План"),
    ACCEPT_EDITS("accept-edits", "EDIT", "Подтверждение")
}
