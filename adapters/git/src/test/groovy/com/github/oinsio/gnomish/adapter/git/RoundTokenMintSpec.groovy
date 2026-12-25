package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.domain.engine.RoundToken
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR21 of define-executor-contract, M1 of extract-agent-round-runner (design D7 as amended): the one
 * minting step both branch-mode round sources call: the tip of the worktree or of the task branch,
 * verified, parsed
 * through {@link RoundToken#of} and opened in the run's {@link CurrentRound}.
 */
class RoundTokenMintSpec extends Specification {

    static final Path REPOSITORY = Path.of('/clone')
    static final String BRANCH = 'refs/heads/gnomish/PROJ-1'
    static final String TIP = '1f2e3d4c5b6a798877665544332211000ffeeddc'
    static final String NEXT = 'abcdefabcdefabcdefabcdefabcdefabcdefabcd'

    def "FR21: a fresh round opens in the cell on the tip of the task branch, read in the given clone"() {
        given:
        def git = new ScriptedGit().showsPair(TIP)
        def rounds = new CurrentRound()

        when:
        def token = new RoundTokenMint(git, rounds).openOnBranch(REPOSITORY, 'PROJ-1')

        then:
        token == RoundToken.of(TIP)
        rounds.opened() == token
        git.calls()*.cwd == [REPOSITORY]
        git.calls()*.argv == [
            [
                'show-ref',
                '--verify',
                'refs/heads/gnomish/PROJ-1'
            ]
        ]
    }

    def "FR21: each open replaces the previous round with the tip it opens on"() {
        given:
        def git = new ScriptedGit().headNames(BRANCH).answers([
            'show-ref',
            '--verify',
            BRANCH
        ],
        GitCommandResult.of(0, "${TIP} ${BRANCH}\n", ''), GitCommandResult.of(0, "${NEXT} ${BRANCH}\n", ''))
        def rounds = new CurrentRound()
        def mint = new RoundTokenMint(git, rounds)
        mint.openOnHead(REPOSITORY)

        when:
        def second = mint.openOnHead(REPOSITORY)

        then:
        second == RoundToken.of(NEXT)
        rounds.opened() == second
    }

    def "FR21: a worktree with no commit checked out opens no round and names HEAD"() {
        given:
        def git = new ScriptedGit().headNames(BRANCH).misses(BRANCH)
        def rounds = new CurrentRound()

        when:
        new RoundTokenMint(git, rounds).openOnHead(REPOSITORY)

        then:
        def failure = thrown(BranchTipUnavailableException)
        failure.message.contains('HEAD')

        when:
        rounds.opened()

        then:
        thrown(IllegalStateException)
    }

    def "FR12: a task branch the clone does not hold opens no round and is named"() {
        given:
        def rounds = new CurrentRound()

        when:
        new RoundTokenMint(new ScriptedGit().misses(), rounds).openOnBranch(REPOSITORY, 'PROJ-1')

        then:
        def failure = thrown(BranchTipUnavailableException)
        failure.message.contains('refs/heads/gnomish/PROJ-1')
        failure.message.contains('git show-ref exited 2 ')

        when:
        rounds.opened()

        then:
        thrown(IllegalStateException)
    }
}
