package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Shared
import spock.lang.Specification

/**
 * Design D13 of fix-egress-denial-channel, the {@code GuardRecords} row (task 3.5; FR7): one
 * component reads a box's guard log. {@code GuardCommands.guardLogs} builds the {@code docker logs}
 * argv and is called by the owner alone, the {@code "logs"} argument is spelled by the argv builder
 * alone, and no other file of {@code :sandbox:docker} runs a {@code logs} call whose result it could
 * parse. The cap of denials lives in the addon (the denial-cap row), so the reader's old count limit,
 * {@code MAX_EVENTS}, is spelled nowhere in the module.
 *
 * <p>A text scan of {@code sandbox/docker/src/main}, comments stripped, that asserts it reached every
 * listed file. Each owner rule is one row of the data table, so a later rule of the same design (the
 * {@code readDenials(} row of task 7.3) is a new row or a new feature, not a new scan.
 *
 * <p>FR7 of fix-egress-denial-channel.
 */
class GuardLogReadOwnerSpec extends Specification {

    private static final String MODULE = 'sandbox/docker/src/main/'
    private static final String ENVIRONMENT = MODULE + 'java/com/github/oinsio/gnomish/sandbox/environment/'
    /** The one reader of a guard's records. */
    private static final String OWNER = ENVIRONMENT + 'GuardRecords.java'
    /** The argv builder of the read, called by the owner only. */
    private static final String ARGV = ENVIRONMENT + 'GuardCommands.java'

    @Shared
    List<File> sources = RepoSourceTree.productionSources {
        it.startsWith(MODULE)
    }

    def "the scan reached the module, and every listed file with it"() {
        expect:
        sources.size() >= 50
        sources.collect {
            RepoSourceTree.relative(it)
        }.containsAll([OWNER, ARGV])
    }

    def "FR7: '#form' is spelled in sandbox/docker/src/main only by #owners"() {
        when:
        def spellers = sources.findAll {
            RepoSourceTree.code(it).contains(form)
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then:
        spellers == owners.sort()

        where:
        form || owners
        // the argv is built in one place and taken by the owner alone
        'guardLogs(' || [OWNER, ARGV]
        // no second docker logs read of any container: the argument is spelled by the builder alone
        '"logs"' || [ARGV]
        // the reader holds no count limit: the cap lives in the addon (D13, the denial-cap row)
        'MAX_EVENTS' || []
    }
}
