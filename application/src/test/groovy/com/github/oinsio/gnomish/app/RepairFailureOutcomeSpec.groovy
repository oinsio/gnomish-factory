package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException
import com.github.oinsio.gnomish.app.branch.BranchRecoveryFailedException
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BoundaryViolationException
import com.github.oinsio.gnomish.app.port.git.BranchLocationUnavailableException
import com.github.oinsio.gnomish.app.port.git.DivergedBranchException
import com.github.oinsio.gnomish.app.port.git.SampleBoundaryViolation
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.RecoveryCause
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import groovyjarjarasm.asm.ClassReader
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import spock.lang.Specification

/**
 * FR11 of fix-torn-pair-read (design D10): the failure of a claimed take is classified by its cause,
 * whatever the shape of the branch being resumed. Every scenario goes through the real claim choke
 * point, so the resume that names a failed repair ({@code TakeDispositionResume}) and the dispatcher
 * that classifies it ({@code ClaimedRunFailureDispatch}) are the production pair; only the git port
 * the resume meets first is scripted to fail.
 */
class RepairFailureOutcomeSpec extends Specification implements RunChainFakes {

    /** A shape whose resume is a repair, and one a healthy progression passes through. */
    private static final BranchShape PARKED = new BranchShape.Run(new RunState.Parked())
    private static final BranchShape CLEAN = new BranchShape.Run(new RunState.InProgress())

    /**
     * One row per typed arm of the dispatcher's switch: the type its arm names, a fresh failure of
     * it, and what the arm ends in: a result type, or the failure's own type when it is rethrown.
     */
    private static final List<List> ARMS = [
        [
            ProviderHoldRefusal,
            {
                new ProviderHoldRefusal('claude', InfrastructureReason.QUOTA, null, ModelScope.ALL)
            },
            TakeResult.ProviderHeld
        ],
        [
            UsageException,
            {
                new UsageException('factory.sandbox.image is not set')
            },
            UsageException
        ],
        [
            DivergedBranchException,
            {
                new DivergedBranchException('PROJ-1', 'gnomish/PROJ-1', 'aaaa', 'bbbb')
            },
            DivergedBranchException
        ],
        [
            BranchQuarantineException,
            {
                new BranchQuarantineException('PROJ-1', new BranchShape.ForeignRange('a' * 40, 'b' * 40))
            },
            TakeResult.AwaitingHuman
        ],
        [
            BoundaryViolationException,
            {
                SampleBoundaryViolation.mergeFromOrigin('PROJ-1', 'c' * 40)
            },
            TakeResult.AwaitingHuman
        ],
        [
            BranchLocationUnavailableException,
            {
                outage()
            },
            TakeResult.InfrastructureUnavailable
        ],
    ]

    /** What a claimed take came to: its result or its rethrown failure, and every tracker call. */
    private static class Ending {
        Object result
        RuntimeException rethrown
        List<List> trackerCalls
    }

    // Scenario: tracker/tracker-take / An origin outage while a parked task is resumed releases the claim
    def "FR11: an origin outage while a parked task is resumed releases the claim and spends no attempt"() {
        when:
        def ending = resume(PARKED, outage())

        then: 'the claim is released once, and nothing is counted against the task or parked'
        calls(ending, 'release') == [['release', REF]]
        calls(ending, 'recordAbort') == []
        calls(ending, 'park') == []

        and:
        ending.result instanceof TakeResult.InfrastructureUnavailable
        (ending.result as TakeResult.InfrastructureUnavailable).reason().contains('connection timed out')
    }

    // Scenario: tracker/tracker-take / An operator precondition met while a parked task is resumed releases the claim
    def "FR11: a #kind precondition met while a parked task is resumed ends as on a clean branch"() {
        when:
        def parked = resume(PARKED, OperatorPreconditionRefusalSamples.of(kind))
        def clean = resume(CLEAN, OperatorPreconditionRefusalSamples.of(kind))

        then: 'the typed result of that precondition, after a plain release'
        parked.result instanceof TakeResult.OperatorPreconditionUnmet
        (parked.result as TakeResult.OperatorPreconditionUnmet).kind() == kind
        calls(parked, 'release') == [['release', REF]]
        calls(parked, 'recordAbort') == []

        and:
        parked.result == clean.result
        parked.trackerCalls == clean.trackerCalls

        where:
        kind << OperatorPreconditionRefusalSamples.kinds()
    }

    // Scenario: tracker/tracker-take / A repair that dies of anything else spends one recovery attempt
    def "FR11: a repair that dies of an unclassified failure spends one attempt in the recovery category"() {
        when:
        def parked = resume(PARKED, new IllegalStateException('worktree exploded'))
        def clean = resume(CLEAN, new IllegalStateException('worktree exploded'))

        then: 'one attempt each: the repair under its own category, the same failure of a clean run as a crash'
        parked.result instanceof TakeResult.Aborted
        calls(parked, 'recordAbort')*.last()*.category() == [
            RecoveryCause.RECOVERY_FAILURE
        ]
        calls(clean, 'recordAbort')*.last()*.category() == [RecoveryCause.INSTANCE_CRASH]

        and: 'the attempt says what was being repaired and what it died of'
        def cause = (parked.result as TakeResult.Aborted).cause() as String
        cause.contains('Parked')
        cause.contains('worktree exploded')
    }

    def "FR11: a #type.simpleName ends a parked task's take as it ends a clean one's"() {
        given:
        RuntimeException parkedFailure = failure()
        RuntimeException cleanFailure = failure()

        when:
        def parked = resume(PARKED, parkedFailure)
        def clean = resume(CLEAN, cleanFailure)

        then: 'the arm of that type was taken, not a common fallback'
        expected.isInstance(parked.result ?: parked.rethrown)
        calls(parked, 'recordAbort') == []

        and: 'the same result and the same tracker calls'
        parked.result == clean.result
        parked.trackerCalls == clean.trackerCalls

        and: 'a rethrown failure is the cause itself, never the wrapper, so its exit code is its own'
        parked.rethrown == null || parked.rethrown.is(parkedFailure)
        clean.rethrown == null || clean.rethrown.is(cleanFailure)

        where:
        [type, failure, expected] << ARMS
    }

    def "FR11: a #type.simpleName rethrown from a parked task's take exits #code"() {
        expect:
        new RunExitCodeMapper().getExitCode(resume(PARKED, failure()).rethrown) == code

        where:
        type | failure | code
        UsageException | {
            new UsageException('factory.sandbox.image is not set')
        } | 2
        DivergedBranchException | {
            new DivergedBranchException('PROJ-1', 'gnomish/PROJ-1', 'aaaa', 'bbbb')
        } | 5
    }

    // The rows above are complete: an arm added to the dispatcher without a row fails here. The arms
    // are read from the compiled class, whose constant pool names every type its switch matches. The
    // preconditions need no such check: their samples iterate the enum of the kinds.
    def "every typed arm of the dispatcher has a row"() {
        expect:
        failureTypesNamedBy(ClaimedRunFailureDispatch) - [BranchRecoveryFailedException] as Set == ARMS*.first() as Set
    }

    private static RuntimeException outage() {
        new BranchLocationUnavailableException('PROJ-1', UntrustedText.factory('origin did not answer (connection timed out)'))
    }

    private static List<List> calls(Ending ending, String method) {
        ending.trackerCalls.findAll {
            it.first() == method
        }
    }

    /** Takes a task whose branch has {@code shape} and whose resume dies of {@code failure}. */
    private Ending resume(BranchShape shape, RuntimeException failure) {
        def branches = Stub(TaskBranchGit) {
            classifyShape(_, _) >> shape
            locate(_, _) >> {
                throw failure
            }
        }
        def git = new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), new ClaimEpochBook())
        List<List> trackerCalls = []
        def tracker = recordingTracker(trackerCalls)
        def assembly = Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.create()
        }
        def ending = new Ending(trackerCalls: trackerCalls)
        try {
            ending.result = claimAndWork(git, tracker, assembly).claimAndWork(takeOrder(readyTask(), tracker))
        } catch (RuntimeException rethrown) {
            ending.rethrown = rethrown
        }
        ending
    }

    /** A tracker that records each call with its arguments, so two takes compare by what they wrote. */
    private Tracker recordingTracker(List<List> calls) {
        def answers = [
            claim: new ClaimResult.Acquired(new ClaimEpoch(1)),
            fetchTask: readyTask(),
            listConditions: [],
            recordCondition: new ConditionRef('condition-1'),
        ]
        InvocationHandler handler = { Object proxy, java.lang.reflect.Method method, Object[] args ->
            calls << [method.name, *(args ?: [])]
            answers[method.name]
        }
        Proxy.newProxyInstance(Tracker.classLoader, [Tracker] as Class[], handler) as Tracker
    }

    /** The failure types {@code subject}'s bytecode names, less the plain supertype it receives. */
    private static List<Class> failureTypesNamedBy(Class subject) {
        def reader = subject.getResourceAsStream("${subject.simpleName}.class").withCloseable {
            new ClassReader(it.readAllBytes())
        }
        char[] buffer = new char[reader.maxStringLength]
        (1..<reader.itemCount).collect {
            reader.getItem(it)
        }
        .findAll { offset ->
            // An entry's offset is that of the byte after its tag; 7 is the tag of a class entry.
            offset> 0 && reader.readByte(offset - 1) == 7
        }
        .collect { reader.readUTF8(it, buffer) }
        .findAll { !it.startsWith('[') }
        .collect {
            Class.forName(it.replace('/', '.'), false, subject.classLoader)
        }
        .findAll {
            RuntimeException.isAssignableFrom(it) && it != RuntimeException
        }
    }
}
