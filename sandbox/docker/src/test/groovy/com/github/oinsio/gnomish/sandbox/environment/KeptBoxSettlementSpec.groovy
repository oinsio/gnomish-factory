package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.DenialCursor
import com.github.oinsio.gnomish.sandbox.DenialRestoration
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR9, NFR-R4, design D20 of harden-verification-integrity (task 2.4): a resume settles every box an
 * earlier tenure left — stop, the guard read once from the recorded cursor, the salvage in a helper
 * (or none), dispose — and a guard read there is no lost source for the next round box's offer.
 */
class KeptBoxSettlementSpec extends Specification {

    static final String SINCE = '2026-01-01T00:00:00.000000001Z'
    static final String LOG_LINE =
    '2026-01-01T00:00:05.000000000Z GNOMISH-EGRESS-DENY {"kind":"connect","host":"late.example.com","port":443}\n'

    def docker = new RecordingDockerCli()
    def equipment = BoxEquipmentFixture.forBox(docker, 'gnomish/img', ResourceLimits.defaults(), new VirtualClock())
    def ownership = StampFixture.tracked('proj-1', 'k1')
    def link = new BoxGitLink(Path.of('/factory/clone'), { String c, String b -> } as ContainerHarvest)
    DenialRestoration recorded = DenialRestoration.none()
    def settlement = new KeptBoxSettlement(equipment, ownership, 'k1', link, {
        -> recorded
    })
    def old = new BoxName('k1', ObjectRole.MAIN_BOX, 'old1')
    String guardId = 'sha256:kept-guard'

    /** What a command answers when the feature does not say otherwise. */
    Closure<DockerResult> scripted = { List<String> args ->
        def before = ownership.boxesBefore('k1')
        if (args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, before)) {
            return DockerResult.of(0, 'gnomish-box-k1-old1\ngnomish-guard-k1-old1\n', '')
        }
        if (args == DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, before)) {
            return DockerResult.of(0, 'gnomish-vol-k1-old1\n', '')
        }
        if (args == GuardCommands.inspectGuardId(old)) {
            return guardId == null ? DockerResult.of(1, '', 'No such object') : DockerResult.of(0, guardId + '\n', '')
        }
        if (args[0] == 'logs') {
            return logsReadable ? DockerResult.of(0, LOG_LINE, '') : DockerResult.of(1, '', 'No such container')
        }
        DockerResult.of(0, '', '')
    }
    boolean logsReadable = true

    def setup() {
        docker.onRun = { List<String> args -> scripted(args) }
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
            ['inspect', '-f'],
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

    def "D20: a release reads the guard and disposes, with no helper"() {
        when:
        settlement.release()

        then:
        !afterListings().any { it[0] == 'run' }
        afterListings().contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))
        afterListings().any { it[0] == 'logs' }
    }

    // Scenario: sandbox/execution-environment / A reattached box carries the recorded position
    def "FR5, D20: the kept guard is read from the recorded position when the cursor names it"() {
        given:
        recorded = new DenialRestoration(Optional.of(new DenialCursor(cursorSource, SINCE)), [] as Set)

        when:
        settlement.release()

        then:
        afterListings().find {
            it[0] == 'logs'
        } == GuardCommands.guardLogs(old, GuardDenialReads.LOG_TAIL_LINES, since)

        where:
        cursorSource || since
        'sha256:kept-guard' || SINCE
        'sha256:another-guard' || null
    }

    def "D20: what the kept guard holds past the cursor goes to the log, recorded in no round"() {
        given:
        def capture = LogCaptureSupport.attach(KeptBoxSettlement, Level.INFO)
        recorded = new DenialRestoration(Optional.of(new DenialCursor(guardId, SINCE)), identities as Set)

        when:
        settlement.release()

        then:
        def lines = capture.list.findAll {
            it.formattedMessage.contains('past the recorded cursor')
        }
        lines.size() == (logged ? 1 : 0)
        !logged || (lines.first().level == Level.INFO && lines.first().formattedMessage.contains('late.example.com')
                && lines.first().formattedMessage.contains('gnomish-box-k1-old1'))

        cleanup:
        capture.detach()

        where:
        identities || logged
        [] || true
        [
            new DenialIdentity('sha256:kept-guard', '2026-01-01T00:00:05Z')
        ] || false
    }

    def "D20: a guard read here drops its position from the next round box's offer; an unread one keeps it"() {
        given:
        def cursor = new DenialCursor('sha256:kept-guard', SINCE)
        def identity = new DenialIdentity('sha256:kept-guard', '2026-01-01T00:00:01Z')
        recorded = new DenialRestoration(Optional.of(cursor), [identity] as Set)
        logsReadable = readable

        when:
        settlement.release()
        def offer = settlement.offer(recorded)

        then: 'the identities stay either way, so the next box still merges against them'
        offer.position().isPresent() == !readable
        offer.recorded() == [identity] as Set

        where:
        readable << [true, false]
    }

    def "D20: an offer naming no guard read here is handed on unchanged"() {
        given:
        def offer = new DenialRestoration(Optional.of(new DenialCursor('sha256:x', SINCE)), [] as Set)

        expect:
        settlement.offer(offer).is(offer)
        settlement.offer(DenialRestoration.none()) == DenialRestoration.none()
    }

    def "D20: a guard whose id is unreadable is read from its whole tail and marks nothing read"() {
        given:
        guardId = null
        recorded = DenialRestoration.at(new DenialCursor('sha256:kept-guard', SINCE))

        when:
        settlement.release()

        then:
        afterListings().find {
            it[0] == 'logs'
        } == GuardCommands.guardLogs(old, GuardDenialReads.LOG_TAIL_LINES, null)
        settlement.offer(recorded).position().isPresent()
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
