package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimVersion
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.board.BoardComposition
import com.github.oinsio.gnomish.board.json.BoardJsonMapper
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR5 of add-dashboard-page (task 2.2, design D7): the dashboard's future board section (task
 * 4.x) will resolve its own {@link com.github.oinsio.gnomish.app.port.tracker.Tracker}/{@link
 * TrackerConfig} from {@code --dir} exactly as {@link BoardCommand} does and then call {@link
 * BoardComposition#compose} directly, so this spec proves the seam both callers share actually
 * agrees with {@code BoardCommand}'s own model for the same tracker state: {@link BoardCommand}
 * is run end-to-end (the closest thing to ground truth for "what {@code gnomish board} shows"
 * until the real dashboard caller exists), and its JSON output is compared against a standalone
 * {@link BoardComposition#compose} call standing in for the dashboard — same {@link
 * com.github.oinsio.gnomish.app.port.tracker.Tracker} fixture, same {@link TrackerConfig}
 * resolution, same {@link Clock}, same {@code readyLimit} (the board CLI's 50-row default,
 * chosen here since task 4.x has not yet fixed the dashboard's own limit — a reasonable stand-in
 * that also avoids truncation with this spec's small fixture). The fixture includes an in-backoff
 * Ready row so the comparison actually exercises equal backoff deadlines, not just structurally
 * empty agreement.
 *
 * <p>Implements FR5 of add-dashboard-page.
 */
class BoardCompositionAgreementSpec extends Specification implements ApplicationArgumentsFixture, StdoutCaptureFixture {

    private static final String INSTANCE_NAME = 'board-instance'
    private static final Instant NOW = Instant.parse('2026-08-05T00:00:00Z')
    private static final Instant BACKOFF_LAST_ABORT_AT = NOW - Duration.ofMinutes(1)

    @TempDir
    Path tempDir

    Path projectDir

    def setup() {
        projectDir = GnomishProjectFixture.writeGnomishProject(tempDir.resolve('project'), 3)
    }

    // Scenario: observability/dashboard-page / Backoff annotation matches the board command
    def "the dashboard's BoardComposition.compose call agrees with gnomish board's own model for the same tracker state, including the in-backoff deadline"() {
        given: 'the same tracker state (an in-backoff Ready row, a plain Ready row, a Working row, an AwaitingHuman row) shared by both callers'
        def ready = [
            new ReadyTask(new TaskRef('r-1'), new AbortFacts(1, BACKOFF_LAST_ABORT_AT), false, false, UntrustedText.tracker('Fix flaky spec')),
            new ReadyTask(new TaskRef('r-2'), AbortFacts.none(), false, false, UntrustedText.tracker('Add widgets'))
        ]
        def open = [
            new OpenTask(new TaskRef('w-1'), new TrackerTaskState.Working('someone'),
            new ClaimVersion('marker-1', NOW - Duration.ofMinutes(3), new ClaimEpoch(1)), UntrustedText.tracker('Refactor retry module')),
            new OpenTask(new TaskRef('h-1'), new TrackerTaskState.AwaitingHuman(ParkReason.ESCALATION), null, UntrustedText.tracker('Needs a decision'))
        ]
        def tracker = new RecordingReadOnlyTracker(ready, open)
        def factory = new RecordingTrackerAdapterFactory(tracker)
        def clock = Clock.fixed(NOW, ZoneOffset.UTC)
        def factoryProperties = new FactoryProperties(
                INSTANCE_NAME, null, new FactoryProperties.Tracker(Duration.ofMinutes(2), Duration.ofHours(1)), null)
        def trackerValidatorRegistry = TrackerValidatorStub.acceptingGithubSource()
        def boardCommand = new BoardCommand(
                clock, factoryProperties,
                RegisteredCloneFixture.scope(RegisteredCloneFixture.unregistered(projectDir.resolveSibling('gnomish-home'), projectDir)),
                new TrackerWiring([github: factory], MapSecretsProvider.NONE, trackerValidatorRegistry, VirtualTimeEquipment.create()),
                liveConsole())

        and: 'the board CLI\'s default readyLimit (50), stood in for as the dashboard\'s own choice too'
        int readyLimit = 50

        when: 'gnomish board is run end-to-end, as BoardCommand would be invoked, capturing its JSON output'
        def out = new ByteArrayOutputStream()
        def originalOut = System.out
        System.out = new PrintStream(out)
        boardCommand.run(args('board', "--dir=${projectDir}".toString(), '--json'))
        System.out = originalOut
        String commandJson = out.toString().trim()

        and: 'the dashboard resolves its own Tracker/TrackerConfig from the same --dir and calls BoardComposition.compose directly'
        PipelineDefinition definition = TakeCommandSupport.loadPipeline(projectDir, trackerValidatorRegistry)
        TrackerConfig trackerConfig = TakeCommandSupport.requireTrackerConfig(definition)
        def dashboardModel = BoardComposition.compose(tracker, trackerConfig, factoryProperties.tracker(), clock, readyLimit,
                FeedProviderConditions.over(tracker, definition, [:], clock))
        String dashboardJson = new BoardJsonMapper().serialize(dashboardModel)

        then: 'both callers agree on the exact same board data, deadline included'
        dashboardJson == commandJson

        and: 'the agreement is not vacuous: the in-backoff deadline is actually present on both sides'
        String expectedDeadline = (BACKOFF_LAST_ABORT_AT + Duration.ofMinutes(2)).toString()
        commandJson.contains(expectedDeadline)
        dashboardJson.contains(expectedDeadline)

        cleanup:
        System.out = originalOut
    }
}
