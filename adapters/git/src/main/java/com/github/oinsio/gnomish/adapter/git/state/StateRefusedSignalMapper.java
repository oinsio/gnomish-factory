package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.RefusedSignal;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The wire form of a signal whose transition was refused, the root {@code refusedTransition} of {@code
 * state.json} ({@link StateRefusedSignalDto}; design D11 of add-signal-transitions), omitted by a state
 * that records none. The rule and the source are read as {@link StateVisitMapper} reads them for a
 * visit, and the findings through {@link StateSignalFindingMapper}.
 *
 * <p>Implements FR7, FR9, NFR-R2, NFR-R3 of add-signal-transitions.
 */
final class StateRefusedSignalMapper {

    private static final String FIELD = "refusedTransition";

    private StateRefusedSignalMapper() {}

    /** The wire refusal; none when the state records none (NFR-R3). */
    static @Nullable StateRefusedSignalDto toDto(Optional<RefusedSignal> refused) {
        return refused.map(signal -> new StateRefusedSignalDto(
                        signal.reason().rule().stage(),
                        signal.reason().rule().signal().name(),
                        signal.reason().source().wire(),
                        StateSignalFindingMapper.toDtos(signal.findings())))
                .orElse(null);
    }

    /**
     * The refusal {@code dto} records, none when the document has none.
     *
     * @throws MalformedStateFileException if a field is missing or no wire word, a finding is broken, or
     *     findings stand beside a decision's signal
     */
    static Optional<RefusedSignal> fromDto(@Nullable StateRefusedSignalDto dto) {
        if (dto == null) {
            return Optional.empty();
        }
        var reason = StateVisitMapper.reason(dto.stage(), dto.signal(), dto.source(), EnvelopePaths.STATE_FILE, FIELD);
        var findings = StateSignalFindingMapper.fromDtos(dto.findings(), EnvelopePaths.STATE_FILE, FIELD);
        try {
            return Optional.of(new RefusedSignal(reason, findings));
        } catch (IllegalArgumentException e) {
            throw new MalformedStateFileException(
                    EnvelopePaths.STATE_FILE, FIELD + " is not a recorded refusal: " + e.getMessage());
        }
    }
}
