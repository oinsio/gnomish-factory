package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.PendingSignal;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The wire form of the signal a gate holds, the root {@code pendingSignal} of {@code state.json} ({@link
 * StatePendingSignalDto}; design D12 of add-signal-transitions): the signal, its source and its
 * findings, omitted by a state that holds none. The signal and the source are read as {@link
 * StateVisitMapper} reads them, and the findings through {@link StateSignalFindingMapper}.
 *
 * <p>Implements FR11, FR12, NFR-R3 of add-signal-transitions.
 */
final class StatePendingSignalMapper {

    private static final String FIELD = "pendingSignal";

    private StatePendingSignalMapper() {}

    /** The wire pending signal; none when the state holds none (NFR-R3). */
    static @Nullable StatePendingSignalDto toDto(Optional<PendingSignal> pending) {
        return pending.map(held -> new StatePendingSignalDto(
                        held.signal().name(), held.source().wire(), StateSignalFindingMapper.toDtos(held.findings())))
                .orElse(null);
    }

    /**
     * The pending signal {@code dto} records, none when the document has none.
     *
     * @throws MalformedStateFileException if a field is missing or no wire word, a finding is broken, or
     *     the source is one a decision speaks through, whose signal never waits at a gate
     */
    static Optional<PendingSignal> fromDto(@Nullable StatePendingSignalDto dto) {
        if (dto == null) {
            return Optional.empty();
        }
        var signal = StateVisitMapper.signal(dto.signal(), EnvelopePaths.STATE_FILE, FIELD + ".signal");
        var source = StateVisitMapper.source(dto.source(), EnvelopePaths.STATE_FILE, FIELD + ".source");
        var findings = StateSignalFindingMapper.fromDtos(dto.findings(), EnvelopePaths.STATE_FILE, FIELD);
        try {
            return Optional.of(new PendingSignal(signal, source, findings));
        } catch (IllegalArgumentException e) {
            throw new MalformedStateFileException(
                    EnvelopePaths.STATE_FILE, FIELD + " is not a recorded pending signal: " + e.getMessage());
        }
    }
}
