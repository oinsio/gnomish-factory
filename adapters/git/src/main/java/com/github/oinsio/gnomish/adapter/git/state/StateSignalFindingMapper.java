package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.engine.Finding;
import com.github.oinsio.gnomish.domain.engine.FindingFingerprint;
import com.github.oinsio.gnomish.domain.engine.ResultLevel;
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The one wire form of a signal's findings on the task branch, {@link StateSignalFindingDto}, shared by
 * the visit the signal opened ({@link StateVisitMapper}), the pending signal of a gate ({@link
 * StatePendingSignalMapper}), a refused signal ({@link StateRefusedSignalMapper}) and the report of a
 * transition stopped for no progress ({@link TaskEscalationMapper}). The texts go through {@link
 * StateFindingMapper}, the one finding shape of the document. The level words are {@link ResultLevel#wire()}'s, read through {@link
 * ResultLevel#fromWire}.
 *
 * <p>The fingerprint is written as recorded and read through {@link FindingFingerprint#recorded}, this
 * class being its one caller: it is never computed again, since the document does not hold the texts it
 * was made of.
 *
 * <p>Implements FR12, FR13, FR14 of add-signal-transitions.
 */
final class StateSignalFindingMapper {

    private StateSignalFindingMapper() {}

    /** The wire findings in the order written; none for no finding, so the document carries no field (NFR-R3). */
    static @Nullable List<StateSignalFindingDto> toDtos(List<VerdictAnswer.Result> findings) {
        if (findings.isEmpty()) {
            return null;
        }
        return findings.stream().map(StateSignalFindingMapper::toDto).toList();
    }

    private static StateSignalFindingDto toDto(VerdictAnswer.Result result) {
        return new StateSignalFindingDto(
                result.level().wire(),
                StateFindingMapper.toDtos(List.of(result.finding())).getFirst(),
                result.fingerprint().map(FindingFingerprint::value).orElse(null));
    }

    /**
     * The findings {@code dtos} records, none when the document has none.
     *
     * @param dtos the wire findings; {@code null} when the document has no such field
     * @param file the name of the file they were read from, named in a refusal
     * @param field where the value that holds them sits in the document, named in a refusal
     * @return the findings in the order written; never null
     * @throws MalformedStateFileException if an entry is broken; the refusal names its place and repeats
     *     nothing of it, since it is branch content
     */
    static List<VerdictAnswer.Result> fromDtos(
            @Nullable List<@Nullable StateSignalFindingDto> dtos, String file, String field) {
        if (dtos == null) {
            return List.of();
        }
        var findings = new ArrayList<VerdictAnswer.Result>();
        for (int i = 0; i < dtos.size(); i++) {
            String entry = field + ".findings[" + i + "]";
            findings.add(fromDto(StateVisitMapper.present(dtos.get(i), file, entry), file, entry));
        }
        return findings;
    }

    private static VerdictAnswer.Result fromDto(StateSignalFindingDto dto, String file, String entry) {
        var level = ResultLevel.fromWire(StateVisitMapper.present(dto.level(), file, entry + ".level"))
                .orElseThrow(() -> new MalformedStateFileException(file, entry + ".level names no finding level"));
        var finding = finding(StateVisitMapper.present(dto.finding(), file, entry + ".finding"), file, entry);
        return new VerdictAnswer.Result(level, finding, fingerprint(dto.fingerprint(), file, entry));
    }

    private static Finding finding(StateFindingDto dto, String file, String entry) {
        String field = entry + ".finding.message";
        if (StateVisitMapper.present(dto.message(), file, field).isBlank()) {
            throw new MalformedStateFileException(file, field + " is blank");
        }
        return StateFindingMapper.fromDtos(List.of(dto)).getFirst();
    }

    private static Optional<FindingFingerprint> fingerprint(@Nullable String value, String file, String entry) {
        try {
            return Optional.ofNullable(value).map(FindingFingerprint::recorded);
        } catch (IllegalArgumentException e) {
            throw new MalformedStateFileException(
                    file, entry + ".fingerprint is not a recorded fingerprint: " + e.getMessage());
        }
    }
}
