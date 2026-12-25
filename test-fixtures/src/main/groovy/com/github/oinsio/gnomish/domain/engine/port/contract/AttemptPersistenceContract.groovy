package com.github.oinsio.gnomish.domain.engine.port.contract

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import groovy.transform.ImmutableOptions
import java.time.Instant
import spock.lang.Specification

/**
 * Abstract port contract for
 * {@link com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence}: the
 * durability guarantees the engine relies on from ANY persistence adapter it calls
 * after every executed round. This is a VOID "sink" port — {@code persist} returns
 * nothing — so what was retained lives inside the adapter (an in-memory list, a git
 * commit, a database row). The suite persists a representative sequence of rounds and
 * delegates "what did the adapter retain?" to the {@link #retained} hook a concrete
 * subclass implements per its own storage, mapping it onto the suite-local
 * {@code PersistedEntry} triple. The production in-memory persistence (§7.10)
 * subclasses this SAME suite through that hook.
 *
 * <p>The engine-side behaviour that a THROWN persist turns the run into {@code Aborted}
 * (ordering / abort) is the engine's obligation, covered by engine specs, NOT the
 * port's own contract — it is deliberately not re-tested here.
 *
 * <p>FR14 of add-manual-run: interactive and real adapters pass the same
 * port-contract suites as the fakes (metric M2). Underlying obligations come from
 * FR11 of add-stage-engine.
 */
abstract class AttemptPersistenceContract extends Specification implements PortContractSupport {

    /**
     * The persisted triple, adapter-agnostic, compared by value.
     *
     * <p>{@code @ImmutableOptions}: both component types are Java records that copy their own
     * collections defensively ({@code List.copyOf} in the compact constructor), so they are
     * immutable — but a Groovy record only treats a type as immutable if it is on Groovy's own
     * known list or named here, and otherwise reports the component as mutable.
     */
    @ImmutableOptions(knownImmutableClasses = [TaskState, ToolTrace])
    static record PersistedEntry(String taskId, TaskState state, ToolTrace trace) {}

    /**
     * The arrangement seam: build the persistence-under-test, ready to accept persists;
     * or return {@link Optional#empty} to declare it unproducible. The in-memory and
     * production adapters always produce, so no row is skipped for them.
     *
     * @return the persistence adapter under test, or empty when unproducible
     */
    protected abstract Optional<?> arrange()

    /**
     * The observation hook: return, in persist order, what the arranged {@code adapter}
     * durably retained, each mapped onto the suite-local {@link PersistedEntry}. An
     * in-memory fake maps its entry list; a git adapter would map its commits. This is
     * the per-storage seam §7.10 reuses.
     *
     * @param adapter the adapter arranged by {@link #arrange}
     * @return the retained triples, in the order they were persisted
     */
    protected abstract List<PersistedEntry> retained(Object adapter)

    /** Three successive rounds of a task, each a distinct (taskId, state, trace). */
    static List<PersistedEntry> threeRounds() {
        def key = { int round -> new AttemptKey('TASK-1', 'build', round) }
        def record = { int round ->
            AttemptRecords.identified('TASK-1', 'build', AttemptRecords.TOKEN, round, AttemptRecord.Result.QUALITY_FAILURE,
            Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
        }
        // Each state ends with the round its persist records, as every round writer hands it over.
        def s0 = StartStates.at('build').recordQualityFailure(record(0), ExecutorVersions.none())
        def s1 = s0.recordQualityFailure(record(1), ExecutorVersions.none())
        def s2 = s1.recordQualityFailure(record(2), ExecutorVersions.none())
        [
            new PersistedEntry('TASK-1', s0, new ToolTrace(key(0), [])),
            new PersistedEntry('TASK-1', s1, new ToolTrace(key(1), [])),
            new PersistedEntry('TASK-1', s2, new ToolTrace(key(2), [])),
        ]
    }

    private Object persistAll(List<PersistedEntry> rounds) {
        def adapter = arrange()
        assumeProducible(adapter, 'AttemptPersistence', 'persistence')
        rounds.each {
            adapter.get().persist(it.taskId(), it.state(), it.trace())
        }
        adapter.get()
    }

    // FR14: successive persists across rounds accumulate rather than clobber (FR11)
    def "successive persists accumulate one retained entry per round"() {
        given: 'three successive rounds of a task'
        def rounds = threeRounds()

        when: 'each round is persisted in turn'
        def adapter = persistAll(rounds)

        then: 'all three are retained, none clobbered'
        retained(adapter).size() == rounds.size()
    }

    // FR14: the retained (taskId, state, trace) equal the inputs, by value (FR11)
    def "the retained entries equal the inputs by value, in persist order"() {
        given: 'three successive rounds of a task'
        def rounds = threeRounds()

        when: 'they are persisted'
        def adapter = persistAll(rounds)

        then: 'each retained triple equals the one handed in, in order'
        retained(adapter) == rounds
    }
}
