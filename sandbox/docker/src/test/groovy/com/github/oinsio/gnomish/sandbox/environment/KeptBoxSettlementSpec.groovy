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
 * denials and loss — goes to the log.
 */
class KeptBoxSettlementSpec extends Specification {

    static final String UNREPORTED = 'no recorded round reports'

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
        if (args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, before)) {
            return DockerResult.of(0, 'gnomish-box-k1-old1\ngnomish-guard-k1-old1\n', '')
        }
        if (args == DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, before)) {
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
        settled = LogCaptureSupport.attach(KeptBoxSettlement, Level.INFO)
        merged = LogCaptureSupport.attach(RecordedDenialMerge, Level.INFO)
    }

    def cleanup() {
        settled.detach()
        merged.detach()
    }

    private List<String> unreported() {
        settled.list*.formattedMessage.findAll { it.contains(UNREPORTED) }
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
        } as KeptWorkSalvage)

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
        settlement.release()

        then: 'a release runs no helper, disposes the box, and reads the guard once with no position or source id'
        !afterListings().any { it[0] == 'run' }
        afterListings().contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))
        afterListings().count { it[0] in ['logs', 'inspect'] } == 1
        afterListings().contains(GuardCommands.guardLogs(old, GuardRecords.TAIL_LINES))

        and: 'the recorded denial is dropped by its identity; the two others reach the log'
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

    def "NFR-R1: an unreadable kept guard reports nothing unreported, and its box is still disposed"() {
        given:
        logsReadable = false

        when:
        settlement.release()

        then:
        unreported().isEmpty()
        afterListings().contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))
    }

    def "the run's keep stops and --discard-work disposes every box of the key, whoever created it"() {
        given:
        def all = ownership.boxesOf('k1')
        docker.onRun = { List<String> args ->
            DockerResult.of(0, args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, all) ? 'gnomish-box-k1-old1\n' : '', '')
        }

        when:
        settlement.stopAll()
        settlement.disposeAll()

        then: 'no tenure is excepted: three listings each'
        docker.runs.count { it.contains('--format') } == 6
        docker.runs.contains(DockerCommands.stop('gnomish-box-k1-old1'))
        docker.runs.contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))
    }
}
