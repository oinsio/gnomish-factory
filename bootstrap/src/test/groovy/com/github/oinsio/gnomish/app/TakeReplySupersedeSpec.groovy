package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.briefing.BriefingSections
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.DecisionsInScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.time.Instant

/**
 * A human's reply overrules an arbiter's decision end to end (design D8, second amendment of
 * 2026-12-07, of add-decision-arbiter): a tracker reply opening with {@code Supersedes: #3} goes
 * through {@code take}'s decision resume onto the branch document as a decision superseding record
 * 3, the resume's own reader reads it back so, and the resumed round's prompt — written by the
 * prompt builder and captured as the fake agent's stdin — carries the reply and not record 3.
 *
 * <p>FR8, FR9 of add-decision-arbiter.
 */
class TakeReplySupersedeSpec extends TakeResumeSpecBase {

    private static final Instant AT = Instant.parse('2026-12-07T09:00:00Z')
    private static final String ARBITER_BODY = 'Keep the sqlite schema.'
    private static final String REPLY = 'Supersedes: #3\nMove the schema to postgres after all.'

    private static TaskContext threeRecorded(String taskId) {
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('which schema?'), ConsultOptions.ofGnome([
            UntrustedText.agent('sqlite'),
            UntrustedText.agent('postgres')
        ]))
        new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), [
            new Decision('Decision one stands.', 'build', 'tracker', AT, DecisionScope.TASK),
            new Decision('Decision two stands.', 'build', 'tracker', AT, DecisionScope.TASK),
            new Decision(ARBITER_BODY, 'build', 'claude@built-in', AT, asked, DecisionScope.STAGE)
        ])
    }

    // Scenario: pipeline/decision-arbiter / A reply overrules an advisory decision
    // Scenario: pipeline/stage-engine / Superseded decision excluded
    def "a reply opening with 'Supersedes: #3' is recorded superseding the arbiter's record, and the next round is briefed without it"() {
        given: 'a task whose third decision an arbiter made, parked on a new decision request'
        def taskId = 'PROJ-1'
        repository().createTask(threeRecorded(taskId), TaskStart.commit(cloneDir, resumableBaseRef()),
                TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        def escalated = StartStates.inFirstVisit(afterRound.position(), 1, afterRound.attempts(), afterRound.totals(), ExecutorVersions.none())
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(escalated, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        and: 'the fake agent capturing the resumed round\'s prompt'
        def capture = Files.createDirectories(tempDir.resolve('capture')).resolve('plain-round.log')
        def agent = new FactoryProperties('factory-01', FakeAgentSupport.binaryCapturingStdin('plain-round', capture), null, null)
        def runner = newTakeResumeRunner(new ByteArrayInputStream(new byte[0]), agent)
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        tracker.collectDecisions(REF) >> [
            new HumanReply(REPLY, Instant.parse('2026-12-07T10:00:00Z'))
        ]

        when:
        def result = newDecisionResume(runner, pipeline(AdvancementMode.MANUAL)).resume(
                resumeOrder(pipeline(AdvancementMode.MANUAL), taskId), bootstrap, escalated)

        then: 'one round ran and the task parked at its checkpoint'
        result instanceof TakeResult.AwaitingHuman

        and: 'the branch records the reply as decision 4, superseding record 3, its body the whole reply'
        def recorded = newTakeResumeRunner().bootstrap(cloneDir, taskId).context()
        recorded.decisions().size() == 4
        recorded.decisions()[3].body() == REPLY
        recorded.decisions()[3].supersedes() == 3
        recorded.decisions()[0..2]*.supersedes() == [null, null, null]

        and: 'the resumed round was briefed with the reply and the two others, not with record 3'
        def prompts = capture.toFile().text.split('(?m)^---$')*.trim().findAll {
            !it.isEmpty()
        }
        prompts.size() == 1
        prompts[0].contains('Move the schema to postgres after all.')
        prompts[0].contains('Decision one stands.')
        prompts[0].contains('Decision two stands.')
        !prompts[0].contains(ARBITER_BODY)

        and: 'the briefing is the one the record read back renders'
        def rendered = new StringBuilder()
        BriefingSections.renderDecisions(rendered, DecisionsInScope.of(recorded, 'build'))
        prompts[0].contains(rendered.toString().trim())
    }
}
