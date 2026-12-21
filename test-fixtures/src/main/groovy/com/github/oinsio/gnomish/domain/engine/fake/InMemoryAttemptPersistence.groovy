package com.github.oinsio.gnomish.domain.engine.fake

import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import groovy.transform.Canonical

/**
 * An in-memory {@link AttemptPersistence}: records each {@code persist} call as an
 * {@link Entry} in the public {@link #entries} list, in order. Set {@link #failOnCall}
 * (1-based; 0 = never) to make the Nth persist throw a {@link RuntimeException},
 * driving the Aborted-on-broken-durability tests. Each {@code persistPending} call is recorded in
 * {@link #pending}, and {@link #failPending} makes every such call throw after recording it (design
 * D21 of migrate-verify-to-executor-contract). {@link #lastState} is the last state the fake
 * recorded by any write that did not throw, a lifecycle event {@link InMemoryTaskRun} applied
 * included (design D23 of model-task-run-aggregate), as the production persistence keeps it.
 *
 * <p>Test fake for the add-stage-engine ports; not production code, never
 * PIT-mutated.
 */
class InMemoryAttemptPersistence implements AttemptPersistence {

    /** One recorded persist call. */
    @Canonical
    static class Entry {
        String taskId
        TaskState state
        ToolTrace trace
    }

    /** Every persisted call, in order. */
    final List<Entry> entries = []

    /** 1-based call number that throws; 0 (default) never throws. */
    int failOnCall = 0

    /** Every pending write, in order: the task and the state handed over. */
    final List<Entry> pending = []

    /** When non-null, every {@code persistPending} throws this after recording the call. */
    RuntimeException failPending = null

    /** The last state recorded by a write that did not throw; {@code null} while none was. */
    TaskState lastState = null

    /** Records the state of a lifecycle event {@link InMemoryTaskRun} applied; no round write. */
    void recorded(TaskState state) {
        lastState = state
    }

    @Override
    void persistPending(String taskId, TaskState state) {
        pending << new Entry(taskId, state, null)
        if (failPending != null) {
            throw failPending
        }
        lastState = state
    }

    @Override
    void persist(String taskId, TaskState state, ToolTrace trace) {
        entries << new Entry(taskId, state, trace)
        if (failOnCall> 0 && entries.size() == failOnCall) {
            throw new RuntimeException('persist failed on call ' + failOnCall + ' for task ' + taskId)
        }
        lastState = state
    }
}
