package com.github.oinsio.gnomish.sandbox.environment

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import spock.lang.Specification

/**
 * {@code lock-scope.md}: what {@link GuardDenialReads}'s monitor may and may not be held across.
 * {@link GuardDenialReads#read} drives a {@code docker logs} subprocess through {@link
 * GuardRecords}, bounded by {@code factory.docker-command-timeout} (five minutes by default), so it
 * runs with the monitor released, and the numbers a blocked read returns are still kept once it
 * ends.
 *
 * <p>Real threads and a docker fake that blocks on a latch, since the property under test is
 * exactly the one a single-threaded spec cannot see. FR11 of fix-egress-denial-channel.
 */
class GuardDenialReadsConcurrencySpec extends Specification {

    private static final long PROMPTLY_SECONDS = 2
    private static final long GENEROUSLY_SECONDS = 30

    private CountDownLatch logsEntered = new CountDownLatch(1)
    private CountDownLatch releaseLogs = new CountDownLatch(1)

    /** A docker fake standing in for a wedged `docker logs`: it blocks only on the logs argv. */
    private RecordingDockerCli blockingOnLogsRead() {
        def docker = new RecordingDockerCli()
        docker.onRun = { List<String> args ->
            if (args == GuardCommands.guardLogs(BoxNames.name('k1'), GuardRecords.TAIL_LINES)) {
                logsEntered.countDown()
                releaseLogs.await(GENEROUSLY_SECONDS, TimeUnit.SECONDS)
                return DockerResult.of(0, '', GuardRecordLines.lines([GuardRecordLines.deny(1)]))
            }
            DockerResult.of(0, '', '')
        }
        docker
    }

    // lock-scope.md, phase three: the numbers the blocked read returns are kept once it ends.
    def "FR11: the read that was in flight still keeps its last-read numbers"() {
        given:
        def reads = new GuardDenialReads(blockingOnLogsRead(), BoxNames.minted('k1'))
        def first = null

        when: 'a blocked read is released and finishes'
        def reader = Thread.ofPlatform().start { first = reads.read() }
        logsEntered.await(GENEROUSLY_SECONDS, TimeUnit.SECONDS)
        releaseLogs.countDown()
        reader.join()

        then: 'it returned its record, and a second read of the same log returns nothing again'
        first.size() == 1
        reads.read() == []
    }
}
