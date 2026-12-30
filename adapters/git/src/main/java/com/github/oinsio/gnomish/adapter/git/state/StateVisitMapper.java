package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.engine.EntryReason;
import com.github.oinsio.gnomish.domain.engine.RuleRef;
import com.github.oinsio.gnomish.domain.engine.StageVisit;
import com.github.oinsio.gnomish.domain.engine.VisitOpening;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalGrammar;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import java.util.Optional;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;

/**
 * The one wire form of a {@link StageVisit} on the task branch, {@link StateVisitDto} with its
 * {@link StateEntryReasonDto}: written and read here for {@code state.json} ({@link
 * StateJsonMapper}: the root {@code visit} and {@code transitions.sinceHumanAct}) and for {@code
 * task.json} ({@link TaskEscalationMapper}: the transitions of a stopped transition's report), so a
 * visit has one form in both files (design D7, D11 of add-signal-transitions).
 *
 * <p>The visit's {@code openedBy} words are {@link VisitOpening#wire()}'s, read through {@link
 * VisitOpening#fromWire} (design D11 of model-task-run-aggregate), and the source words {@link
 * SignalSource#wire()}'s, read through {@link SignalSource#fromWire}. A read refusal names the file it was read from and the field.
 *
 * <p>Implements FR1, FR4 of model-task-run-aggregate; FR6, FR7, FR12, FR13 of add-signal-transitions.
 */
final class StateVisitMapper {

    private StateVisitMapper() {}

    /**
     * The wire visit of {@code visit}, its reason, the number of the decision that gave the signal and the
     * findings given with it written only when it carries them (NFR-R3 of add-signal-transitions).
     *
     * @param visit the visit; never null
     * @return the wire form; never null
     */
    static StateVisitDto toDto(StageVisit visit) {
        return new StateVisitDto(
                visit.number(),
                visit.opening().wire(),
                toReason(visit.reason()),
                toNumber(visit.decision()),
                StateSignalFindingMapper.toDtos(visit.findings()));
    }

    private static @Nullable Integer toNumber(OptionalInt decision) {
        return decision.isPresent() ? decision.getAsInt() : null;
    }

    private static OptionalInt fromNumber(@Nullable Integer decision) {
        return decision == null ? OptionalInt.empty() : OptionalInt.of(decision);
    }

    /** The wire form of why a signal opens a visit. */
    private static @Nullable StateEntryReasonDto toReason(Optional<EntryReason> reason) {
        return reason.map(given -> {
                    RuleRef rule = given.rule();
                    return new StateEntryReasonDto(
                            rule.stage(), rule.signal().name(), given.source().wire());
                })
                .orElse(null);
    }

    /**
     * The domain visit {@code dto} names: its number, the opening its word names, its reason, the
     * decision that gave the signal and the findings given with it. A combination no transition leaves is
     * refused by {@link StageVisit}, and the refusal names the file and the field: a signalled visit
     * without a reason, a reason on a visit opened {@code started}, {@code advanced} or {@code approved},
     * a reason of an arbiter or a human without its decision, a decision without such a reason, and
     * findings no round gave.
     *
     * @param dto the wire visit; never null
     * @param file the name of the file the visit was read from, named in a refusal
     * @param field where the visit sits in the document, named in a refusal
     * @return the domain visit; never null
     * @throws MalformedStateFileException if {@code dto} is not a recorded visit
     */
    static StageVisit fromDto(StateVisitDto dto, String file, String field) {
        VisitOpening opening = opening(dto.openedBy(), file, field);
        var reason = fromReason(dto.reason(), file, field + ".reason");
        try {
            return new StageVisit(
                    dto.number(),
                    opening,
                    reason,
                    fromNumber(dto.decision()),
                    StateSignalFindingMapper.fromDtos(dto.findings(), file, field));
        } catch (IllegalArgumentException e) {
            throw new MalformedStateFileException(file, field + " is not a recorded visit: " + e.getMessage());
        }
    }

    /** The reason {@code dto} names, every field required; empty when the document has none. */
    private static Optional<EntryReason> fromReason(@Nullable StateEntryReasonDto dto, String file, String field) {
        return Optional.ofNullable(dto)
                .map(given -> reason(given.stage(), given.signal(), given.source(), file, field));
    }

    /**
     * The rule and the source the three recorded words name, the one reading of them for a visit and for
     * a refused transition ({@link StateRefusedSignalMapper}).
     *
     * @param stage the stage that declares the rule; {@code null} when the document lacks it
     * @param signal the signal's name; {@code null} when the document lacks it
     * @param source the source word; {@code null} when the document lacks it
     * @param file the name of the file the words were read from, named in a refusal
     * @param field where the value that holds them sits in the document, named in a refusal
     * @return the rule and the source; never null
     * @throws MalformedStateFileException if a word is missing or names nothing
     */
    static EntryReason reason(
            @Nullable String stage, @Nullable String signal, @Nullable String source, String file, String field) {
        var rule = new RuleRef(present(stage, file, field + ".stage"), signal(signal, file, field + ".signal"));
        return new EntryReason(rule, source(source, file, field + ".source"));
    }

    /**
     * The signal {@code name} names, the one reading of a signal name off the task branch. A name
     * outside {@link SignalGrammar} is refused as an absent one is, and it is not carried into the
     * refusal: it is branch content.
     *
     * @param name the signal's name as read; {@code null} when the document lacks it
     * @param file the name of the file the name was read from, named in a refusal
     * @param field where the name sits in the document, named in a refusal
     * @return the signal; never null
     * @throws MalformedStateFileException if the name is missing or is not a signal name
     */
    static Signal signal(@Nullable String name, String file, String field) {
        String recorded = present(name, file, field);
        if (!SignalGrammar.admits(recorded)) {
            throw new MalformedStateFileException(file, field + " is not a signal name; " + SignalGrammar.STATEMENT);
        }
        return new Signal(recorded);
    }

    /**
     * The source {@code word} names, read through {@link SignalSource#fromWire}. The word is not
     * carried into the refusal: it is branch content.
     *
     * @param word the source word as read; {@code null} when the document lacks it
     * @param file the name of the file the word was read from, named in a refusal
     * @param field where the word sits in the document, named in a refusal
     * @return the source; never null
     * @throws MalformedStateFileException if the word is missing or names no source
     */
    static SignalSource source(@Nullable String word, String file, String field) {
        return SignalSource.fromWire(present(word, file, field))
                .orElseThrow(() -> new MalformedStateFileException(file, field + " names no signal source"));
    }

    /**
     * {@code value}, refused when the document lacks it.
     *
     * @throws MalformedStateFileException if {@code value} is null
     */
    static <T> T present(@Nullable T value, String file, String field) {
        if (value == null) {
            throw new MalformedStateFileException(file, field + " is missing");
        }
        return value;
    }

    /**
     * The opening {@code word} names, read through {@link VisitOpening#fromWire}. The word is not
     * carried into the refusal: it is branch content.
     */
    private static VisitOpening opening(@Nullable String word, String file, String field) {
        return Optional.ofNullable(word)
                .flatMap(VisitOpening::fromWire)
                .orElseThrow(() -> new MalformedStateFileException(file, field + ".openedBy names no visit opening"));
    }
}
