package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.engine.EntryReason;
import com.github.oinsio.gnomish.domain.engine.RuleRef;
import com.github.oinsio.gnomish.domain.engine.StageVisit;
import com.github.oinsio.gnomish.domain.engine.VisitOpening;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import org.jspecify.annotations.Nullable;

/**
 * The one wire form of a {@link StageVisit} on the task branch, {@link StateVisitDto} with its
 * {@link StateEntryReasonDto}: written and read here for {@code state.json} ({@link
 * StateJsonMapper}: the root {@code visit} and {@code transitions.sinceHumanAct}) and for {@code
 * task.json} ({@link TaskEscalationMapper}: the transitions of a stopped transition's report), so a
 * visit has one form in both files (design D7, D11 of add-signal-transitions).
 *
 * <p>The visit's {@code openedBy} words have one writer and one reader, both here ({@link #word},
 * {@link #opening}; design D11 of model-task-run-aggregate): a persisted format, so a word is never
 * renamed with its constant. The source words are {@link SignalSource#wire()}'s, read through
 * {@link SignalSource#fromWire}. A read refusal names the file it was read from and the field.
 *
 * <p>Implements FR1, FR4 of model-task-run-aggregate; FR6, FR7 of add-signal-transitions.
 */
final class StateVisitMapper {

    private StateVisitMapper() {}

    /**
     * The wire visit of {@code visit}, its reason written only for a visit a signal opened (NFR-R3
     * of add-signal-transitions).
     *
     * @param visit the visit; never null
     * @return the wire form; never null
     */
    static StateVisitDto toDto(StageVisit visit) {
        return new StateVisitDto(visit.number(), word(visit.opening()), toReason(visit.reason()));
    }

    private static @Nullable StateEntryReasonDto toReason(@Nullable EntryReason reason) {
        if (reason == null) {
            return null;
        }
        RuleRef rule = reason.rule();
        return new StateEntryReasonDto(
                rule.stage(), rule.signal().name(), reason.source().wire());
    }

    /**
     * The domain visit {@code dto} names: its number, the opening its word names and its reason,
     * refused when any is not a recorded visit's — a signalled visit without a reason, or a reason on
     * another visit, included.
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
            return new StageVisit(dto.number(), opening, reason);
        } catch (IllegalArgumentException e) {
            throw new MalformedStateFileException(file, field + " is not a recorded visit: " + e.getMessage());
        }
    }

    private static @Nullable EntryReason fromReason(@Nullable StateEntryReasonDto dto, String file, String field) {
        if (dto == null) {
            return null;
        }
        var rule = new RuleRef(
                present(dto.stage(), file, field + ".stage"),
                new Signal(present(dto.signal(), file, field + ".signal")));
        return new EntryReason(rule, source(dto.source(), file, field + ".source"));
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

    /** The one writer of the opening words: one word for each opening. */
    private static String word(VisitOpening opening) {
        return switch (opening) {
            case STARTED -> "started";
            case ADVANCED -> "advanced";
            case APPROVED -> "approved";
            case DECIDED -> "decided";
            case RESUMED -> "resumed";
            case SIGNALLED -> "signalled";
        };
    }

    /**
     * The one reader of the opening words: the opening {@link #word} spells as {@code token},
     * compared exactly. The word is not carried into the refusal: it is branch content.
     */
    private static VisitOpening opening(@Nullable String token, String file, String field) {
        for (VisitOpening opening : VisitOpening.values()) {
            if (word(opening).equals(token)) {
                return opening;
            }
        }
        throw new MalformedStateFileException(file, field + ".openedBy names no visit opening");
    }
}
