package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.tracker.FixedTrackerAdapterFactory
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.status.TrackerCommentLimit
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * NFR-R3, design D16 of add-decision-arbiter (the single-owner row "The tracker budget backstop"):
 * the backstop is wired where production wires it, so a real {@code take} — assembled through
 * {@code TrackerWiring.resolveTracker}, the funnel every claiming command resolves its tracker
 * through — whose agent asks a question longer than the comment budget parks with a comment the
 * in-memory tracker receives within the budget, cut head and tail, and one coded WARN names the task.
 * With the decorator removed from the funnel this spec goes red: the in-memory tracker records the
 * whole question.
 */
class CommentBudgetBackstopWiringSpec extends Specification implements TwoInstanceTakeFixture {

    private static final TaskRef REF = new TaskRef('PROJ-1')

    @TempDir
    Path tempDir

    private InMemoryTracker inMemory
    private InMemoryTrackerHarness harness

    def setup() {
        inMemory = new InMemoryTracker()
        harness = new InMemoryTrackerHarness(inMemory)
        harness.seed(REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('Ask a long question'),
                UntrustedText.tracker('ask it')), new TrackerTaskState.Ready(), AbortFacts.none())
        tracker = inMemory
        trackerFactory = new FixedTrackerAdapterFactory({ inMemory })
        writeTwoInstanceProjectFixture()
    }

    // Scenario: observability/status-report / An oversized park comment is published cut
    def "NFR-R3: a park whose question is over the comment budget reaches the tracker cut head and tail, with one WARN naming the task"() {
        given: 'a take whose agent asks a question of about 30,000 characters'
        def properties = testProperties(instanceName: 'instance-a',
        agentCliBinary: FakeAgentSupport.propertiesFor('decision-oversized').agentCliBinary())
        def command = newTakeCommand(properties, registeredClone, [github: trackerFactory])
        def logs = LogCaptureSupport.attach(CommentBudgetTracker, Level.WARN)

        when:
        def exit = runExitCode(command, takeArgs('take', 'PROJ-1', "--dir=$projectDir"))

        then: 'the task parks for a human'
        exit == 10

        and: 'the in-memory tracker received a comment within the budget, the question kept at both ends'
        def park = harness.thread(REF).find {
            it.kind() == CorrespondenceEntry.Kind.PARK
        }
        def report = park.text().substring(park.text().indexOf('): ') + 3)
        report.length() <= TrackerCommentLimit.BUDGET_CHARS
        report.contains('OVERSIZED-QUESTION-HEAD')
        report.contains('OVERSIZED-QUESTION-TAIL')
        report.readLines().count {
            it ==~ /… \[[0-9]+ characters omitted\] …/
        } == 1

        and: 'one coded WARN names the park and the task, and carries none of the question'
        def warnings = logs.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.TRACKER_TEXT_CUT_TO_BUDGET.head())
        }
        warnings.size() == 1
        warnings[0].level == Level.WARN
        warnings[0].formattedMessage.contains('tracker park of PROJ-1 carried ')
        !warnings[0].formattedMessage.contains('OVERSIZED')

        cleanup:
        logs?.detach()
    }
}
