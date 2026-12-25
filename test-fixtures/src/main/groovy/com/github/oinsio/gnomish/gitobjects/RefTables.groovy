package com.github.oinsio.gnomish.gitobjects

import java.nio.file.Files
import java.nio.file.Path

/**
 * Damages the reftable files of a git dir the way the table of design D1 of fix-torn-pair-read lists
 * it, for the specs of every reader of one ref. It changes the files directly, since no git command
 * produces such a store.
 *
 * <p>A store git cannot open fails its commands. A store without its list of tables does not: git takes
 * it for an empty one, so {@code symbolic-ref --quiet HEAD} exits 1, as for a detached {@code HEAD}.
 *
 * <p>Supports FR12 of fix-torn-pair-read.
 */
final class RefTables {

    /** The size of one reftable block, git's default. */
    private static final int BLOCK = 4096

    /** The file header: its damage closes the whole store, so the first block starts behind it. */
    private static final int HEADER = 28

    private RefTables() {}

    /** Cuts every ref table to half its length, after which git cannot open the store. */
    static void cutInHalf(Path gitDir) {
        tables(gitDir).each {
            overwrite(it, Arrays.copyOf(it.bytes, (int) (it.bytes.length / 2)))
        }
    }

    /**
     * Overwrites 200 bytes at the start of block {@code block} of the largest table. The caller has
     * filled the store, so that the ref it asks for lies at least two blocks further on.
     */
    static void damageBlock(Path gitDir, int block) {
        File table = tables(gitDir).max { it.length() }
        byte[] bytes = table.bytes
        int from = block == 0 ? HEADER : block * BLOCK
        assert bytes.length> (block + 2) * BLOCK: 'the ref does not lie behind the damaged block'
        Arrays.fill(bytes, from, from + 200, (byte) 0xff)
        overwrite(table, bytes)
    }

    /** Deletes the list of the store's tables, after which git takes the store for an empty one. */
    static void loseList(Path gitDir) {
        Files.delete(list(gitDir))
    }

    /** Empties the list of the store's tables, after which git takes the store for an empty one. */
    static void emptyList(Path gitDir) {
        Files.write(list(gitDir), new byte[0])
    }

    /** Deletes the whole directory of the store, after which git takes the store for an empty one. */
    static void loseDirectory(Path gitDir) {
        assert !tables(gitDir).empty
        assert gitDir.resolve('reftable').toFile().deleteDir()
    }

    private static Path list(Path gitDir) {
        gitDir.resolve('reftable/tables.list')
    }

    private static List<File> tables(Path gitDir) {
        def tables = gitDir.resolve('reftable').toFile().listFiles().findAll {
            it.name.endsWith('.ref')
        }
        assert !tables.empty: "${gitDir} holds no ref table"
        tables
    }

    /** Git writes a table read-only. */
    private static void overwrite(File table, byte[] bytes) {
        assert table.setWritable(true)
        table.bytes = bytes
    }
}
