package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.START
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.deny
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.line
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.lines

import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR4, FR8, FR11, NFR-R3 of fix-egress-denial-channel (design D4, D5, D6, D7): what one read of a
 * guard makes of the numbering — the caller's last-read numbers skip what it already returned, a
 * gap is one counted loss marker, two starts keep their own identities, the overflow finding comes
 * from the largest count of a start, and a self-check record is no finding. A loss and an overflow
 * each also write one coded WARN line (NFR-O2): the capture watches it here, and
 * {@link GuardRecordsOperatorLineSpec} asserts it.
 */
class GuardRecordsNumberingSpec extends Specification {

    static final BoxName BOX = BoxNames.name('k1')
    static final String OTHER = 'fedcba9876543210fedcba9876543210'

    def docker = new RecordingDockerCli()
    def records = new GuardRecords(docker)
    def logs = LogCaptureSupport.attach(GuardRecords)

    def cleanup() {
        logs.detach()
    }

    private GuardRecordRead readStreams(String stderr, String stdout = '', GuardLastRead last = GuardLastRead.NONE) {
        docker.onRun = { List<String> args ->
            DockerResult.of(0, stdout, stderr)
        }
        records.read(BOX, last)
    }

    // Scenario: sandbox/sandbox-egress / A gap in the numbering surfaces as a counted loss
    def "FR4: a gap in one start's numbering is one loss marker counting the records between"() {
        when: 'the caller last read number 2, and the read sees 3, then 7, then 10'
        def read = readStreams(lines([deny(3), deny(7), deny(10)]), '', new GuardLastRead([(START): 2L]))

        then:
        read.losses()*.finding()*.message() == [
            'egress denial records lost: 3 record(s) of the guard were not read',
            'egress denial records lost: 2 record(s) of the guard were not read'
        ]
        read.losses()*.finding()*.location() == [BOX.environmentKey()] * 2
        read.losses()[0].finding().details() == "guard start ${START}: after record 3, before record 7".toString()
        read.losses()*.identity() == [null, null]
        read.denials().size() == 3
        read.findings() == read.denials() + read.losses()
    }

    def "FR4: a start the caller never read loses the records below its first number"() {
        when:
        def read = readStreams(lines([deny(5)]))

        then:
        read.losses().size() == 1
        read.losses()[0].finding().message() == 'egress denial records lost: 4 record(s) of the guard were not read'
        read.losses()[0].finding().details() == "guard start ${START}: after record 0, before record 5".toString()
    }

    def "FR11: records at or below the caller's last-read number are not returned again"() {
        when:
        def read = readStreams(lines([deny(1), deny(2), deny(3)]), '', new GuardLastRead([(START): 2L]))

        then:
        read.denials()*.identity()*.event() == ['3']
        read.losses().isEmpty()
        read.lastRead() == new GuardLastRead([(START): 3L])
    }

    // Scenario: sandbox/sandbox-egress / A read that fills its bound reports no loss by its size
    def "FR4: a read as long as its bound with unbroken numbering reports no loss"() {
        when:
        def read = readStreams(lines((1..GuardRecords.TAIL_LINES).collect {
            deny(it)
        }))

        then:
        read.denials().size() == GuardRecords.TAIL_LINES
        read.losses().isEmpty()
        read.findings().size() == GuardRecords.TAIL_LINES
    }

    // Scenario: sandbox/sandbox-egress / A restarted guard's records are not confused with the earlier start's
    def "NFR-R3: two starts that both wrote number one are both read, each with its own identity"() {
        when:
        def read = readStreams(lines([
            deny(1),
            deny(2),
            deny(1, OTHER)
        ]), '', new GuardLastRead([(OTHER): 0L]))

        then:
        read.denials()*.identity() == [
            new DenialIdentity(START, '1'),
            new DenialIdentity(START, '2'),
            new DenialIdentity(OTHER, '1')
        ]
        read.losses().isEmpty()
        read.lastRead() == new GuardLastRead([(START): 2L, (OTHER): 1L])
    }

    // Scenario: sandbox/sandbox-egress / Below the cap no overflow appears
    def "FR8: a read with no overflow record carries each denial and no overflow finding"() {
        when:
        def read = readStreams(lines((1..5).collect { deny(it) }))

        then:
        read.denials().size() == 5
        read.overflows().isEmpty()
    }

    def "FR8: one overflow finding per start, from the largest suppressed count read for it"() {
        given:
        def overflow = { long seq, long count, String start = START ->
            line('overflow', [seq: seq, suppressed: count, start: start])
        }

        when:
        def read = readStreams(lines([
            deny(1),
            overflow(2, 1),
            overflow(3, 8),
            overflow(4, 2),
            overflow(1, 4, OTHER)
        ]))

        then:
        read.overflows()*.finding()*.message() == [
            'egress denials suppressed: at least 8 further denial(s) were refused beyond the guard\'s cap and are not listed',
            'egress denials suppressed: at least 4 further denial(s) were refused beyond the guard\'s cap and are not listed'
        ]
        read.overflows()*.finding()*.location() == [BOX.environmentKey()] * 2
        read.overflows()*.finding()*.details() == [
            "guard start ${START}".toString(),
            "guard start ${OTHER}".toString()
        ]
        read.overflows()*.identity() == [null, null]
        read.denials().size() == 1
        read.findings() == read.denials() + read.overflows()
    }

    def "D6: a selfcheck record is no finding, and the read says it was seen"() {
        when:
        def read = readStreams(lines([
            line('selfcheck', [seq: 1]),
            deny(2)
        ]))

        then:
        read.selfCheckSeen()
        read.denials()*.identity()*.event() == ['2']
        read.findings().size() == 1
    }

    def "D6: a selfcheck record the caller already read is not seen again"() {
        when:
        def read = readStreams(lines([line('selfcheck', [seq: 1])]), '', new GuardLastRead([(START): 1L]))

        then:
        !read.selfCheckSeen()
    }

    def "FR4: the last-read numbers are a copy the caller cannot change and stand at 0 for an unknown start"() {
        given:
        def numbers = [(START): 3L]
        def last = new GuardLastRead(numbers)

        when:
        numbers[START] = 9L

        then:
        last.of(START) == 3L
        last.of(OTHER) == 0L
        GuardLastRead.NONE.numbers().isEmpty()
    }
}
