package com.github.oinsio.gnomish.app.serve

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.OperatorPreconditionRefusals
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.ServePreconditions
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.take.DaemonConditionKind
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.logtext.RepeatSuppressor
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import spock.lang.Specification

/**
 * FR14, UX3 of harden-verification-integrity (design D17; ADR 0019 d.5): the runtime's too little
 * free space is the daemon condition {@code RUNTIME_DISK}. A slot's refusal opens it with the
 * operator's line, which holds the feed; its own recovery probe — the free-space probe asked for no
 * task, through the startup owner — keeps it open while the space stays under the thresholds and
 * closes it once the space is back.
 */
class RuntimeDiskConditionSpec extends Specification {

    private static final Duration IDLE = Duration.ofSeconds(30)
    private static final long GIB = 1024L * 1024 * 1024
    private static final Random NO_JITTER = new Random() {
        double nextDouble() {
            0.0
        }
    }

    private final VirtualClock clock = new VirtualClock()
    private final RepeatSuppressor suppressor = new RepeatSuppressor(clock, Duration.ofDays(1))

    /** The free bytes the runtime reports now, of 100 GiB. */
    private long freeGib = 3
    private final AtomicInteger reads = new AtomicInteger()

    private final RuntimeDiskProbe probe = {
        ->
        reads.incrementAndGet()
        new DiskHeadroom(freeGib * GIB, 100 * GIB, 500_000, 1_000_000, DiskThresholds.DEFAULTS)
    } as RuntimeDiskProbe

    private DaemonConditions conditions() {
        // Only the RUNTIME_DISK arm is reached: the other collaborators of the startup owner stay unset.
        def owner = new ServePreconditions(null, null, null, null, null, probe)
        def rechecks = owner.rechecks(RegisteredCloneFixture.unregistered(Path.of('/srv/gnomish'), Path.of('/src/widgets')),
                new PipelineDefinition('1', new AutonomyLimits(3), []))
        def wiring = { kind ->
            new RemoteOutageWiring(kind.name(), suppressor, Duration.ofHours(1), {}, RemoteOutageLedgerSink.NONE)
        }
        new DaemonConditions(
                new DaemonCondition(ConditionSubject.remote(BaseRefGit.UNWIRED, Path.of('.')), clock, NO_JITTER, IDLE,
                Duration.ofMinutes(10), wiring(DaemonConditionKind.REMOTE)),
                [
                    new DaemonCondition(ConditionSubject.precondition(DaemonConditionKind.RUNTIME_DISK, rechecks), clock,
                    NO_JITTER, IDLE, Duration.ofMinutes(10), wiring(DaemonConditionKind.RUNTIME_DISK))
                ])
    }

    private RuntimeDiskRefusedException refusal() {
        new RuntimeDiskRefusedException(probe.read())
    }

    // Scenario: serve/factory-serve / The condition names what to do
    def "UX3: a slot's refusal opens RUNTIME_DISK with one WARN naming the free and required space and the command"() {
        given:
        def set = conditions()
        def logs = LogCaptureSupport.attach(DaemonCondition)

        when:
        set.report(OperatorPreconditionRefusals.unmet(refusal()).orElseThrow())

        then: 'the feed is held by the condition of its kind'
        set.anyOpen()
        set.openPreconditions() == [
            DaemonConditionKind.RUNTIME_DISK
        ] as Set

        and: 'its own code, and the line carries the space and the command'
        def warn = logs.list.find { it.level == Level.WARN }
        warn.formattedMessage.startsWith(OperatorEvent.CONDITION_RUNTIME_DISK_OPENED.head())
        warn.formattedMessage.contains('3.0 GiB free of 100.0 GiB')
        warn.formattedMessage.contains('10.0 GiB')
        warn.formattedMessage.contains('`docker system df`')

        cleanup:
        logs?.detach()
    }

    // Scenario: serve/factory-serve / The condition clears when space is back
    def "FR14: the probe keeps the condition open while the space stays under, and closes it once the space is back"() {
        given:
        def set = conditions()
        set.report(OperatorPreconditionRefusals.unmet(refusal()).orElseThrow())
        reads.set(0)

        when: 'a probe while the runtime is still full'
        clock.advance(IDLE)
        set.probeDue()

        then:
        reads.get() == 1
        set.anyOpen()

        when: 'the operator freed space'
        freeGib = 40
        clock.advance(IDLE.multipliedBy(4))
        set.probeDue()

        then: 'the condition closes, and the feed may claim again'
        reads.get() == 2
        !set.anyOpen()
    }
}
