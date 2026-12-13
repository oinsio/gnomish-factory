package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.START
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.deny
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.line
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.lines

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR4, FR7, FR8, NFR-O1, NFR-R1 of fix-egress-denial-channel (design D1, D5, D7, D13): the one read
 * of a box's guard — the record stream is the log's standard-error half, loss is a gap in a start's
 * numbering, the overflow finding comes from the largest count, and an unreadable log degrades to
 * an empty answer that keeps the caller's position. Daemon-free over the recording docker fake.
 */
class GuardRecordsSpec extends Specification {

    static final BoxName BOX = BoxNames.name('k1')

    def docker = new RecordingDockerCli()
    def records = new GuardRecords(docker)

    private GuardRecordRead readStreams(String stderr, String stdout = '', GuardLastRead last = GuardLastRead.NONE) {
        docker.onRun = { List<String> args ->
            DockerResult.of(0, stdout, stderr)
        }
        records.read(BOX, last)
    }

    def "FR7: denials are read from the standard-error half, each with its (start, seq) identity"() {
        when:
        def read = readStreams(lines([deny(1), deny(2)]))

        then:
        read.denials()*.identity() == [
            new DenialIdentity(START, '1'),
            new DenialIdentity(START, '2')
        ]
        read.denials()[0].finding().message() == 'egress denied: evil.example.com:80'
        read.losses().isEmpty()
        read.overflows().isEmpty()
        !read.selfCheckSeen()
        read.failure() == null
        read.lastRead() == new GuardLastRead([(START): 2L])
        read.findings() == read.denials()
    }

    // FR3 of fix-egress-denial-channel: identity comes from the writer's numbering, never from the
    //     finding's content, because repeats ARE the signal
    // Scenario: sandbox/sandbox-egress / Repeated denials to the same destination are counted, not collapsed
    def "FR3: two denials to one destination are two denials with distinct identities"() {
        when:
        def read = readStreams(lines([deny(1), deny(2)]))

        then:
        read.denials().size() == 2
        read.denials()[0].finding() == read.denials()[1].finding()
        read.denials()[0].identity() != read.denials()[1].identity()
    }

    // Scenario: sandbox/sandbox-egress / The guard process's own output is never a record
    def "FR1: a complete record text on the guard process's own output yields no finding"() {
        given: 'a mitmdump line holding a whole record, and the verbatim record alone, on standard output'
        def stdout = lines([
            "127.0.0.1:5000: GET ${deny(1)}".toString(),
            deny(2)
        ])

        when:
        def read = readStreams('', stdout)

        then:
        read.findings().isEmpty()
        read.lastRead() == GuardLastRead.NONE
    }

    // Scenario: sandbox/sandbox-egress / Dropped lines are reported once per read
    // Scenario: sandbox/sandbox-egress / A record of an unknown type is dropped and counted
    def "NFR-O1: the lines a read drops are reported in one aggregate line naming the box and the count"() {
        given:
        def logs = LogCaptureSupport.attach(GuardDenialDrops)
        def gapLogs = LogCaptureSupport.attach(GuardRecords)
        def stream = lines([
            'Traceback (most recent call last):',
            deny(1),
            "x${deny(2)}".toString(),
            line('allow', [seq: 3]),
            '',
            deny(4)
        ])

        when:
        def read = readStreams(stream)

        then:
        read.denials()*.identity()*.event() == ['1', '4']
        def warnings = logs.list.findAll { it.level == Level.WARN }
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.GUARD_DENIAL_EVENTS_DROPPED.head())
        warnings[0].formattedMessage.contains('dropped 3 ')
        warnings[0].formattedMessage.contains('not a guard record')
        warnings[0].formattedMessage.contains(BOX.environmentKey())
        and: 'the two numbered records it dropped are also a gap, counted on their own coded line (NFR-O2)'
        gapLogs.list*.formattedMessage.every {
            it.startsWith(OperatorEvent.GUARD_DENIAL_RECORDS_LOST.head())
        }
        gapLogs.list.size() == 1

        cleanup:
        logs.detach()
        gapLogs.detach()
    }

    def "NFR-O1: a read that drops nothing writes no line, blank lines included"() {
        given:
        def logs = LogCaptureSupport.attach(GuardDenialDrops)

        when:
        readStreams('\n\n' + lines([deny(1)]) + '\n')

        then:
        logs.list.isEmpty()

        cleanup:
        logs.detach()
    }

    // Scenario: sandbox/sandbox-egress / The read stays bounded by the tail cap
    def "NFR-C1: the read is one docker logs call bounded by the tail cap, with no timestamp and no position"() {
        when:
        readStreams('')

        then:
        docker.runs == [
            GuardCommands.guardLogs(BOX, 1000)
        ]
        GuardRecords.TAIL_LINES == 1000
    }

    def "NFR-R1: an unreachable daemon answers nothing found, the caller's position, and the cause"() {
        given:
        def outage = new DockerUnavailableException('daemon gone', (Throwable) null)
        docker.onRun = { List<String> args -> throw outage }
        def last = new GuardLastRead([(START): 4L])

        when:
        def read = records.read(BOX, last)

        then:
        read.findings().isEmpty()
        !read.selfCheckSeen()
        read.lastRead() == last
        read.failure() == new GuardLogFailure.Unreachable(outage)
    }

    def "NFR-R1: a refused command answers nothing found, the caller's position, and docker's words"() {
        given:
        docker.onRun = { List<String> args ->
            DockerResult.of(1, deny(1), 'Error: No such container')
        }
        def last = new GuardLastRead([(START): 4L])

        when:
        def read = records.read(BOX, last)

        then:
        read.findings().isEmpty()
        read.lastRead() == last
        read.failure() instanceof GuardLogFailure.Refused
        (read.failure() as GuardLogFailure.Refused).stderr().forLog() == 'Error: No such container'
    }
}
