package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.ServeProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.adapter.tracker.FixedTrackerAdapterFactory
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import java.nio.file.Path
import java.time.Duration

/**
 * The fixture of {@link ProviderConditionFlowSpec} (M1, M2, M3, M5 of add-subscription-limit-gate):
 * {@link RoundGateFlowSpecBase}'s project, in-memory tracker and fake agent — one stage {@code build}
 * running {@code claude} on {@code claude-fake-main-1}, an attempt limit of 3, the account {@code
 * default} — and, beside its bare {@code take}, a real {@code serve --drain} of a named factory,
 * assembled through the production owners ({@link ServeCommands}) over the same tracker and agent.
 * Each factory has a factory home of its own over the one clone; every factory's daemon reads the
 * one virtual clock {@link #serveClock}, while its background threads wait on the real sleeper the
 * take fixtures use ({@link TakeCommands#realSleeper}), since the round is a real subprocess.
 */
abstract class ProviderConditionFlowSpecBase extends RoundGateFlowSpecBase {

    /** The fresh tasks a feature seeds beside {@link #REF}: {@code GATE-2} and on. */
    protected static List<TaskRef> fresh(int count) {
        (2..<(2 + count)).collect { new TaskRef("GATE-${it}") }
    }

    /** The daemons' clock, standing at {@link TakeCommands#START} until a feature moves it. */
    VirtualClock serveClock = new VirtualClock(TakeCommands.START)

    /**
     * One {@code serve --drain} pass of the factory whose home is {@code home} over {@code clone} (the
     * project's own by default), running each executor under the account {@code accounts} names for
     * it ({@code factory.provider-accounts}), {@code default} for every executor it does not name.
     */
    protected void drain(String home, Map<String, String> accounts = [:], Path clone = projectDir) {
        factoryProperties = factoryProperties ?: FakeAgentSupport.propertiesCapturingArgv(scenario, launches)
        def properties = onAccounts(factoryProperties as FactoryProperties, accounts)
        def time = new TimeEquipment(serveClock, TakeCommands.realSleeper())
        ServeCommands.of(newAssembly(properties, time), TaskGitFixture.real(), factoryClone(home, clone), 'taskId',
                properties, new ServeProperties(1, null, null, null, null, null, null, null, null, null),
                new TrackerWiring([github: new FixedTrackerAdapterFactory({
                        tracker
                    })], MapSecretsProvider.NONE,
                TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                new ServeObservabilityFixture.RefusingStarter(), SandboxLifecyclePass.NONE,
                ContainerTakeSupportFixture.hostOnly(), LiveConsoleIO.onStderr())
                .run(args('serve', "--dir=$clone", '--drain'))
    }

    private static FactoryProperties onAccounts(FactoryProperties p, Map<String, String> accounts) {
        new FactoryProperties(p.instanceName(), p.agentCliBinary(), p.tracker(), p.check(), p.connections(),
                p.gitNetworkTimeout(), p.dockerCommandTimeout(), p.checkCommandTimeout(), p.egress(), accounts)
    }

    private RegisteredClone factoryClone(String home, Path clone) {
        RegisteredCloneFixture.resolvedOrRegistered(tempDir.resolve(home), clone)
    }

    /** A clone of origin of its own, for a factory that shares no repository with the project's. */
    protected Path ownClone(String name) {
        seedClone(tempDir, origin().toString(), tempDir.resolve(name))
    }

    /** Moves {@link #serveClock} and the next take's slot clock past {@code record}'s reset and the margin. */
    protected void timeComes(ConditionRecord record) {
        def after = record.resetsAt().plus(Duration.ofMinutes(2))
        serveClock.advance(Duration.between(serveClock.instant(), after))
        slotStart = after
    }

    /** The one open condition's record. */
    protected ConditionRecord theCondition() {
        def open = tracker.listConditions()
        assert open.size() == 1
        open.first().reading().record()
    }

    /** Every claim the tracker recorded, over {@code refs}. */
    protected int claims(List<TaskRef> refs) {
        refs.sum { TaskRef ref ->
            entries(ref, CorrespondenceEntry.Kind.CLAIM)
        } as int
    }

    protected int entries(TaskRef ref, CorrespondenceEntry.Kind kind) {
        harness.thread(ref).count { it.kind() == kind } as int
    }

    /** No task of {@code refs} was escalated: none is awaiting a human, none carries a park. */
    protected boolean noneEscalated(List<TaskRef> refs) {
        refs.every {
            !(tracker.fetchTask(it).state() instanceof TrackerTaskState.AwaitingHuman) &&
            entries(it, CorrespondenceEntry.Kind.PARK) == 0
        }
    }

    /**
     * What {@code ref}'s task branch at origin records of its stage attempts: the subjects of its round
     * commits and the size of its state file's attempt history; none of either when it has no branch.
     */
    protected Map recordedAttempts(TaskRef ref) {
        def rounds = recordedRounds(ref)
        if (rounds == null) {
            return [rounds: [], attempts: 0]
        }
        def state = TaskStateJson.mapper().readTree(gitOutput(origin(), 'show', "${branchOf(ref)}:.gnomish-task/state.json"))
        [rounds: rounds, attempts: state.get('attempts').size()]
    }

    /**
     * The subjects of the round commits on {@code ref}'s task branch at origin, oldest last; null when
     * it has no branch. Readable after the delivered cleanup, which removes the state file.
     */
    protected List<String> recordedRounds(TaskRef ref) {
        if (gitExitCode(origin(), 'rev-parse', '--verify', '--quiet', branchOf(ref)) != 0) {
            return null
        }
        gitOutput(origin(), 'log', '--format=%s', branchOf(ref)).readLines().findAll {
            it.startsWith('gnomish: round ')
        }
    }

    private static String branchOf(TaskRef ref) {
        "refs/heads/gnomish/${ref.id()}".toString()
    }

    private Path origin() {
        tempDir.resolve('origin.git')
    }
}
