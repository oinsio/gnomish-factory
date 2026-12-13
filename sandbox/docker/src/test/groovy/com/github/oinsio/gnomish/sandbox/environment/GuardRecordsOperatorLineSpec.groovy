package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.START
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.deny
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.line
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.lines

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * NFR-O2 of fix-egress-denial-channel (design D5, D7): a loss and an overflow each reach the factory
 * log as one coded line, written by {@link GuardRecords} itself, so every consumer of a read shares
 * the line and none writes its own. One line per gap, and one per start whose cap was reached.
 */
class GuardRecordsOperatorLineSpec extends Specification {

    static final BoxName BOX = BoxNames.name('k1')
    static final String OTHER = 'fedcba9876543210fedcba9876543210'

    def docker = new RecordingDockerCli()
    def records = new GuardRecords(docker)
    def logs = LogCaptureSupport.attach(GuardRecords)

    def cleanup() {
        logs.detach()
    }

    private void read(String stderr, GuardLastRead last = GuardLastRead.NONE) {
        docker.onRun = { List<String> args ->
            DockerResult.of(0, '', stderr)
        }
        records.read(BOX, last)
    }

    private List<String> warnings(OperatorEvent event) {
        logs.list.findAll {
            it.level == Level.WARN && it.formattedMessage.startsWith(event.head())
        }*.formattedMessage
    }

    // Scenario: sandbox/sandbox-egress / A gap in the numbering surfaces as a counted loss
    def "NFR-O2: each gap writes one coded line naming the box, the start and the count"() {
        when:
        read(lines([deny(3), deny(7), deny(10)]), new GuardLastRead([(START): 2L]))

        then:
        warnings(OperatorEvent.GUARD_DENIAL_RECORDS_LOST) == [
            "${OperatorEvent.GUARD_DENIAL_RECORDS_LOST.head()}3 egress denial record(s) of the guard of ${BOX.environmentKey()}"
            + " were not read (guard start ${START}, after record 3, before record 7); a loss marker on the findings"
            + ' stands for them',
            "${OperatorEvent.GUARD_DENIAL_RECORDS_LOST.head()}2 egress denial record(s) of the guard of ${BOX.environmentKey()}"
            + " were not read (guard start ${START}, after record 7, before record 10); a loss marker on the findings"
            + ' stands for them'
        ]*.toString()
        logs.list.findAll { it.level == Level.WARN }.size() == 2
    }

    def "NFR-O2: unbroken numbering writes no loss line"() {
        when:
        read(lines([deny(3), deny(4)]), new GuardLastRead([(START): 2L]))

        then:
        logs.list.isEmpty()
    }

    // The log half of the scenario "A denial storm is capped and counted"; the cap itself is the addon's (D7).
    def "NFR-O2: each start that reached its cap writes one coded line with its largest count"() {
        when:
        read(lines([
            deny(1),
            line('overflow', [seq: 2, suppressed: 1]),
            line('overflow', [seq: 3, suppressed: 8]),
            line('overflow', [seq: 1, suppressed: 4, start: OTHER])
        ]))

        then:
        warnings(OperatorEvent.GUARD_DENIAL_CAP_REACHED) == [
            "${OperatorEvent.GUARD_DENIAL_CAP_REACHED.head()}the guard of ${BOX.environmentKey()} reached its denial cap"
            + " (guard start ${START}): at least 8 further denial(s) were refused without a record and are not listed"
            + ' in the findings',
            "${OperatorEvent.GUARD_DENIAL_CAP_REACHED.head()}the guard of ${BOX.environmentKey()} reached its denial cap"
            + " (guard start ${OTHER}): at least 4 further denial(s) were refused without a record and are not listed"
            + ' in the findings'
        ]*.toString()
        logs.list.findAll { it.level == Level.WARN }.size() == 2
    }
}
