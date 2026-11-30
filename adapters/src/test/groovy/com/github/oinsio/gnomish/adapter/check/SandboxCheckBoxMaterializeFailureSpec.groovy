package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.ClosedRounds
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.SelfCheckFailedException
import java.util.function.BiFunction
import java.util.function.Function
import spock.lang.Specification

/**
 * FR8, design D11 of harden-verification-integrity; NFR-R1 of add-sandbox-core: a verification box
 * that fails to materialize is disposed before the failure surfaces as {@link
 * CheckEnvironmentUnavailableException} (an infrastructure failure), and the source holds nothing,
 * so the chain's next check tries a box of its own — except a box its own self-check rejected,
 * which is kept as evidence (FR3 of polish-sandbox-forensics).
 */
class SandboxCheckBoxMaterializeFailureSpec extends Specification {

    private static final String SHA = 'a'.repeat(40)
    private static final AttemptKey KEY = new AttemptKey('T-1', 'build', 0)
    private static final BiFunction<String, List<String>, TaskExecutionEnvironment> NO_REQUEST_BOX = {
        String commit, List<String> grant -> throw new IllegalStateException('no request box expected')
    } as BiFunction<String, List<String>, TaskExecutionEnvironment>

    List<TaskExecutionEnvironment> boxes = []

    private SandboxCheckEnvironmentSource source() {
        new SandboxCheckEnvironmentSource(({ String commit ->
            boxes.removeFirst()
        } as Function<String, TaskExecutionEnvironment>), NO_REQUEST_BOX, 'gnomish/t')
    }

    private static Workspace attemptWorkspace() {
        new RecordedAttemptCommitWorkspace(ClosedRounds.at(SHA))
    }

    // FR8, NFR-R1: a failed materialization disposes the half-built box, surfaces as unavailable
    // (an infrastructure failure) and holds nothing, so the next check tries a box of its own.
    def "a failed materialization disposes the box, surfaces as unavailable and holds nothing"() {
        given:
        def broken = Mock(TaskExecutionEnvironment)
        def next = Mock(TaskExecutionEnvironment)
        boxes.addAll([broken, next])
        def checks = source()

        when:
        checks.acquire(VerifyChecks.command('true'), attemptWorkspace())

        then:
        1 * broken.materialize('gnomish/t', SHA) >> {
            throw new RuntimeException('docker died')
        }
        1 * broken.dispose()
        def e = thrown(CheckEnvironmentUnavailableException)
        e.message.contains('could not be materialized')

        when:
        def retried = checks.acquire(VerifyChecks.command('true'), attemptWorkspace())
        checks.chainEnded(KEY)

        then:
        retried.environment().is(next)
        1 * next.dispose()
        0 * broken.dispose()
    }

    // FR3 of polish-sandbox-forensics: the box a self-check rejected IS the evidence, already stopped
    // and kept by the container adapter; the classification is unchanged: still cannot-verify.
    def "FR3: a box rejected by its own self-check is kept, not disposed, and not held"() {
        given:
        def rejected = Mock(TaskExecutionEnvironment)
        boxes << rejected
        def checks = source()

        when:
        checks.acquire(VerifyChecks.command('true'), attemptWorkspace())

        then:
        1 * rejected.materialize('gnomish/t', SHA) >> {
            throw new SelfCheckFailedException('non-root', 'the in-box user is root (uid 0)')
        }
        0 * rejected.dispose()
        def e = thrown(CheckEnvironmentUnavailableException)
        e.message.contains('could not be materialized')
        e.cause instanceof SelfCheckFailedException

        when:
        checks.chainEnded(KEY)

        then:
        0 * rejected.dispose()
    }
}
