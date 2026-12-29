package com.github.oinsio.gnomish.adapter.agent.runner

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.github.oinsio.gnomish.app.port.agent.AgentProgressEvent
import com.github.oinsio.gnomish.executorcontract.Capability
import com.github.oinsio.gnomish.executorcontract.Describe
import com.github.oinsio.gnomish.executorcontract.EnforcementLevel
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.executorcontract.UsageProvenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * A second dialect beside the vendor's, with an event format of its own (scenario "Second dialect
 * needs no runner change"; FR2 of extract-agent-round-runner): plain words, one event per line —
 * {@code hello <model> <session>}, {@code use <tool>}, {@code done <summary>}, {@code stop <bound>},
 * {@code answer <json>} — and anything else is no event. It renders the role's input on stdin and the
 * role's word as the first argument, then one {@code --signal=<name>} per signal the request offers
 * (FR17 of add-signal-transitions) — never a session flag, a continuation on the request included —
 * declares per role how its answer is obtained ({@link #forms}: by default a file the agent writes
 * for {@code transform}, schema-enforced for {@code verdict} and {@code decision}, so both forms stay
 * under spec), states for a schema-enforced role the answer an {@code answer} event carries (the word
 * {@code malformed} is an answer that does not match its schema, the word {@code exhausted} a CLI
 * that reports its structured-output retries exhausted, and {@code declined <analysis>} a reply that
 * declines to choose with that analysis — design D18 of add-decision-arbiter), stops on a bound when a {@code stop}
 * event came, completes when a {@code done} event came, and is broken otherwise. It records what the
 * runner handed it, so a spec sees what the runner's path did without reaching into it.
 *
 * <p>Shared from {@code :test-fixtures} (M4 of extract-agent-round-runner): the runner's own specs in
 * {@code :adapters:agent} and the conformance kit's run of the runner in the composition root
 * ({@code AgentRoundRunnerConformanceSpec}) drive this one fake, so the seam the kit judges is the one
 * the runner's specs pin.
 */
final class FakeDialect implements AgentDialect<FakeEvent> {

    /** The reason of an {@code answer exhausted} event's malformed answer. */
    static final String RETRIES_EXHAUSTED = 'the CLI exhausted its structured-output retries'

    /** The word of an {@code answer} event that declines, its analysis the rest of the line. */
    static final String DECLINED = 'declined '

    /** The credential names its describe declares. */
    List<String> credentials = []

    /**
     * The capabilities its describe declares: {@code streams_progress} by default, as the vendor's
     * dialect does, so a round is held to all three bounds; a spec of a dialect that declares no
     * liveness sets none (FR16 of extract-agent-round-runner).
     */
    List<Capability> capabilities = [Capability.STREAMS_PROGRESS]

    /**
     * The configuration-directory variable its describe declares, or null for none: a variable of its
     * own by default, so the runner makes it a directory per round as it does for the vendor's (FR5 of
     * harden-verification-integrity); a spec of a dialect declaring no isolation sets null.
     */
    String configDirVariable = 'FAKE_CONFIG_DIR'

    /** The repo-policy-disabling flags its describe declares: none by default, so its argv stays its own. */
    List<String> policyFlags = []

    /** Its file form's instruction, the one the runner package words. */
    static final String FILE_INSTRUCTION = new AnswerForm.AgentFile().instruction([])

    /** Its schema-enforced form, with words that name no file. */
    static final AnswerForm SCHEMA = new AnswerForm.SchemaEnforced({ List<String> signals ->
        '=== Asking a human ===\nAsk through your final reply.\n'
    } as AnswerForm.ReplyInstruction)

    /** How its answer is obtained, per role; a spec of the other form sets the role's entry. */
    Map<Role, AnswerForm> forms = [
        (Role.TRANSFORM): new AnswerForm.AgentFile(),
        (Role.VERDICT): SCHEMA,
        (Role.DECISION): SCHEMA
    ]

    /** The wall time its usage reports, or null for none. */
    Long wallMillis

    final List<ExecutorRequest> rendered = []

    final List<String> parsed = []

    ParsedEvents<FakeEvent> judged

    @Override
    Describe describe() {
        new Describe(1, UntrustedText.subprocess('fake-1'), [
            Role.TRANSFORM,
            Role.VERDICT,
            Role.DECISION
        ], capabilities,
        JsonNodeFactory.instance.objectNode(), credentials, [], configDirVariable, policyFlags, EnforcementLevel.PROMPT_ONLY,
        true, false)
    }

    @Override
    RenderedArgv render(ExecutorRequest request) {
        rendered << request
        def inputs = request.roleInputs()
        new RenderedArgv([
            'fake-agent',
            request.role().wire()
        ] + inputs.signals().collect {
            "--signal=${it}".toString()
        }, inputs.instructions() ?: inputs.criteria() ?: inputs.question())
    }

    @Override
    ParsedLine<FakeEvent> parse(String line, ParsedEvents<FakeEvent> earlier) {
        parsed << line
        def words = line.split(' ', 2)
        def event = new FakeEvent(words[0], words.length> 1 ? words[1] : '')
        switch (event.kind) {
            case 'hello':
                return new ParsedLine<FakeEvent>([event], [
                    new AgentProgressEvent.RoundStarted(UntrustedText.agent(event.payload.split(' ')[0]))
                ])
            case 'use':
                return new ParsedLine<FakeEvent>([event], [
                    new AgentProgressEvent.ToolStarted(UntrustedText.agent(event.payload))
                ])
            case 'done':
                return new ParsedLine<FakeEvent>([event], [
                    new AgentProgressEvent.RoundFinished([:], UntrustedText.agent(event.payload))
                ])
            case ['stop', 'answer']:
                return new ParsedLine<FakeEvent>([event], [])
            default:
                return ParsedLine.nothing()
        }
    }

    @Override
    Usage usage(ParsedEvents<FakeEvent> events, Instant roundEnd) {
        new Usage(UsageProvenance.REPORTED, wallMillis, [:], [])
    }

    @Override
    AnswerForm answerForm(Role role) {
        forms[role]
    }

    @Override
    DialectAnswer answer(ExecutorRequest request, ParsedEvents<FakeEvent> events) {
        def answer = events.stamped()*.event().find { it.kind == 'answer' }
        if (answer == null) {
            return new DialectAnswer.NoReply()
        }
        if (answer.payload == 'malformed') {
            return new DialectAnswer.Malformed(UntrustedText.agent('no verdict field'))
        }
        if (answer.payload == 'exhausted') {
            return new DialectAnswer.Malformed(UntrustedText.factory(RETRIES_EXHAUSTED))
        }
        if (answer.payload.startsWith(DECLINED)) {
            return new DialectAnswer.Declined(UntrustedText.agent(answer.payload.substring(DECLINED.length())))
        }
        new DialectAnswer.Replied(new ObjectMapper().readTree(answer.payload))
    }

    @Override
    RoundStatus status(int exitCode, ParsedEvents<FakeEvent> events) {
        judged = events
        def kinds = events.stamped()*.event()
        def stop = kinds.find { it.kind == 'stop' }
        if (stop != null) {
            return new RoundStatus.LimitReached(stop.payload)
        }
        kinds.any {
            it.kind == 'done'
        } ? new RoundStatus.Completed() : new RoundStatus.Broken(UntrustedText.agent('no result event'))
    }
}

/** One event of {@link FakeDialect}: its kind word and the rest of its line. */
@groovy.transform.Immutable
final class FakeEvent {
    String kind
    String payload
}
