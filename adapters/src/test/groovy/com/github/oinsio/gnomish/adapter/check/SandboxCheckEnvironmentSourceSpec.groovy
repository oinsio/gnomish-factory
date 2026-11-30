package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.ClosedRounds
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.file.Path
import java.util.function.BiFunction
import java.util.function.Function
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, design D11 of harden-verification-integrity: every command check of an attempt runs, in
 * declaration order, in one verification box created from the attempt commit — whatever its
 * {@code verify-in} key says, the key's removal being task 4.4 — held by the source across the
 * chain: a check's close leaves it, the engine's report that the chain ended disposes it, and the
 * next chain gets a new one; a check without an attempt-commit workspace refuses fail-closed. A
 * failed materialization is {@link SandboxCheckBoxMaterializeFailureSpec}'s.
 */
class SandboxCheckEnvironmentSourceSpec extends Specification {

    private static final String SHA = 'a'.repeat(40)
    private static final String NEXT_SHA = 'b'.repeat(40)
    private static final AttemptKey KEY = new AttemptKey('T-1', 'build', 0)

    @TempDir
    Path tempDir

    List<String> createdFor = []
    List<TaskExecutionEnvironment> boxes = []

    private SandboxCheckEnvironmentSource source() {
        new SandboxCheckEnvironmentSource(({ String commit ->
            createdFor << commit
            boxes.removeFirst()
        } as Function<String, TaskExecutionEnvironment>), NO_REQUEST_BOX, 'gnomish/t')
    }

    private static final BiFunction<String, List<String>, TaskExecutionEnvironment> NO_REQUEST_BOX = { String commit, List<String> grant ->
        throw new IllegalStateException('no request box expected')
    } as BiFunction<String, List<String>, TaskExecutionEnvironment>

    private static Workspace attemptWorkspace(String sha = SHA) {
        new RecordedAttemptCommitWorkspace(ClosedRounds.at(sha))
    }

    // Scenario: git/git-task-persistence / Every check reads the attempt commit its own way
    // Scenario: sandbox/execution-environment / fresh-box verification proves branch self-sufficiency
    def "FR8: a command check runs in a verification box created and materialized at the attempt commit, whatever its verify-in"() {
        given:
        def box = Mock(TaskExecutionEnvironment)
        boxes << box

        when:
        def acquired = source().acquire(VerifyChecks.command('true', verifyIn), attemptWorkspace())

        then:
        1 * box.materialize('gnomish/t', SHA)
        acquired.environment().is(box)
        createdFor == [SHA]

        where:
        verifyIn << VerifyCheck.VerifyIn.values()
    }

    // Scenario: sandbox/execution-environment / Checks of one attempt share one verification box
    def "FR8: the checks of one chain share the box, a check's close leaves it, and the chain's end disposes it"() {
        given:
        def box = Mock(TaskExecutionEnvironment)
        boxes << box
        def checks = source()

        when: 'two checks of the chain run, each closing its hold'
        def first = checks.acquire(VerifyChecks.command('npm ci'), attemptWorkspace())
        first.close()
        def second = checks.acquire(VerifyChecks.command('npm test'), attemptWorkspace())
        second.close()

        then: 'one box, created once, never disposed by a check'
        1 * box.materialize('gnomish/t', SHA)
        0 * box.dispose()
        first.environment().is(box)
        second.environment().is(box)
        createdFor == [SHA]

        when: 'the engine reports the chain ended'
        checks.chainEnded(KEY)

        then:
        1 * box.dispose()

        when: 'the end is reported again'
        checks.chainEnded(KEY)

        then: 'nothing is held any more'
        0 * box.dispose()
    }

    // Scenario: sandbox/execution-environment / The verification box ends with the chain
    def "FR8: a chain run again after the end gets a new box"() {
        given:
        def firstBox = Mock(TaskExecutionEnvironment)
        def nextBox = Mock(TaskExecutionEnvironment)
        boxes.addAll([firstBox, nextBox])
        def checks = source()
        checks.acquire(VerifyChecks.command('true'), attemptWorkspace()).close()
        checks.chainEnded(KEY)

        when:
        def again = checks.acquire(VerifyChecks.command('true'), attemptWorkspace(NEXT_SHA))

        then:
        1 * nextBox.materialize('gnomish/t', NEXT_SHA)
        again.environment().is(nextBox)
        createdFor == [SHA, NEXT_SHA]
    }

    def "FR8: a check of another attempt while a box is held is refused: an end was never reported"() {
        given:
        boxes << Mock(TaskExecutionEnvironment)
        def checks = source()
        checks.acquire(VerifyChecks.command('true'), attemptWorkspace())

        when:
        checks.acquire(VerifyChecks.command('true'), attemptWorkspace(NEXT_SHA))

        then:
        def e = thrown(IllegalStateException)
        e.message.contains(SHA)
        e.message.contains(NEXT_SHA)
        createdFor == [SHA]
    }

    def "a command check without an attempt-commit workspace refuses fail-closed"() {
        when:
        source().acquire(VerifyChecks.command('true'), new DirectoryWorkspace(tempDir))

        then:
        def e = thrown(CheckEnvironmentUnavailableException)
        e.message.contains(DirectoryWorkspace.name)
        createdFor.isEmpty()
    }
}
