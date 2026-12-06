package com.wdtt.client

/** Progress from late parallel workers cannot rewind a live session or clear a failure. */
internal fun advanceGraphiteStartup(state: ConnectionPipelineState, completed: ConnectionStep?, next: ConnectionStep): ConnectionPipelineState {
    if (!state.visible || state.failed != null || state.current == ConnectionStep.DONE) return state
    return state.copy(
        completed = if (completed == null) state.completed else state.completed + completed,
        current = if ((state.current?.order ?: -1) < next.order) next else state.current,
    )
}

/** Bound first usable configuration, not the time needed to fill all eighty workers. */
internal fun graphiteStartupTimeoutMs(step: ConnectionStep): Long = when (step) {
    ConnectionStep.VK, ConnectionStep.DTLS -> 30_000L
    ConnectionStep.WORKERS -> 45_000L
    ConnectionStep.VPN -> 20_000L
    ConnectionStep.RAW -> 25_000L
    else -> 10_000L
}
