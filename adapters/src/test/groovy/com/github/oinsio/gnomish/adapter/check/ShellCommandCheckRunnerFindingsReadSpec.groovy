package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Path
import java.time.Duration
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR6, FR12 of bound-subprocess-commands: a run that never produced an exit code is classified
 * from its termination alone, so the findings channel is not touched. A timed-out check's findings
 * file is half-written by construction; an interrupted check's read runs with the interrupt flag
 * still set, and a container environment answers that read with an {@code InterruptedIOException}
 * rather than bytes — so a read taken before classification turns the infrastructure verdict into
 * a thrown exception.
 */
class ShellCommandCheckRunnerFindingsReadSpec extends Specification implements ShellCommandCheckRunnerTestSupport {

    @TempDir
    Path tempDir

    private final List<RecordingEnvironment> environments = []

    private ShellCommandCheckRunner runner(Duration checkTimeout) {
        new ShellCommandCheckRunner(new VirtualClock())
                .withEnvironments(recordingSource())
                .withCheckTimeout(checkTimeout)
    }

    /**
     * A check environment whose {@code readFile} records every path and refuses an interrupted
     * read the way {@code ContainerFileChannel} does — its in-box read is a {@code docker exec}
     * supervised by the shared {@code ProcessSupervisor}, whose wait throws immediately when the
     * calling thread's interrupt flag is already set.
     */
    private CheckEnvironmentSource recordingSource() {
        def host = new HostCheckEnvironmentSource(new VirtualClock(), TestChildEnvironment.hostAllowlist(), TestLaws.empty())
        return { check, workspace ->
            def acquired = host.acquire(check, workspace)
            def environment = new RecordingEnvironment(acquired.environment())
            environments << environment
            new CheckEnvironmentSource.Acquired() {

                        @Override
                        TaskExecutionEnvironment environment() {
                            environment
                        }

                        @Override
                        void close() {
                            acquired.close()
                        }
                    }
        } as CheckEnvironmentSource
    }

    private static class RecordingEnvironment implements TaskExecutionEnvironment {

        @Delegate
        private final TaskExecutionEnvironment delegate

        final List<String> reads = []

        RecordingEnvironment(TaskExecutionEnvironment delegate) {
            this.delegate = delegate
        }

        @Override
        Optional<byte[]> readFile(String path, long sizeCap) {
            reads << path
            if (Thread.currentThread().isInterrupted()) {
                throw new UncheckedIOException(
                new InterruptedIOException("in-box read of $path did not complete: the wait was interrupted"))
            }
            return delegate.readFile(path, sizeCap)
        }
    }

    @Timeout(30)
    def "FR6: an interrupted check stays CannotVerify when the environment refuses an interrupted read"() {
        given: 'the calling thread is already interrupted when the wait starts'
        def check = command('while true; do sleep 1; done')
        def runner = runner(Duration.ofSeconds(30))

        when:
        def outcome = null
        def failure = null
        def worker = Thread.start {
            Thread.currentThread().interrupt()
            try {
                outcome = runner.probe(check, workspace())
            } catch (Throwable t) {
                failure = t
            }
        }
        worker.join()

        then: 'the shutdown resolves as infrastructure, not as a thrown read failure'
        failure == null
        outcome instanceof ShellOutcome.Unanswerable
        (outcome as ShellOutcome.Unanswerable).reason().forLog().toLowerCase().contains('interrupted')
        (outcome as ShellOutcome.Unanswerable).why() == InfrastructureReason.NO_RESULT

        and: 'no findings read was attempted at all'
        environments.every { it.reads.isEmpty() }
    }

    @Timeout(30)
    def "FR12: a timed-out check does not read the findings file it left half-written"() {
        given: 'a command that writes to the findings channel and then never exits'
        def check = command('echo hung-output; echo not-json > "$GNOMISH_FINDINGS_FILE"; while true; do sleep 1; done')

        when:
        def outcome = runner(Duration.ofMillis(300)).probe(check, workspace())

        then:
        outcome instanceof ShellOutcome.TimedOut

        and:
        environments.every { it.reads.isEmpty() }
    }

    def "NFR-R2: a check that chose its own exit code still reads the findings channel"() {
        when:
        def outcome = runner(Duration.ofSeconds(30)).probe(command('exit 3'), workspace())

        then:
        derived(outcome) instanceof Verdict.Fail
        environments.any { !it.reads.isEmpty() }
    }

    // FR5 of migrate-verify-to-executor-contract (D5 second amendment): the file is read on every
    //     exit code but 126 and 127, which are no answer at all.
    def "FR5: exit #code does not read the findings file a command wrote"() {
        given:
        def check = command('echo \'{"findings":[{"message":"x"}]}\' > "$GNOMISH_FINDINGS_FILE"; exit ' + code)

        when:
        def outcome = runner(Duration.ofSeconds(30)).probe(check, workspace())

        then:
        outcome instanceof ShellOutcome.Unanswerable
        environments.every { it.reads.isEmpty() }

        where:
        code << [126, 127]
    }
}
