package com.jarvis.assistant.automation.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** One planned step of a running automation task. */
data class AgentRunStep(
    val stepId: String,
    val title: String,
    val status: TaskStepStatus,
    val evidence: String = ""
)

/** Authoritative snapshot of the running automation task. */
data class AgentRunState(
    val taskId: String,
    val goal: String,
    val steps: List<AgentRunStep>,
    val currentStepId: String?,
    val processedItems: Set<String> = emptySet(),
    val completionEvidence: Set<AgentTaskEngine.CompletionEvidence> = emptySet(),
    val finalVerificationResult: String? = null,
    val currentStatus: String = AgentTaskEngine.State.RUNNING.name
) {
    val progressPercentage: Int
        get() = if (steps.isEmpty()) 0 else steps.count { it.status == TaskStepStatus.COMPLETED } * 100 / steps.size
}

/**
 * Runs one multi-step automation task: it plans ordered steps, advances a step
 * only when the caller reports verified progress, de-duplicates processed items,
 * supports pause/resume, and refuses to finish until every step is complete and
 * completion evidence was recorded. Nothing advances on an unverified report.
 */
object AgentTaskEngine {

    enum class State { IDLE, RUNNING, PAUSED, OBSERVING, COMPLETED, FAILED }

    enum class CompletionEvidence { END_REACHED, RESULTS_RECORDED, VERIFIED_GOAL, USER_CONFIRMED }

    data class Context(val taskId: String, val goal: String, val steps: List<String>)

    private val _taskState = MutableStateFlow<AgentRunState?>(null)
    val taskState: StateFlow<AgentRunState?> = _taskState.asStateFlow()

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    fun begin(goal: String, runId: String): Context {
        val titles = planFor(goal)
        val steps = titles.mapIndexed { index, title ->
            AgentRunStep(
                stepId = "step-" + (index + 1),
                title = title,
                status = if (index == 0) TaskStepStatus.COMPLETED else TaskStepStatus.PENDING,
                evidence = if (index == 0) "goal understood" else ""
            )
        }
        _taskState.value = AgentRunState(
            taskId = runId,
            goal = goal,
            steps = steps,
            currentStepId = steps.firstOrNull { it.status != TaskStepStatus.COMPLETED }?.stepId
        )
        _state.value = State.RUNNING
        _isPaused.value = false
        return Context(runId, goal, titles)
    }

    /** Only the current step may advance, and only on a verified report. */
    fun completeStepByTitle(title: String, evidence: String, verified: Boolean): Boolean {
        if (!verified) return false
        val current = _taskState.value ?: return false
        if (_isPaused.value) return false
        val step = current.steps.firstOrNull { it.stepId == current.currentStepId } ?: return false
        if (!step.title.equals(title.trim(), ignoreCase = true)) return false
        val updated = current.steps.map {
            if (it.stepId == step.stepId) it.copy(status = TaskStepStatus.COMPLETED, evidence = evidence) else it
        }
        _taskState.value = current.copy(
            steps = updated,
            currentStepId = updated.firstOrNull { it.status != TaskStepStatus.COMPLETED }?.stepId
        )
        return true
    }

    /** Records one processed item; duplicates and unverified reports are rejected. */
    fun markItemProcessed(itemId: String, verified: Boolean): Boolean {
        if (!verified || itemId.isBlank()) return false
        val current = _taskState.value ?: return false
        if (current.processedItems.contains(itemId)) return false
        _taskState.value = current.copy(processedItems = current.processedItems + itemId)
        return true
    }

    fun recordCompletionEvidence(evidence: CompletionEvidence, note: String): Boolean {
        val current = _taskState.value ?: return false
        _taskState.value = current.copy(
            completionEvidence = current.completionEvidence + evidence,
            finalVerificationResult = note.ifBlank { current.finalVerificationResult }
        )
        return true
    }

    fun pauseTask(): Boolean {
        val current = _taskState.value ?: return false
        if (_state.value != State.RUNNING) return false
        _state.value = State.PAUSED
        _isPaused.value = true
        _taskState.value = current.copy(currentStatus = State.PAUSED.name)
        return true
    }

    fun resumeTask(): Boolean {
        val current = _taskState.value ?: return false
        if (!_isPaused.value) return false
        _state.value = State.OBSERVING
        _isPaused.value = false
        _taskState.value = current.copy(currentStatus = State.OBSERVING.name)
        return true
    }

    fun finish(state: State): Boolean {
        val current = _taskState.value ?: return false
        if (state != State.COMPLETED) {
            _state.value = state
            _isPaused.value = false
            _taskState.value = current.copy(currentStatus = state.name)
            return true
        }
        val allDone = current.steps.all { it.status == TaskStepStatus.COMPLETED }
        if (!allDone || current.completionEvidence.isEmpty()) return false
        _state.value = State.COMPLETED
        _isPaused.value = false
        _taskState.value = current.copy(currentStatus = State.COMPLETED.name)
        return true
    }

    fun reset() {
        _taskState.value = null
        _state.value = State.IDLE
        _isPaused.value = false
    }

    private fun planFor(goal: String): List<String> {
        val lower = goal.lowercase(Locale.ROOT)
        return when {
            lower.contains("instagram") -> listOf(
                "Understand goal",
                "Open Instagram",
                "Navigate to liked content",
                "Observe and process matching items",
                "Scroll and wait for more items",
                "Verify list end and results"
            )
            lower.contains("spotify") -> listOf(
                "Understand goal",
                "Open Spotify",
                "Search for the requested track",
                "Select one unique match",
                "Verify playback"
            )
            lower.contains("youtube") -> listOf(
                "Understand goal",
                "Open YouTube",
                "Open the target video or search results",
                "Act on the matching items",
                "Verify the result on screen"
            )
            lower.contains("apk") || lower.contains("code") || lower.contains("build") -> listOf(
                "Understand goal",
                "Read the current project state",
                "Prepare the change",
                "Apply the change",
                "Verify the build"
            )
            else -> listOf(
                "Understand goal",
                "Check what the device allows",
                "Perform the steps",
                "Verify the result"
            )
        }
    }
}
