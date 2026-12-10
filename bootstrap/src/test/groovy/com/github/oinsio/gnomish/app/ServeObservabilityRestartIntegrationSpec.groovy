package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.serveobservability.ObservabilityPaths
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneOffset
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * Integration-level proof of M3 of add-serve-observability (the "restart" half of FR9): TWO
 * separate {@link ServeCommand} lifetimes — simulating a daemon restart — driven over the SAME
 * temp factory home and project and the SAME configured instance name each write to the SAME {@code
 * snapshot.json} path and the SAME daily ledger file (design D2: the directory is keyed by the
 * stable instance NAME), while the {@code instance.instanceId} carried inside the written data
 * differs between the two runs — each process mints its own {@code InstanceId} suffix (design D6
 * of add-tracker-port) at {@link ServeCommand#run} time. See the companion {@link
 * ServeObservabilityIntegrationSpec} for the single-pass identity/shape proof this spec builds on
 * (process-invariants.md file-size cap kept the two apart).
 *
 * <p>Implements FR9, M3 of add-serve-observability.
 */
class ServeObservabilityRestartIntegrationSpec extends Specification
implements AppAssemblyFixture, ServeObservabilityFixture, BareGitRepoFixture {

    private static final String INSTANCE_NAME = 'gnomish-observability-restart'
    // FR10 of add-project-registry: the id begins with the project name, then the instance name
    private static final String INSTANCE_ID_PATTERN = /^widgets-gnomish-observability-restart-[0-9a-z]{6}$/

    @TempDir
    Path tempDir

    Path projectDir
    Path homeDir

    /** The registered project's serve directory for the configured instance (FR10 of add-project-registry). */
    private Path serveDir() {
        homeDir.resolve("projects/${RegisteredCloneFixture.PROJECT}/serve/${INSTANCE_NAME}")
    }
    Tracker tracker = Mock()

    def setup() {
        // FR7, FR9 of add-subscription-limit-gate: serve's startup and each feed cycle read the open
        // provider conditions; none is open in these scenarios.
        tracker.listConditions() >> []
        // FR5, FR13 of add-base-ref-resolution: a real serve startup resolves and refreshes its
        // base against a real 'origin' remote, never a bare directory or the clone's local HEAD.
        projectDir = initWorkingRepo(tempDir, 'project')
        writeMinimalProject(projectDir)
        commitAll(projectDir)
        addOrigin(projectDir, tempDir)
        homeDir = tempDir.resolve('home')
    }

    private ServeCommand newCommand() {
        def factoryProperties = testProperties(instanceName: INSTANCE_NAME)
        newDrainCommand(factoryProperties, newAssembly(factoryProperties),
                RegisteredCloneFixture.unregistered(homeDir, projectDir), fakeFactory(tracker))
    }

    private static String snapshotInstanceId(Path snapshotFile) {
        readJson(snapshotFile).get('instance').get('instanceId').asText()
    }

    @Timeout(10)
    // Scenario: observability/serve-observability / Restart keeps the paths
    def "a restart against the same instance name keeps both paths and writes a new suffix into the data (M3)"() {
        given: 'two ServeCommand instances over the SAME project/instance name, simulating two process lifetimes'
        def firstRun = newCommand()
        def secondRun = newCommand()
        def today = LocalDate.now(ZoneOffset.UTC)
        def snapshotFile = ObservabilityPaths.snapshotFile(serveDir())
        def ledgerFile = ObservabilityPaths.ledgerFile(serveDir(), today)

        when: 'the first run drains to completion'
        firstRun.run(new DefaultApplicationArguments('serve', "--dir=$projectDir", '--drain'))

        then:
        1 * tracker.listReady(_) >> []
        1 * tracker.listOpen() >> []

        and:
        def firstInstanceId = snapshotInstanceId(snapshotFile)
        def linesAfterFirstRun = readLedgerLines(ledgerFile)
        linesAfterFirstRun.size() == 3
        firstInstanceId ==~ INSTANCE_ID_PATTERN

        when: '"restarting" — a second process, over the same project/instance name, also drains'
        secondRun.run(new DefaultApplicationArguments('serve', "--dir=$projectDir", '--drain'))

        then:
        1 * tracker.listReady(_) >> []
        1 * tracker.listOpen() >> []

        and: 'the snapshot path is unchanged, and its data now carries a DIFFERENT per-process suffix'
        Files.exists(snapshotFile)
        def secondInstanceId = snapshotInstanceId(snapshotFile)
        secondInstanceId ==~ INSTANCE_ID_PATTERN
        secondInstanceId != firstInstanceId

        and: 'the ledger continues in the SAME file — appended, not replaced — with the second run\'s own id'
        Files.exists(ledgerFile)
        def linesAfterSecondRun = readLedgerLines(ledgerFile)
        linesAfterSecondRun.size() == 6
        linesAfterSecondRun[0..2].collect {
            instanceIdOf(it)
        }.unique() == [firstInstanceId]
        linesAfterSecondRun[3..5].collect {
            instanceIdOf(it)
        }.unique() == [secondInstanceId]
    }
}
