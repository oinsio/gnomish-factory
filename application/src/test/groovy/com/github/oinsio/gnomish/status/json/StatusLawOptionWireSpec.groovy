package com.github.oinsio.gnomish.status.json

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RefusedSignal
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.status.StatusLawReading
import com.github.oinsio.gnomish.status.StatusReport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The status document says which options of a decision request the law added and which signal a
 * decision gave (FR9, UX3 of add-signal-transitions; design D8, D16): the round's stop, the last
 * escalation and the last decision each carry them, and a document with none of them keeps its bytes.
 */
class StatusLawOptionWireSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-27T10:15:30Z')
    private static final UntrustedText QUESTION = UntrustedText.agent('Ship it?')
    private static final List<UntrustedText> GNOMES = [UntrustedText.agent('yes')]
    private static final Signal REPLAN = new Signal('plan-invalid')
    private static final ConsultOptions WITH_LAW = new ConsultOptions(GNOMES, [
        new ConsultOption.Law(UntrustedText.manifest('Return the plan'), REPLAN)
    ])
    private static final String LAW_OPTIONS = '[{"text":"Return the plan","signal":"plan-invalid"}]'

    private static String serialized(ConsultOptions options, Signal signal) {
        def asked = new EscalationReport.DecisionNeeded(QUESTION, options)
        def round = AttemptRecords.of(0, AttemptRecord.Result.DECISION_NEEDED, AT, [], ExecutorUsage.none(), [], new Stop.DecisionNeeded(QUESTION, options, null))
        def state = StartStates.inFirstVisit(new Position.AtStage('implement'), 0, [round], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 1)
        def decision = new Decision('Return the plan', 'implement', 'claude', AT, asked, DecisionScope.TASK, null, Optional.ofNullable(signal))
        def context = new TaskContext('task-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [decision])
        new StatusReportJsonMapper().serialize(
                StatusReport.build(context, state, new StatusLawReading.OfRun(RuleFreeLaw.DEFINITION), asked, null, []))
    }

    private static JsonNode document(ConsultOptions options, Signal signal) {
        new ObjectMapper().readTree(serialized(options, signal))
    }

    // Scenario: observability/status-report / The law's options and a decision's signal are shown
    // FR9, UX3: the origin of an option and the signal of a decision reach the machine reader too
    def "the options the law added are listed apart from the gnome's, and the last decision names its signal"() {
        when:
        def doc = document(WITH_LAW, REPLAN)
        def stop = doc.get('currentStage').get('attempts').get(0).get('stop')

        then:
        stop.get('options').toString() == '["yes"]'
        stop.get('lawOptions').toString() == LAW_OPTIONS
        doc.get('lastEscalation').get('options').toString() == '["yes"]'
        doc.get('lastEscalation').get('lawOptions').toString() == LAW_OPTIONS
        doc.get('lastDecision').get('signal').textValue() == 'plan-invalid'

        and: 'the typed document reads back what it wrote'
        StatusJson.mapper().readValue(stop.toString(), StopDto).lawOptions() == [
            new LawOptionDto('Return the plan', 'plan-invalid')
        ]
    }

    // Scenario: observability/status-report / The law's options and a decision's signal are shown
    // NFR-R3: additive, omitted when the law added none and the decision gave none
    def "a request of the gnome's options alone writes none of the new fields and reads as none"() {
        when:
        def json = serialized(ConsultOptions.ofGnome(GNOMES), null)

        then:
        !json.contains('lawOptions')
        !json.contains('"signal"')
        StatusJson.mapper().readValue('{"type":"decisionNeeded","question":"Q?","options":[]}', StopDto).lawOptions() == null
    }

    // D11 of add-signal-transitions, as amended during task 7.2: the escalation that follows shows the stop
    def "a transition a limit refused is not shown: the document is the one of the same task without it"() {
        given:
        def state = StartStates.at('implement')
        def refused = state.refusing(new RefusedSignal(new EntryReason(new RuleRef('implement', REPLAN), SignalSource.ARBITER), []))
        def context = new TaskContext('task-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])

        when:
        def documents = [state, refused].collect {
            new StatusReportJsonMapper().serialize(
            StatusReport.build(context, it, new StatusLawReading.OfRun(RuleFreeLaw.DEFINITION), null, null, []))
        }

        then:
        refused.refusedTransition().isPresent()
        documents[0] == documents[1]
    }
}
