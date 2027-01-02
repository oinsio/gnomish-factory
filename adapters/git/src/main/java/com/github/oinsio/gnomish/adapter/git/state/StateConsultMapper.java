package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.ConsultOption;
import com.github.oinsio.gnomish.domain.engine.DecisionScope;
import com.github.oinsio.gnomish.domain.engine.RecordedConsult;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The one mapping between a {@code decisionNeeded} stop's {@link RecordedConsult} and {@code
 * state.json}'s {@code consult} object ({@link StateConsultDto}), both ways (design D12 of
 * add-decision-arbiter, as amended 2026-12-07). Every sealed type is switched exhaustively with no
 * {@code default} arm, so a new outcome kind fails to compile here until it is mapped. An absent
 * {@code consult} — a request no arbiter was asked about, or a document written before the field
 * existed — reads as absent. The consult's {@code scope} (design D8 as amended 2026-12-07) is read
 * through {@link DecisionScope#fromWire}: an absent or unknown token reads as {@link
 * DecisionScope#DEFAULT}, so a decision is shown too widely before it is lost. The consult's
 * denials map both ways through {@link StateDenialMapper}, the one denial shape attempts use, written
 * on every consult and an absent list read as empty (design D20, NFR-R2 of fix-egress-denial-channel).
 *
 * <p>A decided consult that chose an option of the law writes the option's signal beside its text, and
 * one that chose the gnome's writes none (FR9 of add-signal-transitions).
 *
 * <p>Split out of {@link StateStopMapper}: the consult's outcome kinds are their own wire table.
 *
 * <p>An {@link UntrustedExit} for the same reason as {@link StateStopMapper}: it writes the consult's
 * chosen option, rationale and reason verbatim into the branch document, and re-mints each one as
 * branch text on the way back (design D3 of type-untrusted-text).
 *
 * <p>Implements FR5, FR6, FR9, NFR-R1 of add-decision-arbiter; FR20, NFR-R2 of
 * fix-egress-denial-channel.
 */
@UntrustedExit
final class StateConsultMapper {

    private StateConsultMapper() {}

    static @Nullable StateConsultDto toDto(@Nullable RecordedConsult consult) {
        return consult == null ? null : written(consult);
    }

    static @Nullable RecordedConsult fromDto(@Nullable StateConsultDto dto) {
        return dto == null ? null : read(dto, EnvelopePaths.STATE_FILE);
    }

    /**
     * The wire form of a present consult: the one a round's stop writes into {@code state.json}, and
     * the one the task record's recorded escalation writes into {@code task.json} ({@link
     * TaskEscalationMapper}; design D17 of add-decision-arbiter, as amended at task 7.1a).
     */
    static StateConsultDto written(RecordedConsult consult) {
        String author = consult.author();
        String scope = consult.scope().wire();
        String at = consult.at().toString();
        List<StateDenialDto> denials = StateDenialMapper.toDtos(consult.denials());
        return switch (consult.outcome()) {
            case RecordedConsult.Decided decided ->
                new StateConsultDto.Decided(
                        "decided",
                        author,
                        scope,
                        at,
                        decided.chosen().wording().raw(),
                        signalOf(decided.chosen()),
                        rawOrNull(decided.rationale()),
                        denials);
            case RecordedConsult.CannotDecide cannot ->
                new StateConsultDto.CannotDecide(
                        "cannotDecide", author, scope, at, cannot.reason().raw(), denials);
            case RecordedConsult.CannotConsult failed ->
                new StateConsultDto.CannotConsult(
                        "cannotConsult", author, scope, at, failed.reason().raw(), denials);
        };
    }

    /**
     * The present consult a wire form names, its texts re-minted as branch-document text.
     *
     * @param dto the wire form; never null
     * @param file the name of the file the consult was read from, named in a refusal
     * @return the consult; never null
     * @throws MalformedStateFileException if a decided consult's signal is not a signal name
     */
    static RecordedConsult read(StateConsultDto dto, String file) {
        return switch (dto) {
            case StateConsultDto.Decided decided ->
                new RecordedConsult(
                        decided.author(),
                        scopeOf(decided.scope()),
                        Instant.parse(decided.at()),
                        new RecordedConsult.Decided(chosen(decided, file), textOrNull(decided.rationale())),
                        StateDenialMapper.fromDtos(decided.denials()));
            case StateConsultDto.CannotDecide cannot ->
                new RecordedConsult(
                        cannot.author(),
                        scopeOf(cannot.scope()),
                        Instant.parse(cannot.at()),
                        new RecordedConsult.CannotDecide(UntrustedText.branchDocument(cannot.reason())),
                        StateDenialMapper.fromDtos(cannot.denials()));
            case StateConsultDto.CannotConsult failed ->
                new RecordedConsult(
                        failed.author(),
                        scopeOf(failed.scope()),
                        Instant.parse(failed.at()),
                        new RecordedConsult.CannotConsult(UntrustedText.branchDocument(failed.reason())),
                        StateDenialMapper.fromDtos(failed.denials()));
        };
    }

    /** The signal the chosen option gives, written only for an option of the law (NFR-R3). */
    private static @Nullable String signalOf(ConsultOption chosen) {
        return chosen instanceof ConsultOption.Law law ? law.signal().name() : null;
    }

    /** The option a decided consult chose: the law's when a signal is recorded beside it, else the gnome's. */
    private static ConsultOption chosen(StateConsultDto.Decided decided, String file) {
        UntrustedText text = UntrustedText.branchDocument(decided.chosen());
        return decided.signal() == null
                ? new ConsultOption.Gnome(text)
                : new ConsultOption.Law(text, StateVisitMapper.signal(decided.signal(), file, "consult.signal"));
    }

    /** An absent or unknown scope token reads as the default: shown too widely before it is lost (D8). */
    private static DecisionScope scopeOf(@Nullable String token) {
        return Optional.ofNullable(token).flatMap(DecisionScope::fromWire).orElse(DecisionScope.DEFAULT);
    }

    private static @Nullable String rawOrNull(@Nullable UntrustedText text) {
        return text == null ? null : text.raw();
    }

    private static @Nullable UntrustedText textOrNull(@Nullable String text) {
        return text == null ? null : UntrustedText.branchDocument(text);
    }
}
