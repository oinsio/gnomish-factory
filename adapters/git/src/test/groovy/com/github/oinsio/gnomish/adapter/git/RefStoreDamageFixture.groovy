package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gitobjects.RefTables
import java.nio.file.Path

/**
 * Damages the store of a clone the way the table of design D1 of fix-torn-pair-read lists it. Each
 * step changes the files under {@code .git} directly, since no git command produces such a store.
 */
trait RefStoreDamageFixture implements PlumbingCommitFixture {

    /** Cuts every ref table to half its length, after which git cannot open the store. */
    void cutRefTablesInHalf(Path repo) {
        RefTables.cutInHalf(repo.resolve('.git'))
    }

    /**
     * Fills the store so that {@code ref} lies behind several blocks of one table, and damages block
     * {@code block}, which a pass over the store meets before {@code ref}. The other refs are {@code
     * <ref's namespace>/!<number>}: they sort before any name that starts with a letter.
     */
    void damageRefBlockBefore(Path repo, String ref, int block) {
        String namespace = ref.substring(0, ref.lastIndexOf('/'))
        String id = gitOutput(repo, 'rev-parse', 'HEAD')
        def filler = (1000..<1800).collect {
            new RefTransaction.Update("${namespace}/!${it}".toString(), id, null)
        }
        assert new GitProcessRunner().run(repo, new RefTransaction(filler)).exitCode() == 0
        gitOutput(repo, 'pack-refs', '--all')
        RefTables.damageBlock(repo.resolve('.git'), block)
    }
}
