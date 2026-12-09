package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.console.ConsoleIO
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, NFR-S1 of add-board-command (task 3.2, design D8): {@link BoardCommand} resolves the
 * tracker from {@code --dir}'s {@code .gnomish/config.yaml} exactly like {@code take}/{@code
 * serve}, mints a throwaway {@link com.github.oinsio.gnomish.app.port.tracker.InstanceId} purely
 * to satisfy {@link TrackerAdapterFactory#create}'s constructor contract, and calls only {@code
 * listReady}/{@code listOpen} — NEVER a write method (NG3). {@link RecordingReadOnlyTracker}
 * fails the test the instant any write method is invoked, so NG3 is proven by construction, not
 * merely by the test happening to pass.
 */
class BoardCommandSpec extends Specification implements ApplicationArgumentsFixture, StdoutCaptureFixture {

    private static final String INSTANCE_NAME = 'board-instance'

    @TempDir
    Path tempDir

    Path projectDir

    def setup() {
        projectDir = GnomishProjectFixture.writeGnomishProject(tempDir.resolve('project'))
    }

    // Task 5.1 note (from AbortLifecycleFixture): tracker.type is 'github' purely to satisfy
    // TrackerSeamValidator's registered-type + matching-subsection check via the permissive
    // TrackerValidatorStub; this spec's own trackerAdapterRegistry below overrides which adapter
    // actually backs 'github' for the run, resolving RecordingReadOnlyTracker instead of a real
    // GitHub adapter.
    private BoardCommand newCommand(RecordingReadOnlyTracker tracker) {
        commandBackedBy(new RecordingTrackerAdapterFactory(tracker))
    }

    private BoardCommand commandBackedBy(RecordingTrackerAdapterFactory factory) {
        commandBackedBy(factory, liveConsole())
    }

    private BoardCommand commandBackedBy(RecordingTrackerAdapterFactory factory, ConsoleIO console) {
        new BoardCommand(
                Clock.fixed(Instant.parse('2026-08-05T00:00:00Z'), ZoneOffset.UTC),
                new FactoryProperties(INSTANCE_NAME, null, null, null),
                RegisteredCloneFixture.scope(
                        RegisteredCloneFixture.unregistered(tempDir.resolve('gnomish-home'), projectDir), INSTANCE_NAME),
                new TrackerWiring([github: factory], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                console)
    }

    // F92: scenario text aligned to what this test asserts
    // Scenario: observability/tracker-board / Tracker resolved from the --dir config root
    // Scenario: observability/tracker-board / The board never writes to the tracker
    // Scenario: observability/tracker-board / No per-row fetch beyond the two list calls
    // Scenario: observability/tracker-board / The ready window defaults to 50
    def "resolves the tracker from --dir's config, minting an InstanceId passed to the factory, and calls only listReady/listOpen/listConditions"() {
        given:
        def ready = [
            new ReadyTask(new TaskRef('t-1'), AbortFacts.none(), false, false, UntrustedText.tracker('Add widgets'))
        ]
        def open = [
            new OpenTask(new TaskRef('t-2'), new TrackerTaskState.Working('someone'), null, UntrustedText.tracker('Fix gizmos'))
        ]
        def tracker = new RecordingReadOnlyTracker(ready, open)
        def factory = new RecordingTrackerAdapterFactory(tracker)
        def command = commandBackedBy(factory)

        when:
        command.run(args('board', "--dir=${projectDir}".toString()))

        then: 'the tracker was resolved with a minted, non-blank instance id — never used to write'
        factory.capturedInstanceId != null
        // FR10 of add-project-registry: the id names the project first, then the instance
        factory.capturedInstanceId.startsWith("${RegisteredCloneFixture.PROJECT}-${INSTANCE_NAME}-")

        and: 'exactly one listReady, one listOpen and one listConditions call were made (NFR-P1), nothing else'
        tracker.listReadyCalls == 1
        tracker.listOpenCalls == 1
        tracker.listConditionsCalls == 1
        tracker.lastLimit == 50
    }

    // Scenario: observability/tracker-board / The ready window defaults to 50
    def "passes --limit through to listReady"() {
        given:
        def tracker = new RecordingReadOnlyTracker([], [])
        def command = newCommand(tracker)

        when:
        command.run(args('board', "--dir=${projectDir}".toString(), '--limit=7'))

        then:
        tracker.lastLimit == 7
    }

    // FR3 (task 3.2): truncated is `ready.size() == limit`. A fetch that fills the window exactly
    // is reported truncated; a short fetch is not.
    // Scenario: observability/tracker-board / Truncated window is honest
    // Scenario: observability/tracker-board / A full window states no truncation
    def "marks the window truncated only when the fetched ready count equals the limit"() {
        given:
        def ready = (1..readyCount).collect {
            new ReadyTask(new TaskRef("r-$it".toString()), AbortFacts.none(), false, false, UntrustedText.tracker("t-$it".toString()))
        }
        def command = newCommand(new RecordingReadOnlyTracker(ready, []))

        when:
        def out = captureStdout {
            command.run(args('board', "--dir=${projectDir}".toString(), '--limit=2'))
        }

        then:
        out.contains('truncated') == expectTruncated

        where:
        readyCount || expectTruncated
        2 || true
        1 || false
    }

    // FR6 (task 3.2): the --json flag selects the JSON projection; its absence selects the text
    // board. The two surfaces are distinct, so the ternary is proven to branch on the flag.
    def "emits JSON with --json and the text board without it"() {
        given:
        def command = newCommand(new RecordingReadOnlyTracker(
                        [
                            new ReadyTask(new TaskRef('r-1'), AbortFacts.none(), false, false, UntrustedText.tracker('Add widgets'))
                        ], []))

        when: 'run once with --json and once without'
        def baseFlags = [
            'board',
            "--dir=${projectDir}".toString()
        ]
        def out = captureStdout {
            command.run(args((json ? baseFlags + '--json' : baseFlags) as String[]))
        }

        then:
        def printed = out.trim()
        printed.startsWith(firstChar)
        printed.startsWith('{') == json

        where:
        json || firstChar
        true || '{'
        false || 'Ready ('
    }

    def "output is a smoke-testable summary containing ready/working ids and titles"() {
        given:
        def ready = [
            new ReadyTask(new TaskRef('ready-42'), AbortFacts.none(), false, false, UntrustedText.tracker('Add widgets'))
        ]
        def open = [
            new OpenTask(new TaskRef('working-7'), new TrackerTaskState.Working('someone'), null, UntrustedText.tracker('Fix gizmos'))
        ]
        def tracker = new RecordingReadOnlyTracker(ready, open)
        def command = newCommand(tracker)

        when:
        def printed = captureStdout {
            command.run(args('board', "--dir=${projectDir}".toString()))
        }

        then:
        printed.contains('ready-42')
        printed.contains('Add widgets')
        printed.contains('working-7')
        printed.contains('Fix gizmos')
    }


    // FR5, UX3 of harden-untrusted-text-sinks: the `--json` board is read by a parser, so it goes
    // out on the console owner's machine path — byte for byte, the tracker's own issue title
    // included. A board row's title is attacker-influenced text: on the human path the U+202E
    // below would arrive named as the six characters \u202E, which is right for a terminal and
    // would corrupt the document for a parser — JSON escapes its own metacharacters and leaves
    // this one alone. Asserting the path, not just the shape, is what keeps the two apart.
    def "FR5, UX3: the --json board goes out on the machine path, the title byte for byte"() {
        given: 'a ready row whose tracker title carries a bidirectional override'
        def title = 'Add widgets \u202Enow'
        def tracker = new RecordingReadOnlyTracker(
                [
                    new ReadyTask(new TaskRef('r-1'), AbortFacts.none(), false, false, UntrustedText.tracker(title))
                ], [])
        def console = new ScriptedConsoleIO()
        def command = commandBackedBy(new RecordingTrackerAdapterFactory(tracker), console)

        when:
        command.run(args('board', "--dir=${projectDir}".toString(), '--json'))

        then: 'one document, and it went out on the machine path — nothing on the human one'
        console.printedMachine == console.printed
        console.printedMachine.size() == 1

        and: "the mapper's own bytes for the title, the override intact"
        console.printedMachine[0].contains('"title" : "' + title + '"')
    }
}
