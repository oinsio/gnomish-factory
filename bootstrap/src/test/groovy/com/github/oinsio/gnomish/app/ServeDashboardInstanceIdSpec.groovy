package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR11, design D14 as amended and D18 of harden-verification-integrity: a factory process holds
 * one instance id. A {@code serve --drain --dashboard} assembled through the production owners
 * ({@link ServeCommands}, the production {@link ProjectScope}) claims a ready task and builds the
 * page's board reader; the id the claim is issued under, the id the daemon's adapter was created
 * with and the id the board reader was created with are one id — before this change the page
 * minted a second one.
 *
 * <p>The daemon's adapter and the board reader are told apart as {@link BoardReaderSplitFactory}
 * tells them: a claiming caller hands its tenure record, a reader {@link ClaimEpochSource#NONE}.
 */
@Timeout(120)
class ServeDashboardInstanceIdSpec extends Specification
implements BareGitRepoFixture, AppAssemblyFixture, ApplicationArgumentsFixture, ServeObservabilityFixture {

    private static final TaskRef TASK = new TaskRef('PROJ-ONE-ID')

    @TempDir
    Path tempDir

    Path projectDir
    List<String> claimIds = Collections.synchronizedList([])
    InMemoryTracker tracker = new InMemoryTracker() {
        @Override
        ClaimResult claim(TaskRef ref, String instanceId) {
            claimIds << instanceId
            super.claim(ref, instanceId)
        }
    }

    def setup() {
        projectDir = initWorkingRepo(tempDir, 'project')
        writeMinimalProject(projectDir)
        commitAll(projectDir)
        addOrigin(projectDir, tempDir)
        new InMemoryTrackerHarness(tracker).seed(TASK, new TaskSnapshot(TASK.id(), UntrustedText.tracker('title'),
                UntrustedText.tracker('body')), new TrackerTaskState.Ready(), AbortFacts.none())
    }

    // FR11, D14 as amended, D18: the claim and the board are read under the process's one id
    def "FR11: a serve with the dashboard on issues its claim and reads its board under the same id"() {
        given: 'an adapter factory recording the id each caller created its adapter under'
        List<String> daemonIds = Collections.synchronizedList([])
        List<String> readerIds = Collections.synchronizedList([])
        def factory = new TrackerAdapterFactory() {
                    @Override
                    String type() {
                        'github'
                    }

                    @Override
                    Tracker create(TrackerAdapterContext context) {
                        (context.epochs().is(ClaimEpochSource.NONE) ? readerIds : daemonIds) << context.instanceId()
                        tracker
                    }

                    @Override
                    TaskRef expandRef(TrackerConfig config, String rawRef) {
                        throw new UnsupportedOperationException('refs are already canonical')
                    }
                }

        when: 'one drain pass, with the page on'
        def properties = FakeAgentSupport.propertiesFor('plain-round')
        newDrainCommand(properties, newAssembly(properties),
                RegisteredCloneFixture.unregistered(tempDir.resolve('home'), projectDir), factory)
                .run(args('serve', "--dir=$projectDir", '--drain', '--dashboard'))

        then: 'the task was claimed, and the page built its own reader'
        !claimIds.isEmpty()
        !readerIds.isEmpty()
        !daemonIds.isEmpty()

        and: 'every claim, the daemon adapter and the board reader carry one id'
        (claimIds + daemonIds + readerIds).toSet().size() == 1
        claimIds[0].startsWith("${RegisteredCloneFixture.PROJECT}-")
    }
}
