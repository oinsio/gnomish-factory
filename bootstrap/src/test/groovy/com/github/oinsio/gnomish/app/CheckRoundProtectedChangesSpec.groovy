package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.program.ProgramRoundEquipment
import com.github.oinsio.gnomish.adapter.check.FilesExistExecutor
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.describe.ProgramBounds
import com.github.oinsio.gnomish.app.port.check.TryDenials
import com.github.oinsio.gnomish.app.port.git.AttemptChanges
import com.github.oinsio.gnomish.app.port.git.AttemptChangesSource
import com.github.oinsio.gnomish.app.port.git.AttemptRange
import com.github.oinsio.gnomish.app.port.git.LastRegisteredCommit
import com.github.oinsio.gnomish.app.port.git.ProtectedAttemptChanges
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.Threshold
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.verification.ChangeKind
import com.github.oinsio.gnomish.domain.verification.ChangedPath
import com.github.oinsio.gnomish.domain.verification.ProtectedGlob
import com.github.oinsio.gnomish.domain.verification.ProtectedPathMatcher
import com.github.oinsio.gnomish.executorcontract.ExecutorName
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.ProtectedChange
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR4, NFR-O1 of harden-verification-integrity (design D2 as amended 2026-12-04, item 5; D3; D8): every
 * {@code verdict} request a check round sends carries the protected paths the attempt changed, read
 * for that request from the run's one attempt-changes source through the law's matcher; a law with no
 * {@code protected:} glob never asks the source; and a law with globs whose attempt cannot be listed
 * sends no request at all — its check fails as {@code infrastructure}, binding nothing.
 */
class CheckRoundProtectedChangesSpec extends Specification {

    static final String RECORDER = 'recorder'
    static final AttemptRange RANGE = new AttemptRange(ObjectId.of('a' * 40), ObjectId.of('b' * 40))
    static final VerifyCheck.Executor CHECK = new VerifyCheck.Executor(VerifyCheck.Token.EXECUTOR, RECORDER, 'rec', [: ],
    Duration.ZERO, Duration.ZERO, VerifyCheck.TimeoutClass.QUALITY, [], Threshold.ERROR, [], Severity.DEFAULT)
    static final VerifyCheck.Executor JUDGE = new VerifyCheck.Executor(VerifyCheck.Token.JUDGE, RECORDER, 'criteria.md', [: ],
    Duration.ZERO, Duration.ZERO, VerifyCheck.TimeoutClass.QUALITY, [], Threshold.ERROR, [], Severity.DEFAULT)
    static final PipelineLaw LAW = PipelineLaw.ofContent(['criteria.md': 'Thresholds stay as the law set them.'])

    @TempDir
    Path root

    final List<ExecutorRequest> requests = []
    int bindings
    int reads

    AttemptChangesSource answering(AttemptChanges answer) { {

            ->
            reads++
            answer
        } as AttemptChangesSource
    }

    static AttemptChanges.Listed listed() {
        new AttemptChanges.Listed(RANGE, [
            new ChangedPath('src/Main.java', ChangeKind.MODIFIED),
            new ChangedPath('config/thresholds.yaml', ChangeKind.MODIFIED),
            new ChangedPath('config/old.yaml', ChangeKind.DELETED)
        ], 4)
    }

    static ProtectedPathMatcher matcher(String... globs) {
        new ProtectedPathMatcher(globs.collect {
            (ProtectedGlob.parse(it) as ProtectedGlob.Parsed.Accepted).glob()
        })
    }

    ProgramRoundEquipment equipment() {
        new ProgramRoundEquipment(ProgramBounds.DEFAULTS, VirtualTimeEquipment.on(new VirtualClock()),
                ChildEnvAllowlist.none().programGrant(), Files.createDirectories(root.resolve('stderr')), LastRegisteredCommit.NONE)
    }

    /** The run's check dispatch over one recording verdict executor, the run's attempt changes given. */
    CheckDispatch dispatch(AttemptChangesSource source, ProtectedPathMatcher matcher) {
        def recording = RegistryEntry.check(new ExecutorName(RECORDER), FilesExistExecutor.describeAnswer(), { check, ref, workspace, stage ->
            bindings++
            [
                describe: { -> FilesExistExecutor.describeAnswer() },
                start: { ExecutorRequest request ->
                    requests << request
                    new ExecutorResult(Status.COMPLETED, null, null, null, null, Usage.knownZero(), [])
                },
                poll: { ExecutorRequest request, PendingKey key ->
                    throw new IllegalStateException('no poll')
                }
            ] as com.github.oinsio.gnomish.executorcontract.Executor
        } as CheckBinding, TryDenials.NONE)
        def definition = new PipelineDefinition('1', new AutonomyLimits(1), [], null, [])
        def registry = ExecutorRegistry.of(DescribedLaws.none(), definition, LAW, equipment(),
                BuiltInEntriesFixture.of(new VirtualClock()), null, recording)
        new CheckDispatch(registry, RunLaw.open(LawBinding.workingTree(root.resolve('law'))).pinCheck(),
                VerdictInput.of(LAW, new ProtectedAttemptChanges(source, matcher)), new InfrastructureRetry(VirtualTimeEquipment.create()))
    }

    ExecutionResult run(CheckDispatch dispatch, VerifyCheck.Executor check = CHECK) {
        def stage = new StageDefinition('build', 'p', [], [], new StageDefinition.Executor(ExecutorType.API, 'm', [: ]),
        'i.md', [], new AutonomyLimits(1), AdvancementMode.AUTO)
        def request = new StageExecutor.Request(new TaskContext('TASK-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        stage, new DirectoryWorkspace(root), 0, [], new EntryExplanation.NoReason(), check, CheckRef.of(0, check))
        dispatch.bind(check, request.checkRef(), request.workspace(), stage).execute(request)
    }

    // Scenario: executor/wire-contract / The request carries the protected changes
    def "FR4: a verdict request names each protected path the attempt changed, with its glob and change kind"() {
        when:
        run(dispatch(answering(listed()), matcher('gradlew', 'config/**')))

        then:
        requests*.roleInputs()*.protectedChanges() == [
            [
                new ProtectedChange('config/thresholds.yaml', 'config/**',
                com.github.oinsio.gnomish.executorcontract.ChangeKind.MODIFIED),
                new ProtectedChange('config/old.yaml', 'config/**', com.github.oinsio.gnomish.executorcontract.ChangeKind.DELETED)
            ]
        ]
        reads == 1
    }

    def "FR4: each request reads the attempt anew, a poll's as a start's"() {
        given:
        def dispatch = dispatch(answering(listed()), matcher('config/**'))

        when:
        run(dispatch)
        run(dispatch)

        then:
        reads == 2
        requests.size() == 2
    }

    def "FR4: a judge's request carries the same list in its typed input and inside its prompt's data delimiters"() {
        when:
        run(dispatch(answering(listed()), matcher('config/**')), JUDGE)

        then:
        def inputs = requests[0].roleInputs()
        inputs.protectedChanges()*.path() == [
            'config/thresholds.yaml',
            'config/old.yaml'
        ]
        def criteria = inputs.criteria()
        def block = criteria.substring(criteria.indexOf('----- TASK DATA -----\n'), criteria.lastIndexOf('----- TASK DATA -----'))
        block.contains('- config/thresholds.yaml (protected by config/**): modified\n- config/old.yaml (protected by config/**): deleted\n')
    }

    def "FR4: a law with no protected glob sends an empty list without reading the attempt"() {
        when:
        run(dispatch(answering(new AttemptChanges.NoRange()), matcher()))

        then:
        requests*.roleInputs()*.protectedChanges() == [[]]
        reads == 0
    }

    // Scenario: verification/sealed-assets / An unknown list is never sent as empty
    def "FR4, NFR-R2: with globs declared, #answer.class.simpleName sends no request and fails the check as infrastructure"() {
        when:
        def result = run(dispatch(answering(answer), matcher('config/**')))

        then:
        requests.isEmpty()
        bindings == 0
        def failed = result.status() as ExecutionResult.Failed
        failed.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
        failed.reason().forLog().startsWith("refused: check 'rec' sends no verdict request")
        failed.reason().forLog().contains(why)

        where:
        answer | why
        new AttemptChanges.NoRange() | 'no attempt range'
        new AttemptChanges.Unreadable(UntrustedText.subprocess('fatal: bad object')) | 'cannot be read'
    }
}
