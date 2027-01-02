package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.killpoint.PendingVerificationKill.gate
import static com.github.oinsio.gnomish.app.killpoint.PendingVerificationKill.tlsGate

import com.github.oinsio.gnomish.EgressProperties
import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.check.LoopbackTlsFixture
import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.app.killpoint.PendingVerificationKill
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import com.github.tomakehurst.wiremock.WireMockServer
import java.nio.file.Files
import javax.net.ssl.SSLContext

/**
 * A round that gave a signal outlives the instance that ran it, on both media (FR5, NFR-R1 of
 * add-signal-transitions; design D16, D22; crash-consistency items 8, 10): the round's answer file lies
 * in the envelope and rides the round's snapshot, so the pickup verifies the snapshot, reads the signal
 * from it and follows it, and the stage's executor is not asked again. One kill runs on the host and in
 * the box, over one bare origin each.
 *
 * <p>The law is {@code build}, {@code middle}, {@code revise}: the rule of {@code build} leads past
 * {@code middle}, so a signal that was lost shows as a visit of {@code middle}. The fixture is {@link
 * PendingRoundResumeSpecBase}.
 */
class SignalledRoundResumeSpec extends PendingRoundResumeSpecBase {

    static final Signal NEEDS_REVISION = new Signal('needs-revision')

    /** The key an {@code http} check answers pending with. */
    static final String CHECK_KEY = 'pending-when'

    /** The gate {@code build}'s {@code http} check polls, or {@code null} in a law whose one check is {@code files-exist}. */
    private WireMockServer server

    final SSLContext previous = SSLContext.getDefault()

    def setup() {
        script([
            StandIn.data('executor-result#signal').trim(),
            completedAnswer()
        ])
    }

    def cleanup() {
        server?.stop()
        LoopbackTlsFixture.restore(previous)
    }

    // Scenario: pipeline/stage-transitions / A signalled host round killed before its round commit keeps the signal
    def "FR5, NFR-R1: in #mode mode, a signalled round killed before its round commit is verified from its snapshot and its signal followed once"() {
        given:
        def token = RoundToken.of(created)
        def first = new RecordingEventListener()
        instance(mode, first, null, 'box-a', PendingRoundKills.atClose())

        expect: 'the register is the round\'s snapshot, and its tree carries the answer the round gave'
        subjectsSince(created) == [
            RoundSubject.snapshot('build', 0, token)
        ]
        gitOutput(clone, 'rev-parse', REGISTER) == tip()
        gitOutput(clone, 'show', "${REGISTER}:${answerFile(token)}").contains('needs-revision')

        when:
        def pending = recognise(mode)
        def second = new RecordingEventListener()
        def outcome = instance(mode, second, pending, 'box-b')

        then:
        pending.close() == RoundClose.VERIFIABLE
        followedOnce(outcome, first, second)

        and:
        secondPassIsNoOp(mode)

        where:
        mode << ['host', 'container']
    }

    // Scenario: pipeline/stage-transitions / An ignore rule does not hide the answer file
    // The project's rule is on the branch from before the round, so the box and the worktree both hold it.
    def "FR5, NFR-R1: in #mode mode, the signal of a killed round is followed though the project ignores the state directory"() {
        given:
        def ignoring = projectIgnoresStateDirectory()
        def token = RoundToken.of(ignoring)
        def first = new RecordingEventListener()
        instance(mode, first, null, 'box-a', PendingRoundKills.atClose())

        expect:
        gitOutput(clone, 'show', "${REGISTER}:${answerFile(token)}").contains('needs-revision')

        when:
        def second = new RecordingEventListener()
        def outcome = instance(mode, second, recognise(mode), 'box-b')

        then:
        followedOnce(outcome, first, second)

        and:
        secondPassIsNoOp(mode)

        where:
        mode << ['host', 'container']
    }

    // Kill window 1 of D22: the round answered and its snapshot did not land, so the worktree alone holds
    //     its answer file, which the rule hides. The salvage carries it, and the round runs again.
    def "FR5, NFR-R1: an ignored answer file of a host round killed before its snapshot does not refuse the round run again"() {
        given:
        def ignoring = projectIgnoresStateDirectory()
        def workingCopy = hostWorkingCopy()
        Files.createDirectories(workingCopy.parent)
        gitOutput(clone, 'worktree', 'add', workingCopy.toString(), BRANCH)
        def left = workingCopy.resolve(answerFile(RoundToken.of(ignoring)))
        Files.createDirectories(left.parent)
        Files.writeString(left, '{}')

        when:
        def pending = recognise('host')
        def listener = new RecordingEventListener()
        def outcome = instance('host', listener, pending, 'unused')

        then: 'nothing is pending, the leftover is salvaged, and the round run again gives its signal'
        pending == null
        subjectsSince(ignoring).first() == 'gnomish: salvage'
        gitOutput(clone, 'show', '--name-only', '--format=', BRANCH + '~' + (subjectsSince(ignoring).size() - 1)) ==
                answerFile(RoundToken.of(ignoring))
        outcome instanceof TaskOutcome.Completed
        taken(listener)*.target() == ['revise']
    }

    // Scenario: pipeline/stage-transitions / A signalled host round waits for a polled check
    def "FR5, NFR-R1: in #mode mode, a signalled round killed with a pending check above its snapshot polls the check and follows the signal once"() {
        given:
        def token = RoundToken.of(created)
        server = tlsGate(tempDir.resolve('tls'))
        PendingVerificationKill.script(server, ['RUNNING', 'OK'])
        def first = new RecordingEventListener()
        // The engine turns the throw of a dying poll into the round's escalation; a dead instance records none.
        def atPoll = new PendingRoundKills.Kill(port: PendingRoundKills.atPoll(1).port,
        persistence: PendingRoundKills.atClose().persistence)
        instance(mode, first, null, 'box-a', atPoll)

        expect: 'the pending commit is the register, right on the round\'s snapshot, whose tree carries the answer'
        subjectsSince(created) == [
            RoundSubject.snapshot('build', 0, token),
            RoundSubject.pending('build', 0, token)
        ]
        gitOutput(clone, 'rev-parse', REGISTER) == tip()
        stateAt(REGISTER).pendingPolls()*.key()*.value() == [CHECK_KEY]
        gitOutput(clone, 'show', "${REGISTER}~1:${answerFile(token)}").contains('needs-revision')

        when:
        def second = new RecordingEventListener()
        def outcome = instance(mode, second, recognise(mode), 'box-b')

        then: 'the check was started by the first instance and its recorded key polled by the second'
        server.allServeEvents.size() == 2
        second.events.findAll {
            it instanceof EngineEvent.PendingPolled
        }.size() == 1
        followedOnce(outcome, first, second)

        and:
        secondPassIsNoOp(mode)

        where:
        mode << ['host', 'container']
    }

    /** Commits the project's ignore rule on the task branch, registered and at origin; answers the new tip. */
    private String projectIgnoresStateDirectory() {
        def editing = tempDir.resolve('editing')
        gitOutput(clone, 'worktree', 'add', editing.toString(), BRANCH)
        commit(editing, '.gitignore', '.gnomish-task/\n')
        gitOutput(clone, 'worktree', 'remove', editing.toString())
        gitOutput(clone, 'update-ref', REGISTER, tip())
        assert runner.run(clone, 'push', '--atomic', 'origin', "refs/heads/${BRANCH}:refs/heads/${BRANCH}",
        "${REGISTER}:${REGISTER}").exitCode() == 0
        tip()
    }

    /**
     * The signal of {@code build} was followed by the second instance and by it alone: {@code build}'s
     * executor was started once, {@code revise} was entered by the rule, {@code middle} never.
     */
    private void followedOnce(TaskOutcome outcome, RecordingEventListener first, RecordingEventListener second) {
        assert outcome instanceof TaskOutcome.Completed
        assert taken(first).isEmpty()
        def transitions = taken(second)
        assert transitions*.target() == ['revise']
        assert transitions*.reason() == [
            new EntryReason(new RuleRef('build', NEEDS_REVISION), SignalSource.STAGE)
        ]
        assert requests() == ['start -', 'start -']
        assert second.events.findAll {
            it instanceof EngineEvent.AttemptFinished
        }*.key()*.stage() == ['build', 'revise']
        def closing = stateAt(REGISTER)
        assert closing.transitions().task() == 1
        assert closing.pendingPolls().isEmpty()
        assert closing.pendingSignal().isEmpty()
        assert gitOutput(clone, 'rev-parse', REGISTER) == tip()
        assert originTip() == tip()
    }

    private static List<EngineEvent.TransitionTaken> taken(RecordingEventListener listener) {
        listener.events.findAll {
            it instanceof EngineEvent.TransitionTaken
        } as List<EngineEvent.TransitionTaken>
    }

    private static String answerFile(RoundToken token) {
        EnvelopePaths.answerFile(new AttemptKey(TASK, 'build', 0), token).relative()
    }

    @Override
    protected PipelineDefinition pipeline() {
        def checks = [
            VerifyChecks.builtin('files', [files: ['seed.txt']])
        ]
        if (server != null) {
            checks << gate(server)
        }
        new PipelineDefinition('1', new AutonomyLimits(1), [
            stage('build', checks, [
                new TransitionRule(NEEDS_REVISION, 'revise', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
            ]),
            stage('middle', [], []),
            stage('revise', [], [])
        ], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], [])
        ])
    }

    private static StageDefinition stage(String name, List<VerifyCheck> checks, List<TransitionRule> rules) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme'),
        'instructions.md', checks, new AutonomyLimits(1), AdvancementMode.AUTO, false, null, rules, Optional.empty())
    }

    /** The operator's scope admits loopback, where the gate listens. */
    @Override
    protected FactoryProperties agentProperties() {
        new FactoryProperties('factory-01', FakeAgentSupport.wrapperFor('plain-round'), null, null, null, null, null, null,
                new EgressProperties([], ['loopback']))
    }
}
