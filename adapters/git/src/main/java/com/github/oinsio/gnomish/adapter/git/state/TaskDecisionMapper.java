package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DecisionScope;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * Maps the domain's {@link Decision} to and from {@code task.json}'s {@code decisions[]} entries
 * ({@link TaskDecisionDto}) for {@link TaskJsonMapper}, the one reader and writer of the document. A
 * decision that answers a decision request carries the question and options it answers (design D4
 * as amended 2026-11-21, D8 row "The question a decision answers" of extract-agent-round-runner);
 * an entry written before they existed reads with none and is written back unchanged.
 *
 * <p>Moved out of {@link TaskJsonMapper} when the entries gained the question, as {@link
 * TaskEscalationMapper} was: the decision entry is its own part of the wire contract with its own
 * round-trip spec ({@code TaskJsonDecisionQuestionSpec}).
 *
 * <p>Annotated {@link UntrustedExit} like {@link TaskJsonMapper}: it writes the question and the
 * options verbatim into the branch document, and re-mints each as branch text on the way back
 * (design D3 of type-untrusted-text).
 *
 * <p>The decision's scope (design D8 of add-decision-arbiter, as amended 2026-12-07) is written as
 * its {@link DecisionScope#wire()} token when it is not the default and omitted when it is; on the
 * way back an absent token and one {@link DecisionScope#fromWire} does not know both read as
 * {@link DecisionScope#DEFAULT}, task. Omitting the default keeps a task-scoped entry the bytes it
 * had before the field existed, so an old document is written back unchanged. An entry whose scope
 * is {@code stage} but which names no stage — absent or blank; no producer writes one, but the
 * document can be edited by hand — reads as task too, beside the unknown-token arm: shown too widely
 * before lost (D8 as amended 2026-12-07, task 5.3a). {@link Decision} refuses that pair, so this is
 * the one place it is judged.
 *
 * <p>The decision's {@code supersedes} number (design D8 of add-decision-arbiter, second amendment of
 * 2026-12-07) is written as the decision carries it and omitted when it overrules none. It is read
 * here, where the whole list is read, because only the list knows a record's position: record
 * {@code n} (counted from one) may name records {@code 1..n-1}, and a number naming no earlier
 * record — itself, a later one, one past the list, or below one — reads as absent (the delta of
 * {@code git-task-persistence}: "the number of an earlier record, its position in the task's
 * decision list counted from one"). Every reader of the document therefore receives a list whose
 * every {@code supersedes} names an earlier record, and the rendering (task 5.3) needs no check of
 * its own.
 *
 * <p>Implements FR3, FR4 of add-git-workflow; FR9, NFR-R2 of extract-agent-round-runner; FR9 of
 * add-decision-arbiter.
 */
@UntrustedExit
final class TaskDecisionMapper {

    private TaskDecisionMapper() {}

    static List<TaskDecisionDto> toDtos(List<Decision> decisions) {
        return decisions.stream().map(TaskDecisionMapper::toDto).toList();
    }

    static List<Decision> fromDtos(List<TaskDecisionDto> decisions) {
        return IntStream.range(0, decisions.size())
                .mapToObj(index -> fromDto(decisions.get(index), index + 1))
                .toList();
    }

    private static TaskDecisionDto toDto(Decision decision) {
        EscalationReport.DecisionNeeded answers = decision.answers();
        return new TaskDecisionDto(
                decision.body(),
                decision.author(),
                decision.stage(),
                decision.time() == null ? null : decision.time().toString(),
                answers == null ? null : answers.question().raw(),
                answers == null ? null : StateLawOptionMapper.gnomeTexts(answers.options()),
                answers == null ? null : StateLawOptionMapper.toDtos(answers.options()),
                wireScope(decision.scope()),
                decision.supersedes(),
                decision.signal().map(Signal::name).orElse(null));
    }

    /** The default scope is omitted, so a task-scoped entry keeps its pre-scope bytes (D8). */
    private static @Nullable String wireScope(DecisionScope scope) {
        return scope == DecisionScope.DEFAULT ? null : scope.wire();
    }

    /**
     * An absent token and an unknown one both read as the default, task, and so does a stage scope
     * naming no stage (D8 as amended 2026-12-07).
     */
    private static DecisionScope readScope(@Nullable String token, @Nullable String stage) {
        DecisionScope scope =
                Optional.ofNullable(token).flatMap(DecisionScope::fromWire).orElse(DecisionScope.DEFAULT);
        boolean namesNoStage = stage == null || stage.isBlank();
        return scope == DecisionScope.STAGE && namesNoStage ? DecisionScope.TASK : scope;
    }

    /**
     * The number an entry at {@code position} overrules: one naming an earlier record, else none (D8,
     * second amendment of 2026-12-07).
     */
    private static @Nullable Integer readSupersedes(@Nullable Integer number, int position) {
        return number != null && number >= 1 && number < position ? number : null;
    }

    /**
     * Rebuilds a decision as recorded: an entry with a question answers the request it names, the
     * question and options re-minted as the branch's text; an entry without one answers none. Its
     * {@code supersedes} is read against its {@code position} in the list, counted from one.
     */
    private static Decision fromDto(TaskDecisionDto dto, int position) {
        String field = "decision #" + position;
        Instant at = dto.at() == null ? null : Instant.parse(dto.at());
        return new Decision(
                dto.body(),
                dto.stage(),
                dto.author(),
                at,
                answers(dto, field),
                readScope(dto.scope(), dto.stage()),
                readSupersedes(dto.supersedes(), position),
                Optional.ofNullable(dto.signal())
                        .map(signal -> StateVisitMapper.signal(signal, EnvelopePaths.TASK_FILE, field + ".signal")));
    }

    private static EscalationReport.@Nullable DecisionNeeded answers(TaskDecisionDto dto, String field) {
        String question = dto.question();
        if (question == null) {
            return null;
        }
        List<String> options = dto.options() == null ? List.of() : dto.options();
        return new EscalationReport.DecisionNeeded(
                UntrustedText.branchDocument(question),
                StateLawOptionMapper.fromDtos(options, dto.lawOptions(), EnvelopePaths.TASK_FILE, field));
    }
}
