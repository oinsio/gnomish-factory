package com.github.oinsio.gnomish.testfixtures

import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.charset.StandardCharsets

/**
 * A run's law for a spec whose subject is not the law (design D8 as amended 2026-12-04 of
 * harden-verification-integrity): every operation that may create an environment takes the run's
 * {@link EnvironmentLaw}, so a spec hands one in. {@link #of} seals a fixed tree through the
 * environment's own {@code sealTree}, as the production materializer does once it has read the run's
 * tree; the materializer's reading is held by its own specs.
 */
final class TestLaws {

    private TestLaws() {}

    /** A law of no files: the environment holds an empty sealed directory. */
    static EnvironmentLaw empty() {
        of([:])
    }

    /** A law of {@code files} (path → UTF-8 text), sealed whole into each environment. */
    static EnvironmentLaw of(Map<String, String> files) {
        Map<String, byte[]> bytes = files.collectEntries { path, text ->
            [
                path,
                text.getBytes(StandardCharsets.UTF_8)
            ]
        }
        SealedTree tree = SealedTree.of(bytes)
        return { TaskExecutionEnvironment environment ->
            environment.sealTree(tree)
        } as EnvironmentLaw
    }

    /**
     * A law that writes nothing, for an environment double that holds no tree (a read-only tip tree,
     * a mock with no file channel): the spec's subject is elsewhere, and the seal is recorded only.
     */
    static RecordingLaw recording() {
        new RecordingLaw()
    }

    /** A law that counts its seals and the environments it sealed, writing nothing. */
    static final class RecordingLaw implements EnvironmentLaw {

        final List<TaskExecutionEnvironment> sealed = Collections.synchronizedList([])

        @Override
        LawDir seal(TaskExecutionEnvironment environment) {
            sealed << environment
            new LawDir('/recorded-law')
        }
    }
}
