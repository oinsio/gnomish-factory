package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Shared
import spock.lang.Specification

/**
 * Design D4 as amended 2026-11-21 and the D8 row "The question a decision answers" of
 * extract-agent-round-runner (task 2.5a; FR9, NFR-R2): a decision is built in one place. {@code
 * DecisionBuilder.answering} decides the stage it is scoped to and the question it records; the two
 * resume paths — {@code take}'s {@code ResumeDecisionCommit} and {@code run}'s {@code
 * EscalationResume} — call it, and only the branch document's reader, {@code TaskJsonMapper},
 * through its decision-entry mapper {@code TaskDecisionMapper}, rebuilds a decision as recorded. The {@code take} path hands the builder the outcome the tip
 * records ({@code bootstrap.outcome()}), never the carried-forward {@code lastEscalation}. The one
 * renderer of a decision is {@code BriefingSections.renderDecisions}, which the stage round prompt
 * (through {@code renderExecutorBriefing}), the judge prompt and the consult's prompt reach.
 *
 * <p>Which decisions a prompt renders has one owner too, {@code DecisionsInScope.of} (design D8 as
 * amended 2026-12-07 of add-decision-arbiter, task 5.3): the renderer takes its value and nothing
 * else, and only the renderer's executor briefing and the two prompt builders that call the renderer
 * directly build one, from the task's context and the prompt's stage.
 *
 * <p>A whole-tree text scan of the production Java, comments stripped, that asserts it reached every
 * listed file; a Groovy test fixture under {@code test-fixtures/src/main} that builds a decision as
 * data is outside the rule.
 *
 * <p>The supersede has one producer (design D8, second amendment of 2026-12-07, of
 * add-decision-arbiter): {@code DecisionBuilder.answering}, the only reader of a reply's {@code
 * Supersedes: #<n>} line, is handed the decisions recorded so far by both resume paths — the {@code
 * take} media pass the context their resume read loaded ({@code bootstrap.context()}) — and the one
 * report of a mistyped line — one beginning with the word that is not the line naming an earlier
 * record — is {@code ResumeDecisionCommit.reported}, which the {@code run} path calls too.
 *
 * <p>The superseded set has one owner too, {@code DecisionsInScope.supersededBy} (design D8 as
 * amended 2026-12-07, task 5.4a): the prompts' choice excludes by it and the status text's {@code
 * DecisionLines} marks by it, the entry reading asks it, and no other production file reads a record's
 * {@code supersedes()} but the branch document's decision-entry mapper.
 *
 * <p>The decision that sent the task to a stage has one reading, {@code EntryReading.of} (design D13 as
 * amended, D16 of add-signal-transitions): the engine's round alone calls it, and the briefing alone
 * reads what the request then carries.
 *
 * <p>The engine's NeedsDecision transition, {@code DecisionTransition}, is the builder's third caller,
 * through {@code DecisionBuilder.consulted} (design D7 of add-decision-arbiter).
 *
 * <p>Who wrote a decision has one owner, {@code HumanAuthor} (design D9 as amended 2026-12-07 of
 * add-decision-arbiter, task 6.2): the two human author tokens reach a record only through the type
 * {@code DecisionBuilder.answering} takes, the re-post and the cap's history judge authorship by its
 * predicate, the law loader refuses an executor under a token by it, and no other production file
 * compares a record's author.
 *
 * <p>A human's signal has one producer (design D16 of add-signal-transitions): {@code
 * DecisionBuilder.answering} reads the reply's line through {@code SignalLine}, which alone spells
 * {@code Signal:}, for the reader and for the reports that offer a stage's signals. A reply at a gate reaches the
 * builder through {@code GateReply}, on both paths and both media, and the task run alone decides from
 * the builder's answer whether the gate is approved (design D12).
 *
 * <p>FR9, NFR-R2 of extract-agent-round-runner; FR5, FR8, FR9 of add-decision-arbiter; FR10, FR12 of
 * add-signal-transitions.
 */
class DecisionOwnerSpec extends Specification {

    private static final String ENGINE = 'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/'
    private static final String APP = 'application/src/main/java/com/github/oinsio/gnomish/app/'
    private static final String BUILDER = ENGINE + 'DecisionBuilder.java'
    private static final String TASK_RUN = ENGINE + 'TaskRun.java'
    private static final String GATE_REPLY = APP + 'GateReply.java'
    private static final String GATE_APPROVAL = APP + 'CheckpointApproval.java'
    private static final String RUN_HOST = APP + 'GitResumeContinuation.java'
    private static final String RUN_CONTAINER = APP + 'ContainerResumeOutcomes.java'
    private static final String STATE = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/'
    private static final String DOCUMENT = STATE + 'TaskJsonMapper.java'
    private static final String MAPPER = STATE + 'TaskDecisionMapper.java'
    private static final String SUPERSEDE_LINE = ENGINE + 'SupersedeLine.java'
    private static final String SIGNAL_LINE = ENGINE + 'SignalLine.java'
    private static final String SIGNAL_LINES = APP + 'TransitionStoppedRender.java'
    private static final String CONSULT = ENGINE + 'DecisionTransition.java'
    private static final String TAKE = APP + 'ResumeDecisionCommit.java'
    private static final String RUN = APP + 'EscalationResume.java'
    private static final String TAKE_HOST = APP + 'TakeResumeRunner.java'
    private static final String TAKE_CONTAINER = APP + 'TakeContainerResumeRunner.java'
    private static final String RENDERER = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/briefing/BriefingSections.java'
    private static final String ROUND_PROMPT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/ExecutorPromptBuilder.java'
    private static final String JUDGE_PROMPT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/JudgePromptBuilder.java'
    private static final String CONSULT_PROMPT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/DecisionPromptBuilder.java'
    private static final String IN_SCOPE = ENGINE + 'DecisionsInScope.java'
    private static final String ENTRY_READING = ENGINE + 'EntryReading.java'
    private static final String ROUND = ENGINE + 'RoundExecution.java'
    private static final String CHECK_ROUND = ENGINE + 'PendingRound.java'
    private static final String STATUS_LINES = 'application/src/main/java/com/github/oinsio/gnomish/status/DecisionLines.java'
    private static final String AUTHORS = ENGINE + 'HumanAuthor.java'
    private static final String CAP = ENGINE + 'DecisionCapReached.java'
    private static final String NOTE = APP + 'take/TrackerAdvisoryNote.java'
    private static final String LOADER = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/pipeline/ExecutorDeclarations.java'

    /**
     * A comparison that reads a record's author: {@code x.equals(d.author())}, {@code d.author().equals(x)},
     * {@code d.author() == x} or {@code != x}; a null check, which a renderer of the author makes, is
     * not one. Only the owner of the author tokens may judge who wrote a
     * record (design D9 as amended 2026-12-07 of add-decision-arbiter).
     */
    private static final java.util.regex.Pattern AUTHOR_COMPARISON =
    ~/equals\(\s*[\w.()]*\.author\(\)\s*\)|\.author\(\)\s*(\.equals\(|[=!]=(?!\s*null\b))/

    /** The words of the line a human gives a signal by, {@code Signal:}; a method reference is not one. */
    private static final java.util.regex.Pattern SIGNAL_LITERAL = ~/Signal:(?!:)/

    @Shared
    List<File> sources = RepoSourceTree.productionSources()

    def "the scan reached the tree, and every listed file with it"() {
        expect:
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.collect {
            RepoSourceTree.relative(it)
        }.containsAll([
            BUILDER,
            SUPERSEDE_LINE,
            SIGNAL_LINE,
            SIGNAL_LINES,
            CONSULT,
            DOCUMENT,
            MAPPER,
            TAKE,
            RUN,
            TAKE_HOST,
            TAKE_CONTAINER,
            RENDERER,
            ROUND_PROMPT,
            JUDGE_PROMPT,
            CONSULT_PROMPT,
            IN_SCOPE,
            ENTRY_READING,
            ROUND,
            CHECK_ROUND,
            STATUS_LINES,
            AUTHORS,
            CAP,
            NOTE,
            LOADER,
            TASK_RUN,
            GATE_REPLY,
            GATE_APPROVAL,
            RUN_HOST,
            RUN_CONTAINER
        ])
    }

    def "FR9: '#form' is spelled in production only by #owners"() {
        when:
        def spellers = sources.findAll {
            it.name.endsWith('.java') && RepoSourceTree.code(it).contains(form)
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then:
        spellers == owners.sort()

        where:
        form || owners
        // a decision is built by the one builder; the branch document's reader rebuilds it as recorded
        'new Decision(' || [BUILDER, MAPPER]
        // what the builder makes of a reply is made by the builder, so a command carries no other pair
        'new Answer(' || [BUILDER]
        'new DecisionBuilder.Answer(' || []
        // the reply to an escalation on each path, and the reply at a gate on both, call the builder, and
        //     nothing else does (D12, D16 of add-signal-transitions)
        'DecisionBuilder.answering(' || [GATE_REPLY, TAKE, RUN]
        // the line of a directive a reply's decision does not carry is reported in one place, for both paths
        //     (D8 as amended 2026-12-07, task 5.4a, of add-decision-arbiter); at a gate the task run refuses
        //     a signal line by it, and the approval names the line it was refused for
        '.unhonoured()' || [TASK_RUN, GATE_APPROVAL, TAKE]
        'ResumeDecisionCommit.reported(' || [GATE_APPROVAL, RUN]
        // the reply at a gate reaches the approval from the four resume paths, each naming its medium
        'GateReply.fromTracker(' || [TAKE_CONTAINER, TAKE_HOST]
        'GateReply.fromOperator(' || [RUN_CONTAINER, RUN_HOST]
        // the line is read by the builder alone
        'SupersedeLine.read(' || [BUILDER]
        // a human's signal has one producer and one spelling, the line's own owner (D16 of
        //     add-signal-transitions): the builder reads it, the park reports print what it spells
        'SignalLine.read(' || [BUILDER]
        'SignalLine.spell(' || [SIGNAL_LINES]
        // a line of either directive is taken from the reply's opening by the one reading of it
        'ReplyOpening.lineOf(' || [SIGNAL_LINE, SUPERSEDE_LINE]
        // a decided arbiter consult, at the engine's one NeedsDecision transition (D7 of add-decision-arbiter)
        'DecisionBuilder.consulted(' || [CONSULT]
        // the take media reach it through ResumeDecisionCommit only
        'ResumeDecisionCommit.answerFor(' || [TAKE_HOST, TAKE_CONTAINER]
        // the one renderer, reached by the round prompt through the briefing, the judge and the consult
        'renderDecisions(' || [
            RENDERER,
            JUDGE_PROMPT,
            CONSULT_PROMPT
        ]
        // the one choice of the decisions a prompt carries (D8 of add-decision-arbiter, task 5.3)
        'DecisionsInScope.of(' || [
            RENDERER,
            JUDGE_PROMPT,
            CONSULT_PROMPT
        ]
        'renderExecutorBriefing(' || [RENDERER, ROUND_PROMPT]
        // the superseded set has one owner, which the prompts' choice and the status text call
        //     (D8 as amended 2026-12-07, task 5.4a, of add-decision-arbiter); a record's supersede is
        //     read by that owner and by the branch document's decision-entry mapper alone
        //     the entry reading asks it whether the decision that sent the task to a stage still stands
        //     (D13 as amended of add-signal-transitions)
        'supersededBy(' || [
            IN_SCOPE,
            STATUS_LINES,
            ENTRY_READING
        ]
        // which decision a stage is told sent the task to it is read once, and put into the request of a
        //     stage round; the briefing alone prints it, and a request that briefs no stage says so in
        //     words (D13, D16 of add-signal-transitions)
        'EntryReading.of(' || [ROUND]
        'new EntryExplanation.BySignal(' || [ENTRY_READING]
        'new EntryDecision.' || [ENTRY_READING]
        'new EntryExplanation.NoReason()' || [
            ENTRY_READING,
            CONSULT,
            CHECK_ROUND
        ]
        '.entryExplanation()' || [RENDERER]
        '.supersedes()' || [IN_SCOPE, MAPPER]
        // the decision entries are mapped for the one task.json reader and writer only; a spent cap
        //     names its decisions by number in that list, never copies them (D17 as amended at task
        //     7.1b of add-decision-arbiter)
        'TaskDecisionMapper.' || [DOCUMENT]
        // a human author's token is named by the type, at the one call of each resume path
        //     (D9 as amended 2026-12-07 of add-decision-arbiter)
        'HumanAuthor.TRACKER' || [GATE_REPLY, TAKE]
        'HumanAuthor.OPERATOR' || [GATE_REPLY, RUN]
        // who wrote a record is judged by the owner's predicate: the re-post and the cap's history
        'HumanAuthor.arbiterWrote(' || [CAP, NOTE]
        // the law loader refuses an executor declared under a token
        'HumanAuthor.isToken(' || [LOADER]
    }

    // FR10 of add-signal-transitions (D16): the line a human gives a signal by is spelled in one file, so
    //     what a report prints and what a reply is read by cannot drift apart
    def "FR10: the literal of the signal line appears in production only in SignalLine"() {
        when:
        def spellers = sources.findAll {
            it.name.endsWith('.java') && SIGNAL_LITERAL.matcher(RepoSourceTree.code(it)).find()
        }.collect { RepoSourceTree.relative(it) }

        then:
        spellers == [SIGNAL_LINE]
    }

    // the literal's pattern is live: it catches the spelling the owner replaced, and no method reference
    def "FR10: the signal line's pattern judges '#form' a spelling of it: #spelled"() {
        expect:
        SIGNAL_LITERAL.matcher(form).find() == spelled

        where:
        form || spelled
        '"\\nSignal: " + name' || true
        '"Signal:"' || true
        '.map(Signal::name)' || false
        'given.map(RoundSignal::signal)' || false
    }

    // FR8, FR9 of add-decision-arbiter (D9 as amended 2026-12-07): a record's author is compared only
    //     by the owner of the human author tokens
    def "FR8: a comparison of a record's author appears in production only in HumanAuthor"() {
        when:
        def comparers = sources.findAll {
            it.name.endsWith('.java') && AUTHOR_COMPARISON.matcher(RepoSourceTree.code(it)).find()
        }.collect { RepoSourceTree.relative(it) }

        then:
        comparers.every { it == AUTHORS }
    }

    // the comparison pattern is live: it catches the forms the owner replaced
    def "FR8: the author comparison pattern judges '#form' a comparison: #comparison"() {
        expect:
        AUTHOR_COMPARISON.matcher(form).find() == comparison

        where:
        form || comparison
        'arbiter.executor().registryName().equals(decision.author())' || true
        'stage.equals(d.stage()) && author.equals(d.author())' || true
        'd.author().equals("tracker")' || true
        'decision.author() == name' || true
        'decision.author() != name' || true
        'decision.author() != null ? decision.author() : "unattributed"' || false
        'String author = decision.author();' || false
    }

    // FR9 of add-decision-arbiter: the take media hand the builder the decisions their resume read loaded
    def "NFR-R2: the take path builds the decision from the outcome the tip records, never from lastEscalation"() {
        expect:
        [TAKE_HOST, TAKE_CONTAINER].every { path ->
            def code = RepoSourceTree.code(sources.find {
                RepoSourceTree.relative(it) == path
            })
            code.replaceAll(/\s+/, ' ').contains('ResumeDecisionCommit.answerFor( finalState, bootstrap.outcome(), bootstrap.context(), text,')
        }
        !RepoSourceTree.code(sources.find {
            RepoSourceTree.relative(it) == TAKE
        }).contains('lastEscalation')
    }
}
