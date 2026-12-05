package com.github.oinsio.gnomish.adapter.law;

import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.LawDir;
import com.github.oinsio.gnomish.sandbox.SealedTree;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one way law content enters an environment as files (design D1, D8 of
 * harden-verification-integrity): every entry of the law tree, read through the {@link LawSource} —
 * the law commit, never the working copy — handed whole to the environment's {@link
 * TaskExecutionEnvironment#sealTree}, which writes it outside the working copy and seals it
 * read-only for the task user. The result is the {@link LawDir} a child finds as {@link
 * LawDir#VARIABLE}.
 *
 * <p><b>Exactly the law tree.</b> Every regular file under the law root is copied, each through the
 * law source's own read and so under its per-file read cap; a directory is walked; an entry that is
 * neither (a link, a submodule) is no law file, the law source's own refusal, and is left out. No
 * tree-wide cap is added (NFR-C1). A file the law source cannot read — over the cap, or no UTF-8
 * text, which the law source's text read cannot carry byte for byte — fails the materialization as
 * an {@link UnreadableLawFileException}, an infrastructure failure: a law directory missing a file
 * or holding a corrupted one would be graded as if it were the law.
 *
 * <p><b>Read once per run, sealed once per environment.</b> One materializer serves one run's
 * opened law (design D8 as amended 2026-12-04): the tree is collected at the run's first seal and
 * every later seal writes that reading, so a law bound to a working tree is sealed as the run first
 * read it, whatever is edited there afterwards. The reading is published once through a
 * compare-and-set, with no lock held across the read (`lock-scope.md`, D10): a seal that raced the
 * first one discards its own reading and writes the published one. The seal replaces whatever an
 * earlier one left, so a re-run on the same environment finds the same content (NFR-R1); the
 * caller seals once per environment lifetime.
 *
 * <p>Implements FR1, NFR-S1, NFR-R1, NFR-C1 of harden-verification-integrity.
 */
public final class LawMaterializer implements EnvironmentLaw {

    private static final Logger log = LoggerFactory.getLogger(LawMaterializer.class);

    private static final char REPLACEMENT = '�';

    private final LawSource source;
    private final AtomicReference<SealedTree> reading = new AtomicReference<>();

    /** @param source the law of the invocation, the tree every environment receives; never null */
    public LawMaterializer(LawSource source) {
        this.source = source;
    }

    /**
     * Seals the whole law tree, as the run first read it, into {@code environment}.
     *
     * @param environment a materialized environment; never null
     * @return the sealed law directory inside it; never null
     * @throws UnreadableLawFileException when a law file cannot be read whole as text, at the first seal
     * @throws UncheckedIOException when a law directory cannot be listed, at the first seal
     */
    @Override
    public LawDir seal(TaskExecutionEnvironment environment) {
        SealedTree tree = reading();
        LawDir dir = environment.sealTree(tree);
        log.debug("law tree of {} files sealed at {}", tree.paths().size(), dir.path());
        return dir;
    }

    // Phase 2 with nothing held: a reader that loses the publish takes the winner's reading.
    private SealedTree reading() {
        SealedTree published = reading.get();
        if (published != null) {
            return published;
        }
        Map<String, byte[]> files = new TreeMap<>();
        collect("", files);
        reading.compareAndSet(null, SealedTree.of(files));
        return Objects.requireNonNull(reading.get(), "a reading was published");
    }

    private void collect(String directory, Map<String, byte[]> files) {
        for (LawEntry entry : list(directory)) {
            String path = directory.isEmpty() ? entry.name() : directory + "/" + entry.name();
            switch (entry.kind()) {
                case FILE -> files.put(path, content(path));
                case DIRECTORY -> collect(path, files);
                case OTHER -> log.debug("law entry {} is neither a file nor a directory; not materialized", path);
            }
        }
    }

    private Iterable<LawEntry> list(String directory) {
        try {
            return source.list(directory);
        } catch (IOException e) {
            throw new UncheckedIOException("could not list the law directory '" + directory + "'", e);
        }
    }

    private byte[] content(String path) {
        return switch (source.read(path)) {
            case LawSource.Text text
            when text.text().indexOf(REPLACEMENT) < 0 -> text.text().getBytes(StandardCharsets.UTF_8);
            case LawSource.Text _ ->
                throw new UnreadableLawFileException(
                        path,
                        UntrustedText.factory("not UTF-8 text, which the law directory cannot carry byte for byte"));
            case LawSource.Unreadable unreadable -> throw new UnreadableLawFileException(path, unreadable.reason());
        };
    }
}
