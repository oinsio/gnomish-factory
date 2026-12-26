package com.github.oinsio.gnomish.adapter.pipeline;

import com.github.oinsio.gnomish.adapter.pipeline.GnomishFiles.RawStage;
import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code pipeline.yaml} &harr; stage-directory consistency cross-check (task
 * 6.2, FR6). Given the explicit stage-name list declared in {@code pipeline.yaml}
 * (the order source of truth, FR3) and the stage directories {@link GnomishFiles}
 * discovered on disk, it reconciles the two and reports each mismatch as a located
 * {@link ConfigError} (NFR-O1, UX2). Because the reconciliation depends on what is
 * physically present on disk (a {@link RawStage} with {@code null} text is a directory
 * that lacks its {@code stage.yaml}), this rule lives in the adapter I/O tier, not
 * the pure domain (design D6). The check itself is a pure function over the two lists,
 * so it is fully unit-testable without the filesystem.
 *
 * <p>Two rules, over both of {@code pipeline.yaml}'s lists, the main line ({@code stages}) and
 * {@code side} (FR2, design D16 of add-signal-transitions):
 *
 * <ul>
 *   <li><b>Missing manifest.</b> A stage named in either list that has no
 *       {@code stages/<name>/stage.yaml} — either no {@code stages/<name>/} directory
 *       at all (no matching {@link RawStage}), or a directory whose manifest is absent
 *       (a {@link RawStage} with {@code null} text). Both mean the same thing to the
 *       author: the referenced stage has no manifest. Located on {@code pipeline.yaml}
 *       (which makes the unfulfilled reference), at {@code stages[<name>]} or {@code side[<name>]},
 *       and naming the expected manifest path
 *       {@code stages/<name>/stage.yaml} so the fix is unambiguous.</li>
 *   <li><b>Dangling directory.</b> A discovered {@code stages/<name>/} directory whose
 *       name neither list holds (no dangling definitions, FR6). Located on the directory's
 *       expected manifest path {@code stages/<name>/stage.yaml}, naming the directory and saying
 *       to add it to {@code stages} or {@code side}, or delete it. A dangling directory is reported as dangling
 *       even when it also lacks a manifest — it is not in the pipeline, so a
 *       missing-manifest complaint would misdirect the author.</li>
 * </ul>
 *
 * <p>Deterministic order (NFR-R1, UX1): all missing-manifest errors first, the
 * main line's then the side list's, each in declaration order, then all dangling errors in discovered
 * (sorted-by-name) order, so every problem is fixable in a single pass. Stage-name
 * emptiness and uniqueness <em>within</em> {@code pipeline.yaml} are a separate concern
 * ({@code StageOrderRule}, task 4.2); duplicate pipeline names do not change this
 * cross-check's verdict.
 *
 * <p>Implements FR6 of load-pipeline-config; FR2 of add-signal-transitions.
 */
public final class StageConsistency {

    private StageConsistency() {}

    /**
     * Reconciles the stage names {@code pipeline.yaml} declares, on the main line and under
     * {@code side}, against the discovered stage directories.
     *
     * <p>Implements FR6 of load-pipeline-config; FR2 of add-signal-transitions (a directory is
     * consistent when either list names it, design D16).
     *
     * @param mainLine the {@code stages} names in {@code pipeline.yaml} declaration order (FR3)
     * @param side the {@code side} names in declaration order; empty when the law declares none
     * @param discovered the stage directories {@link GnomishFiles} found on disk, each
     *     carrying its {@code stage.yaml} text or {@code null} when the manifest is
     *     absent
     * @return every located consistency error — main-line missing manifests, then side missing
     *     manifests, then dangling directories (discovered order); an immutable, possibly empty
     *     list
     */
    public static List<ConfigError> check(List<String> mainLine, List<String> side, List<RawStage> discovered) {
        Map<String, RawStage> byName = indexByName(discovered);
        Set<String> referenced = new HashSet<>(mainLine);

        List<ConfigError> errors = new ArrayList<>();
        for (String name : mainLine) {
            if (lacksManifest(byName, name)) {
                errors.add(missingManifest("stages", "pipeline stage", name));
            }
        }
        for (String name : side) {
            // A name already seen (on the main line or earlier under side) is StructuralValidation's
            // error; its missing manifest is reported once, at its first place.
            if (referenced.add(name) && lacksManifest(byName, name)) {
                errors.add(missingManifest("side", "side stage", name));
            }
        }
        for (RawStage stage : discovered) {
            if (!referenced.contains(stage.name())) {
                errors.add(dangling(stage.name()));
            }
        }
        return List.copyOf(errors);
    }

    private static boolean lacksManifest(Map<String, RawStage> byName, String name) {
        RawStage stage = byName.get(name);
        return stage == null || stage.text() == null;
    }

    /**
     * Indexes discovered stages by directory name. Discovery already sorts directory
     * names uniquely (a filesystem cannot hold two entries of the same name), so a plain
     * last-wins map preserves every discovered stage.
     */
    private static Map<String, RawStage> indexByName(List<RawStage> discovered) {
        Map<String, RawStage> byName = new HashMap<>();
        for (RawStage stage : discovered) {
            byName.put(stage.name(), stage);
        }
        return byName;
    }

    private static ConfigError missingManifest(String list, String kind, String name) {
        return new ConfigError(
                "pipeline.yaml",
                "%s[%s]".formatted(list, name),
                "%s '%s' has no manifest; expected stages/%s/stage.yaml".formatted(kind, name, name));
    }

    private static ConfigError dangling(String name) {
        return new ConfigError(
                "stages/%s/stage.yaml".formatted(name),
                "stages/%s".formatted(name),
                ("dangling stage directory '%s' is in neither 'stages' nor 'side' of pipeline.yaml; "
                                + "add it to 'stages' or 'side', or delete it")
                        .formatted(name));
    }
}
