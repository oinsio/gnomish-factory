package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.line
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.lines

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.serveobservability.InstanceInfo
import com.github.oinsio.gnomish.serveobservability.ObservabilityPaths
import com.github.oinsio.gnomish.serveobservability.json.LedgerJsonMapper
import com.github.oinsio.gnomish.serveobservability.writer.LedgerAppender
import com.github.oinsio.gnomish.serveobservability.writer.RotatingLedgerAppender
import com.github.oinsio.gnomish.serveobservability.writer.SweepLedgerWriter
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneOffset
import spock.lang.TempDir

/**
 * Design D17 of fix-egress-denial-channel (FR18, NFR-O3, NFR-S4, NFR-R5; task 8.6): before the
 * sweep or the aged reaper removes a guard — the guard itself by its own name, or the guard of every
 * box of a key whose triple is disposed — it reads the guard through {@link GuardRecords}, writes
 * one coded WARN when the guard held denials, and hands the count to the removal's ledger line;
 * a guard it cannot read is one DEBUG line and is removed all the same.
 */
class SandboxLifecycleGuardReadSpec extends SandboxLifecycleDecisionSpecBase {

    @TempDir
    Path serveDir

    /** What happened, in order: each docker verb and the key-triple dispose. */
    def events = []
    /** The guard logs by guard name; a guard not listed is refused, as a missing container is. */
    Map<String, DockerResult> guardLogs = [:]
    /** What the container listing of a key's stamp answers, by key. */
    Map<String, String> listed = [:]

    def setup() {
        disposal.disposeEach(_) >> { String key ->
            events << "dispose ${key}".toString()
            [Disposal.GONE]
        }
        docker.onRun = { List<String> args ->
            events << args[0]
            if (args[0] == 'logs') {
                return guardLogs[args.last()] ?: DockerResult.of(1, '', 'Error: No such container: ' + args.last())
            }
            def key = listed.keySet().find {
                args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, new StampSelector(it, null))
            }
            if (key != null) {
                return DockerResult.of(0, listed[key], '')
            }
            args.contains('inspect') ? DockerResult.of(1, '', 'No such object') : DockerResult.of(0, '', '')
        }
    }

    private static DockerResult denials(String... hosts) {
        DockerResult.of(0, '', lines(hosts.toList().withIndex(1).collect { host, seq ->
            line('deny', [seq: seq, host: host])
        }))
    }

    private static List<String> coded(LogCaptureSupport capture) {
        capture.list.findAll {
            it.level == Level.WARN && it.formattedMessage.startsWith(OperatorEvent.SWEPT_GUARD_HELD_DENIALS.head())
        }*.formattedMessage
    }

    // Scenario: sandbox/sandbox-lifecycle / An aged kept box's denials are reported before it is removed
    def "the aged reaper reads a kept round box's guard, reports its two denials, and disposes it after"() {
        given:
        listed['k1'] = 'gnomish-box-k1-a1\ngnomish-guard-k1-a1\n'
        guardLogs['gnomish-guard-k1-a1'] = denials('a.example', 'b.example')
        def capture = LogCaptureSupport.attach(SweptGuardRead)

        when:
        decision.decideContainer(obj('gnomish-box-k1-a1'), cls('k1', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED),
                stopped(OLD, OLD), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.DISPOSED_AGED
        ]
        verdicts[0].guardDenials() == 2
        events.indexOf('logs') <events.indexOf('dispose k1')

        and: 'one warning names the guard, the task key, the number and the destinations'
        def warning = coded(capture)
        warning.size() == 1
        [
            'gnomish-guard-k1-a1',
            'task k1',
            ' 2 ',
            'a.example',
            'b.example'
        ].every {
            warning[0].contains(it)
        }

        cleanup:
        capture?.detach()
    }

    // Scenario: sandbox/sandbox-lifecycle / A guard with no denial is removed quietly
    def "a guard that held no denial is removed with no warning and a count of zero"() {
        given:
        guardLogs['gnomish-guard-k1-a1'] = DockerResult.of(0, '', lines([line('selfcheck', [seq: 1])]))
        def capture = LogCaptureSupport.attach(SweptGuardRead)

        when:
        decision.decideContainer(obj('gnomish-guard-k1-a1'), cls('k1', ObjectRole.GUARD, OwnershipMode.TRACKED),
                running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE
        ]
        verdicts[0].guardDenials() == 0
        events == ['logs', 'rm']
        coded(capture).isEmpty()

        cleanup:
        capture?.detach()
    }

    // Scenario: sandbox/sandbox-lifecycle / An unreadable guard does not block the removal
    def "a guard whose log is refused, or whose name names no box, is removed unread with one DEBUG line"() {
        given:
        def capture = LogCaptureSupport.attach(SweptGuardRead, Level.DEBUG)

        when:
        decision.decideContainer(obj(name), cls('k1', ObjectRole.GUARD, OwnershipMode.TRACKED),
                running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts*.category() == [
            SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE
        ]
        verdicts[0].guardDenials() == null
        events.last() == 'rm'
        capture.list*.level == [Level.DEBUG]
        capture.list[0].formattedMessage.contains("the guard ${name} is removed unread")

        cleanup:
        capture?.detach()

        where:
        name << [
            'gnomish-guard-k1-a1',
            'gnomish-guard-k1',
            // the name of another object of a box of the key is no guard's name
            'gnomish-box-k1-a1'
        ]
    }

    def "a runtime that cannot be reached for the read leaves the guard unread and still removed"() {
        given:
        def runs = docker.onRun
        docker.onRun = { List<String> args ->
            if (args[0] == 'logs') {
                throw new DockerUnavailableException('daemon gone', null as Throwable)
            }
            runs(args)
        }
        def capture = LogCaptureSupport.attach(SweptGuardRead, Level.DEBUG)

        when:
        decision.decideContainer(obj('gnomish-guard-k1-a1'), cls('k1', ObjectRole.GUARD, OwnershipMode.TRACKED),
                running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE
        verdicts[0].guardDenials() == null
        events == ['rm']
        capture.list*.level == [Level.DEBUG]
        capture.list[0].throwableProxy != null

        cleanup:
        capture?.detach()
    }

    // Scenario: sandbox/sandbox-lifecycle / An orphaned check box's guard is read too
    def "the guard of an orphaned #role box is read and reported like a round box's"() {
        given:
        guardLogs["gnomish-guard-k1${suffix}-a1".toString()] = denials('c.example')
        def capture = LogCaptureSupport.attach(SweptGuardRead)

        when:
        decision.decideContainer(obj("gnomish-guard-k1${suffix}-a1".toString()),
                cls("k1${suffix}".toString(), ObjectRole.GUARD, OwnershipMode.TRACKED, 'k1'),
                running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].guardDenials() == 1
        events == ['logs', 'rm']
        coded(capture).size() == 1
        coded(capture)[0].contains('task k1 ')
        coded(capture)[0].contains('c.example')

        cleanup:
        capture?.detach()

        where:
        role | suffix
        'judge' | ObjectRoleClassifier.JUDGE_SUFFIX
        'verification' | ObjectRoleClassifier.VERIFICATION_SUFFIX
    }

    def "a judge box disposed by its key triple reads the guard of every box of that key, counted together"() {
        given:
        listed['k1-j'] = 'gnomish-box-k1-j-a1\ngnomish-guard-k1-j-a1\ngnomish-guard-k1-j-b2\n'
        guardLogs['gnomish-guard-k1-j-a1'] = denials('a.example')
        guardLogs['gnomish-guard-k1-j-b2'] = denials('b.example', 'c.example')
        def capture = LogCaptureSupport.attach(SweptGuardRead)

        when:
        decision.decideContainer(obj('gnomish-box-k1-j-a1'), cls('k1-j', ObjectRole.JUDGE, OwnershipMode.TRACKED, 'k1'),
                running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].guardDenials() == 3
        events.lastIndexOf('logs') <events.indexOf('dispose k1-j')
        coded(capture).size() == 2

        cleanup:
        capture?.detach()
    }

    def "a removal that takes no guard reads none and carries no count: #role"() {
        when:
        decision.decideContainer(obj('gnomish-x-k1-a1'), cls('k1', role, OwnershipMode.TRACKED),
                running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE
        verdicts[0].guardDenials() == null
        events == ['rm']

        where:
        role << [
            ObjectRole.SEED_HELPER,
            ObjectRole.SALVAGE_HELPER,
            ObjectRole.PROBE
        ]
    }

    // Scenario: observability/serve-observability / A removal that found denials carries their count
    // Scenario: observability/serve-observability / A removal that read no guard carries no count
    def "the removal's ledger line, written by the real writer, carries the count and no host name"() {
        given:
        guardLogs['gnomish-guard-k1-a1'] = held
        def ledger = new SweepLedgerWriter(
                new RotatingLedgerAppender(
                        new LedgerAppender(serveDir.resolveSibling('placeholder'), new LedgerJsonMapper()),
                        serveDir, new VirtualClock(NOW)),
                new InstanceInfo('gnome-1', 'host1', '1.0.0'), new VirtualClock(NOW))
        def sweep = new SandboxLifecycleDecision(docker, disposal, ledger)

        when:
        sweep.decideContainer(obj('gnomish-guard-k1-a1'), cls('k1', ObjectRole.GUARD, OwnershipMode.TRACKED),
                running(), UNOWNED, NOW, THRESHOLDS, NO_BOXES)
        def written = Files.readAllLines(ObservabilityPaths.ledgerFile(serveDir, LocalDate.ofInstant(NOW, ZoneOffset.UTC)))

        then:
        written.size() == 1
        written[0].contains('"type":"sweepAction"')
        written[0].contains('"guardDenials"') == (count != null)
        count == null || written[0].contains(""""guardDenials":${count}""")
        !written[0].contains('example')

        where:
        held || count
        denials('a.example', 'b.example') || 2
        DockerResult.of(1, '', 'No such container') || null
    }
}
