package com.github.oinsio.gnomish.adapter.pipeline;

import com.github.oinsio.gnomish.app.LawBinding;
import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.PipelineStages;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.verification.ProtectedGlob;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The law's protected-path declarations at load (FR2 of harden-verification-integrity): the
 * top-level {@code protected:} globs of {@code config.yaml} and a stage's {@code allows-protected}.
 *
 * <p>Each glob is judged by its text alone — the loader never reads the repository the globs name —
 * while it is mapped, so the law model holds {@link ProtectedGlob} values only:
 *
 * <ul>
 *   <li>it is read by the factory's one glob grammar, {@link ProtectedGlob#parse} (design D8,
 *       {@code ProtectedPathMatcher} row as amended 2026-12-04), which also asks for a normalized
 *       relative path; a refusal is a located error at {@code protected[i]} carrying the grammar's
 *       reason;</li>
 *   <li>it does not lie in the law tree: a glob whose first segment is the law root itself
 *       ({@link LawBinding#LAW_ROOT}) is refused as redundant, since the law directory already
 *       protects that tree. A glob whose first segment is a wildcard reaches beyond the law tree
 *       and is accepted. This rule stays here, since only the adapter sees the law root's
 *       name.</li>
 * </ul>
 *
 * <p>A refused glob is dropped from the mapped list and its error appended to the mapper's
 * accumulator, so the mapping yields no model — the shape of {@link VerifyCheckKnobs#severity}.
 * A stage declaring {@code allows-protected} in a law with no {@code protected:} globs is
 * refused after mapping, on the model: the flag would grant nothing, so it is a mistake in one of
 * the two places. An empty list counts as no list.
 *
 * <p>Implements FR2 of harden-verification-integrity.
 */
final class ProtectedDeclarations {

    private static final String CONFIG = "config.yaml";
    private static final String ALLOWS_PROTECTED = "allows-protected";

    private ProtectedDeclarations() {}

    /**
     * The declared globs read by the grammar, in declaration order; an absent list is empty and an
     * absent element (a bare {@code -}) is blank, so it is refused rather than the read failing.
     * Each refused glob is a located error appended to {@code errors} and has no place in the
     * result.
     *
     * @param declared the raw {@code protected:} list, or null when absent
     * @param errors the mapper's mutable error accumulator
     * @return the accepted globs; immutable
     */
    static List<ProtectedGlob> globs(@Nullable List<String> declared, List<ConfigError> errors) {
        if (declared == null) {
            return List.of();
        }
        List<ProtectedGlob> globs = new ArrayList<>();
        for (int index = 0; index < declared.size(); index++) {
            ProtectedGlob glob = checkGlob(index, Objects.requireNonNullElse(declared.get(index), ""), errors);
            if (glob != null) {
                globs.add(glob);
            }
        }
        return List.copyOf(globs);
    }

    /**
     * Every stage that declares {@code allows-protected} under no globs, located at that key of its
     * manifest.
     *
     * @param model the mapped pipeline
     * @return the located errors; empty when the declarations are sound
     */
    static List<ConfigError> check(PipelineDefinition model) {
        if (!model.protectedGlobs().isEmpty()) {
            return List.of();
        }
        List<ConfigError> errors = new ArrayList<>();
        for (StageDefinition stage : PipelineStages.all(model)) {
            if (stage.allowsProtected()) {
                errors.add(new ConfigError(
                        "stages/%s/stage.yaml".formatted(stage.name()),
                        ALLOWS_PROTECTED,
                        "stage '%s' declares allows-protected, but the law declares no protected: globs"
                                .formatted(stage.name())));
            }
        }
        return List.copyOf(errors);
    }

    private static @Nullable ProtectedGlob checkGlob(int index, String glob, List<ConfigError> errors) {
        String where = "protected[%d]".formatted(index);
        return switch (ProtectedGlob.parse(glob)) {
            case ProtectedGlob.Parsed.Refused(String reason) -> {
                errors.add(new ConfigError(CONFIG, where, "invalid protected glob '%s'; %s".formatted(glob, reason)));
                yield null;
            }
            case ProtectedGlob.Parsed.Accepted(ProtectedGlob accepted) -> {
                if (glob.split("/", -1)[0].equals(LawBinding.LAW_ROOT)) {
                    errors.add(new ConfigError(
                            CONFIG,
                            where,
                            "protected glob '%s' lies in the law tree %s/, which the law directory already protects; remove it"
                                    .formatted(glob, LawBinding.LAW_ROOT)));
                    yield null;
                }
                yield accepted;
            }
        };
    }
}
