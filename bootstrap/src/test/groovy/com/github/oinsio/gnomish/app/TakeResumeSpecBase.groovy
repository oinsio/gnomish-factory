package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.app.lease.ClaimBeat
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.tracker.*
import com.github.oinsio.gnomish.app.take.AbortFuse
import com.github.oinsio.gnomish.app.take.AbortHandler
import com.github.oinsio.gnomish.baseref.BaseDefinition
import com.github.oinsio.gnomish.baseref.DefaultBranch
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.status.PickupHolder
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
/**
 * Shared fixture for {@link TakeResumeRunner} specs (task 5.6): adds tracker stubbing and
 * {@link TakeResumeRunner}-specific helpers on top of {@link ResumeSpecFixtureBase}'s
 * bare-repo-backed clone — mirroring {@code GitResumeSpecBase} for the manual-run resume
 * machinery this class reuses.
 *
 * <p>Implements FR9, FR12, D3 of add-tracker-port.
 */
abstract class TakeResumeSpecBase extends ResumeSpecFixtureBase {

    protected static final TaskRef REF = new TaskRef('PROJ-1')
    protected static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    protected static final int ABORT_THRESHOLD = 3

    Tracker tracker = Mock()

    /**
     * The claim holder {@link #tracker}'s {@code fetchTask} stub reports (defaults to this
     * instance's own id, i.e. "still ours and alive"). A test can flip this before the round that
     * should be observed as revoked runs, without needing a second, order-dependent {@code >>}
     * stub competing with this one.
     */
    protected String workingHolder = INSTANCE.value()

    /**
     * The open-front count {@link #tracker}'s {@code listOpen} stub reports (FR6, D5 of
     * add-factory-serve): defaults to no open fronts so specs unconcerned with the WIP limit are
     * unaffected. A test can reassign this field before the run it exercises, mirroring {@link
     * #workingHolder} — the underlying stub is a closure read at call time, so a plain {@code >>}
     * reassignment in a test body would otherwise silently lose to this one (first-registered
     * unbounded interactions win ties, not the most recently declared).
     */
    protected List<OpenTask> openFronts = []

    def setup() {
        // FR5, FR13 of add-base-ref-resolution: a real take fresh-claim (bare-auto's own claim
        // walk, TakeDisposition's Ready case) resolves and refreshes its base against a real
        // 'origin' remote, never the clone's local HEAD — unlike GitResumeSpecBase's own specs,
        // which build their own per-scenario origin and never share this one.
        addOrigin(cloneDir, tempDir)
        tracker.fetchTask(_) >> {
            new TrackerTask(
            REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body')),
            new TrackerTaskState.Working(workingHolder), AbortFacts.none(), false)
        }
        tracker.listOpen() >> { openFronts }
    }

    /**
     * The branch {@link #addOrigin} pushed to {@code origin} — the base value these specs pin a
     * task to in place of the bare {@code 'HEAD'} literal (task 6.4, FR7 of add-base-ref-
     * resolution): resume now prefers the recorded {@code baseRef} over {@code baseCommit}, so a
     * task's pin must actually resolve through {@link
     * com.github.oinsio.gnomish.app.port.git.BaseRefGit#resolveForResume} against the real {@code
     * origin} this fixture wires up — a literal {@code 'HEAD'} does not, since {@code origin} holds
     * no ref by that name.
     */
    protected String resumableBaseRef() {
        currentBranch(cloneDir)
    }

    /**
     * A resume runner whose gnome is the fake agent playing {@code plain-round} unless the caller
     * hands other {@code factoryProperties} (FR6 of remove-interactive-console). {@code take} asks
     * the operator nothing on these paths — decisions arrive through the tracker — so stdin is
     * empty by default.
     */
    protected TakeResumeRunner newTakeResumeRunner(
            InputStream input = new ByteArrayInputStream(new byte[0]),
            FactoryProperties factoryProperties = FakeAgentSupport.propertiesFor('plain-round'),
            List<String> credentialEnvVarsToScrub = [],
            ClaimLossFlag claimLossFlag = new ClaimLossFlag(),
            TaskGit git = taskGit) {
        def assembly = newAssembly(input, System.out, factoryProperties)
        new TakeResumeRunner(slotWiring(
                        assembly, git, credentialEnvVarsToScrub, new ClaimTenure(ClaimBeat.NONE, claimLossFlag)))
    }

    /**
     * The {@link SlotWiring} the take specs over this fixture run with: this fixture's registered
     * clone, MDC key {@code taskId}, an abort fuse of {@link #ABORT_THRESHOLD} over {@link
     * #tracker} on the assembly's own clock (the slot's one time, task 3.9 of
     * supervise-daemon-loops-and-embed-dashboard), a host-only container seam, and a trusted base whose default branch is the
     * clone's actual current branch — read lazily, since {@code cloneDir} only exists once {@code
     * setup()} has run.
     */
    protected SlotWiring slotWiring(
            RunAssembly assembly,
            TaskGit git = taskGit,
            List<String> credentialEnvVarsToScrub = [],
            ClaimTenure tenure = new ClaimTenure(ClaimBeat.NONE, new ClaimLossFlag()),
            PickupHolder pickups = new PickupHolder()) {
        new SlotWiring(assembly, git, registeredClone, 'taskId',
                new AbortFuse(new AbortHandler(tracker, assembly.timeEquipment().clock()), ABORT_THRESHOLD),
                credentialEnvVarsToScrub, ContainerTakeSupportFixture.hostOnly(), tenure,
                new TrustedBaseContext(BaseDefinition.none(), new DefaultBranch(currentBranch(cloneDir))), ProviderHoldFixture.recorder(tracker, assembly.timeEquipment().clock()), pickups)
    }

    /**
     * A take order for resuming {@code taskId} under {@link #REF}, {@link #tracker} and {@link
     * #INSTANCE} from this fixture's clone — the values the resume entry points used to receive
     * one by one (introduce-take-order).
     */
    protected TakeOrder resumeOrder(
            PipelineDefinition definition,
            String taskId = 'PROJ-1',
            boolean discardWork = false) {
        def run = new RunOrder(cloneDir, null, definition, discardWork)
        def trackerTask = new TrackerTask(
                REF, new TaskSnapshot(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Working(INSTANCE.value()), AbortFacts.none(), false)
        new TakeOrder(run, trackerTask, tracker, INSTANCE)
    }

    /**
     * The escalation dialog bound to HOST resume mechanics — the seam {@link TakeDecisionResume}
     * dispatches through in either execution mode (design D8 of add-serve-sandbox-lifecycle).
     */
    protected TakeDecisionResume<ResumeBootstrap> newDecisionResume(
            TakeResumeRunner runner, PipelineDefinition definition) {
        new TakeDecisionResume<>(new HostResumeMechanics(runner, taskGit, registeredClone, definition))
    }
}
