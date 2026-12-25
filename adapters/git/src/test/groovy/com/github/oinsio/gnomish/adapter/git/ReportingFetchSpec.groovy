package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gittransfer.GitTransfer
import com.github.oinsio.gnomish.gittransfer.Refspec
import com.github.oinsio.gnomish.gittransfer.TransferSource
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR3 of fix-torn-pair-read (design D2), on real git and a bare origin: git accepts the report flags
 * beside every flag the transfer owner already sets, and standard output then holds one line per
 * ref, {@code <flag> <old id> <new id> <local ref>}, for a new ref and for an unchanged one. An
 * unchanged ref is printed only because the owner also asks for {@code --verbose}.
 */
class ReportingFetchSpec extends Specification implements BareGitRepoFixture {

    private static final String BRANCH = 'gnomish/T-1'
    private static final String TRACKING = 'refs/remotes/origin/gnomish/T-1'
    private static final String REGISTER = 'refs/gnomish-factory/T-1'
    private static final String NO_ID = '0' * 40

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()

    // FR3 of fix-torn-pair-read.
    def "FR3: a reporting fetch prints one line per ref, for new refs and again for unchanged ones"() {
        given: 'origin holds the branch and its register at two different commits, and a clone holds neither'
        def writer = initTaskWorkingRepo(tempDir, 'T-1')
        def origin = addConvergedOrigin(writer, tempDir)
        def register = currentHead(writer)
        commit(writer, 'b.txt', 'second')
        def tip = currentHead(writer)
        assert runner.run(writer, 'push', 'origin', "${tip}:refs/heads/${BRANCH}", "${register}:${REGISTER}").exitCode() == 0
        def clone = initWorkingRepo(tempDir, 'clone')
        FixtureGitConfig.addRemote(clone, 'origin', origin.toString())

        and:
        def transfer = GitTransfer.reportingFetch(
                TransferSource.ORIGIN,
                new Refspec("+${BRANCH}:${TRACKING}"),
                new Refspec("+${REGISTER}:${REGISTER}"))

        when: 'the clone fetches the pair for the first time'
        def first = runner.run(clone, transfer)

        then: 'each ref is reported as new'
        first.exitCode() == 0
        lines(first) == [
            "* ${NO_ID} ${tip} ${TRACKING}".toString(),
            "* ${NO_ID} ${register} ${REGISTER}".toString(),
        ]

        when: 'it fetches the same pair again'
        def second = runner.run(clone, transfer)

        then: 'each ref is reported as unchanged'
        second.exitCode() == 0
        lines(second) == [
            "= ${tip} ${tip} ${TRACKING}".toString(),
            "= ${register} ${register} ${REGISTER}".toString(),
        ]
    }

    private static List<String> lines(GitCommandResult result) {
        result.stdout().forParsing().readLines()
    }
}
