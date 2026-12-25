package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.START
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.deny
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.lines

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR9, NFR-R4, design D20 of harden-verification-integrity (task 2.4): a resume settles every box an
 * earlier tenure left — stop, the guard read once, the salvage in a helper (or none), dispose. FR7,
 * FR12 of fix-egress-denial-channel (design D10, D13; task 3.2): the kept guard is read from its
 * beginning through the one reader, merged by the identities the tip records, and what is left —
 * denials and loss — goes to the log. FR16, FR17 (design D16; task 8.2): every operation stops,
 * reads and merges, and returns {@link KeptGuardDenials}; a box with nothing to record goes at once,
 * a box holding an unreported denial is kept, guard included, until the handle runs.
 */
class KeptBoxSettlementSpec extends Specification {

    static final String UNREPORTED = 'the tip does not record'

    def docker = new RecordingDockerCli()
    def equipment = BoxEquipmentFixture.forBox(docker, 'gnomish/img', ResourceLimits.defaults(), new VirtualClock())
    def ownership = StampFixture.tracked('proj-1', 'k1')
    def link = new BoxGitLink(Path.of('/factory/clone'), { String c, String b -> } as ContainerHarvest)
    Set<DenialIdentity> recorded = [] as Set
    def settlement = new KeptBoxSettlement(equipment, ownership, 'k1', link, {
        -> recorded
    })
    def old = new BoxName('k1', ObjectRole.MAIN_BOX, 'old1')
    String guardLog = lines([deny(1)])

    /** What a command answers when the feature does not say otherwise. */
    Closure<DockerResult> scripted = { List<String> args ->
        def before = ownership.boxesBefore('k1')
        def all = ownership.boxesOf('k1')
        if (args in [before, all].collect {
                    DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, it)
                }) {
            return DockerResult.of(0, 'gnomish-box-k1-old1\ngnomish-guard-k1-old1\n', '')
        }
        if (args in [before, all].collect {
                    DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, it)
                }) {
            return DockerResult.of(0, 'gnomish-vol-k1-old1\n', '')
        }
        if (args[0] == 'logs') {
            return logsReadable ? DockerResult.of(0, '', guardLog) : DockerResult.of(1, '', 'No such container')
        }
        DockerResult.of(0, '', '')
    }
    boolean logsReadable = true
    LogCaptureSupport settled, merged

    def setup() {
        docker.onRun = { List<String> args -> scripted(args) }
        settled = LogCaptureSupport.attach(KeptBoxSettlement, Level.DEBUG)
        merged = LogCaptureSupport.attach(RecordedDenialMerge, Level.INFO)
    }

    def cleanup() {
        settled.detach()
        merged.detach()
    }

    /** The per-box detail line of what the merge left, at DEBUG: the caller carries the denials (D16). */
    private List<String> unreported() {
        settled.list.findAll {
            it.level == Level.DEBUG && it.formattedMessage.contains(UNREPORTED)
        }*.formattedMessage
    }

    private List<List<String>> afterListings() {
        docker.runs.findAll {
            !(it[0] in ['ps', 'volume', 'network'] && it.contains('--format'))
        }
    }

    def "D20: each kept box is stopped, its guard read, salvaged in a helper, then disposed — in that order"() {
        given:
        def order = []
        docker.onRun = { List<String> args ->
            order << args.take(2)
            scripted(args)
        }

        when:
        settlement.salvage('gnomish/k1', {
            order << ['salvage']
            true
        } as KeptWorkSalvage).disposeBoxes()

        then:
        order.findAll {
            !(it[0] in ['ps', 'volume', 'network']) || it == ['volume', 'rm'] || it == ['network', 'rm']
        } == [
            ['stop', 'gnomish-box-k1-old1'],
            ['logs', '--tail'],
            ['run', '-d'],
            ['salvage'],
            ['rm', '-f'],
            ['rm', '-f'],
            ['rm', '-f'],
            ['volume', 'rm'],
            ['network', 'rm']
        ]
    }

    // Scenario: sandbox/sandbox-egress / A kept guard is read without a position
    def "FR12: the kept guard is read from its beginning, narrowed by nothing the tip records"() {
        given:
        guardLog = lines([deny(1), deny(2), deny(3)])
        recorded = Set.of(new DenialIdentity(START, '2'))

        when:
        def left = settlement.release()

        then: 'the two unrecorded denials are handed back'
        left.denials()*.identity() == ['1', '3'].collect {
            new DenialIdentity(START, it)
        }

        when:
        left.disposeBoxes()

        then: 'a release runs no helper, its handle disposes the box, and the guard was read the guard once with no position or source id'
        !afterListings().any { it[0] == 'run' }
        afterListings().contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))
        afterListings().count { it[0] in ['logs', 'inspect'] } == 1
        afterListings().contains(GuardCommands.guardLogs(old, GuardRecords.TAIL_LINES))

        and: 'the recorded denial is dropped by its identity; the two others reach the detail line'
        unreported().size() == 1
        unreported().first().contains('holds 2 finding(s)')
        unreported().first().contains('evil.example.com') && unreported().first().contains('gnomish-box-k1-old1')
    }

    // Scenario: sandbox/sandbox-egress / A fallback re-read records no duplicates
    // Scenario: sandbox/sandbox-egress / A merge that dropped denials says how many
    def "FR12: a kept guard re-read with #recordedSeqs recorded at the tip leaves #left, and the merge says how many"() {
        given:
        guardLog = lines([deny(1), deny(2), deny(3)])
        recorded = recordedSeqs.collect {
            new DenialIdentity(START, it)
        } as Set

        when:
        settlement.release()

        then: 'the merge outcome names both counts'
        merged.list.size() == 1 && merged.list.first().formattedMessage == "re-read of the egress denial log for k1: $outcome"

        and: 'only the unrecorded denials are left, reported once'
        unreported().size() == (left ? 1 : 0)
        !left || unreported().first().contains("holds $left finding(s)")

        where:
        recordedSeqs || outcome || left
        ['1', '3'] || '2 already present, 1 recovered' || 1
        ['1', '2', '3'] || '3 already present, 0 recovered' || 0
    }

    // Scenario: sandbox/sandbox-egress / A kept guard's read counts loss like a live one
    def "FR7: a gap in the kept guard's numbering reaches the log with the denials that read found"() {
        given:
        guardLog = lines([deny(1), deny(4)])

        when:
        settlement.release()

        then: 'two denials and one loss marker counting the two records not read'
        unreported().size() == 1
        unreported().first().contains('holds 3 finding(s)')
        unreported().first().contains('2 record(s) of the guard were not read')
    }

    // Scenario: sandbox/sandbox-egress / An unreadable kept guard does not block the resume
    def "FR16, NFR-R1: an unreadable kept guard records nothing, logs the box it could not read, and its box still goes"() {
        given:
        logsReadable = false
        def unread = LogCaptureSupport.attach(KeptBox, Level.DEBUG)

        when:
        def left = settlement.release()

        then: 'the settlement returns, with no denial and nothing held'
        left.denials().isEmpty()
        unreported().isEmpty()
        afterListings().contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))

        and: 'the box it could not read is named'
        unread.list.any {
            it.formattedMessage.contains('gnomish-box-k1-old1') && it.formattedMessage.contains('unreadable')
        }

        cleanup:
        unread.detach()
    }

    // Scenario: sandbox/sandbox-egress / A kept guard with nothing to record goes with its box
    def "FR16: a kept guard whose denials the tip records goes with its box in #operation, and the handle holds nothing"() {
        given: 'the tip records the guard\'s one denial'
        recorded = Set.of(new DenialIdentity(START, '1'))

        when:
        def left = run(operation)

        then: 'the settlement removes the box itself, guard included'
        left.denials().isEmpty()
        afterListings().contains(GuardCommands.removeGuard(old))
        afterListings().contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))

        when: 'the handle runs'
        docker.runs.clear()
        left.disposeBoxes()

        then: 'it has nothing to dispose'
        docker.runs.isEmpty()

        where:
        operation << [
            'disposeAll',
            'salvage',
            'release'
        ]
    }

    // FR17 of model-task-run-aggregate (design D20): the recorded identities are read only when the
    //     settlement found a box — their read walks the task's history, and no guard needs it
    def "D20: a settlement that finds no box in #operation reads no recorded identity and hands back nothing"() {
        given: 'no box of the key is left'
        int reads = 0
        def empty = new KeptBoxSettlement(equipment, ownership, 'k1', link, {
            ->
            reads++
            recorded
        })
        scripted = { List<String> args -> DockerResult.of(0, '', '') }

        when:
        def left = operation == 'disposeAll' ? empty.disposeAll()
                : operation == 'salvage' ? empty.salvage('gnomish/k1', {
                    true
                } as KeptWorkSalvage)
                : empty.release()

        then:
        reads == 0
        left.denials().isEmpty()

        where:
        operation << [
            'disposeAll',
            'salvage',
            'release'
        ]
    }

    def "FR16, FR17: a box holding an unreported denial survives --discard-work's disposeAll until the handle runs"() {
        expect:
        survivesUntilTheHandle('disposeAll')
    }

    def "FR16, FR17: a box holding an unreported denial survives a settled salvage until the handle runs"() {
        expect:
        survivesUntilTheHandle('salvage')
    }

    def "FR16, FR17: a box holding an unreported denial survives a release until the handle runs"() {
        expect:
        survivesUntilTheHandle('release')
    }

    def "D16: a box whose salvage did not settle stays kept, the handle included, and its denials are still handed back"() {
        when:
        def left = settlement.salvage('gnomish/k1', {
            false
        } as KeptWorkSalvage)
        left.disposeBoxes()

        then:
        left.denials()*.identity() == [
            new DenialIdentity(START, '1')
        ]
        !removed()
    }

    def "D16: a settlement stops and reads every box, holds each that has a denial, and hands back all their denials"() {
        given: 'two kept boxes, each guard holding the first denial of its own start'
        def other = 'fedcba9876543210fedcba9876543210'
        docker.onRun = { List<String> args ->
            if (args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, ownership.boxesOf('k1'))) {
                return DockerResult.of(0, 'gnomish-box-k1-old1\ngnomish-box-k1-old2\n', '')
            }
            if (args[0] == 'logs') {
                return DockerResult.of(0, '', lines([
                    args.last().endsWith('old1') ? deny(1) : deny(1, other)
                ]))
            }
            DockerResult.of(0, '', '')
        }

        when:
        def left = settlement.disposeAll()

        then: 'both are stopped and kept'
        docker.runs.contains(DockerCommands.stop('gnomish-box-k1-old1'))
        docker.runs.contains(DockerCommands.stop('gnomish-box-k1-old2'))
        left.denials()*.identity() == [
            new DenialIdentity(START, '1'),
            new DenialIdentity(other, '1')
        ]
        !docker.runs.any { it.take(2) == ['rm', '-f'] }

        when:
        left.disposeBoxes()

        then: 'the handle disposes both'
        docker.runs.contains(DockerCommands.removeContainer('gnomish-box-k1-old1'))
        docker.runs.contains(DockerCommands.removeContainer('gnomish-box-k1-old2'))
    }

    private KeptGuardDenials run(String operation) {
        switch (operation) {
            case 'disposeAll': return settlement.disposeAll()
            case 'salvage': return settlement.salvage('gnomish/k1', {
                true
            } as KeptWorkSalvage)
            default: return settlement.release()
        }
    }

    /** Whether any object of the kept box was removed (a salvage helper's own removal is not one). */
    private boolean removed() {
        docker.runs.any {
            it in [
                DockerCommands.removeContainer('gnomish-box-k1-old1'),
                GuardCommands.removeGuard(old),
                DockerCommands.removeVolume('gnomish-vol-k1-old1')
            ]
        }
    }

    /** The operation keeps the box, guard included, and hands back the denial; the handle removes it. */
    private boolean survivesUntilTheHandle(String operation) {
        def left = run(operation)
        assert left.denials()*.identity() == [
            new DenialIdentity(START, '1')
        ]
        assert docker.runs.contains(DockerCommands.stop('gnomish-box-k1-old1'))
        assert !removed()
        left.disposeBoxes()
        assert docker.runs.contains(DockerCommands.removeContainer('gnomish-box-k1-old1'))
        assert docker.runs.contains(GuardCommands.removeGuard(old))
        assert docker.runs.contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))
        true
    }

    def "the run's keep stops and --discard-work disposes every box of the key, whoever created it"() {
        given:
        def all = ownership.boxesOf('k1')
        docker.onRun = { List<String> args ->
            DockerResult.of(0, args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, all) ? 'gnomish-box-k1-old1\n' : '', '')
        }

        when:
        settlement.stopAll()
        settlement.disposeAll().disposeBoxes()

        then: 'no tenure is excepted: three listings each, beside the disposal\'s own by the key alone (D22)'
        def judged = ObjectKind.values().collect {
            DockerLifecycleCommands.listStamped(it, new StampSelector('k1', null))
        }
        docker.runs.count { it.contains('--format') && !(it in judged) } == 6
        docker.runs.count { it in judged } == 3
        docker.runs.contains(DockerCommands.stop('gnomish-box-k1-old1'))
        docker.runs.contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))
    }
}
