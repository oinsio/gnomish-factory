package com.github.oinsio.gnomish.gitobjects

import com.github.oinsio.gnomish.sandbox.environment.FakeProcess
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.subprocess.ProcessSupervisor
import com.github.oinsio.gnomish.subprocess.StdinSource
import java.nio.file.Path
import java.time.Duration
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): what {@link RefRead#head} asks git and how it judges the
 * answers that no real repository can be asked for. Each git process is a {@link FakeProcess}, and
 * the answers are given in the order the processes start.
 */
class RefReadHeadSpec extends Specification {

    static final String BRANCH = 'refs/heads/gnomish/T-1'
    static final String ID = 'a' * 40
    static final String PEELED = 'b' * 40
    static final List<String> SYMBOLIC = [
        'symbolic-ref',
        '--quiet',
        'HEAD'
    ]
    static final List<String> VERIFY = [
        'show-ref',
        '--verify',
        BRANCH
    ]
    static final List<String> ASK = [
        'show-ref',
        '--exists',
        BRANCH
    ]
    static final List<String> VERIFY_HEAD = [
        'show-ref',
        '--verify',
        'HEAD'
    ]
    static final List<String> CONFIRM = [
        'show-ref',
        '--exists',
        'main-worktree/HEAD'
    ]
    static final List<String> PEEL = [
        'rev-parse',
        '--verify',
        '--quiet',
        '--end-of-options',
        ID + '^{commit}'
    ]

    /** One answer: git's exit code, its standard output, and its standard error. */
    static final List NAMED = [0, BRANCH + '\n', '']
    static final List DETACHED = [1, '', '']
    static final List HELD = [0, "${ID} ${BRANCH}\n", '']
    static final List HELD_BY_HEAD = [0, "${ID} HEAD\n", '']
    static final List PEELS = [0, PEELED + '\n', '']

    @TempDir
    Path gitDir

    /** The arguments of every git process started, without the launcher's own. */
    List<List<String>> asked = []

    private RefRead answering(List answers, int interruptedAt = 0) {
        ProcessLaunch launch = { ProcessBuilder builder, StdinSource stdin ->
            def command = builder.command()
            asked << command.subList(command.findIndexOf {
                it.startsWith('--git-dir=')
            } + 1, command.size())
            def (int exit, String stdout, String stderr) = answers[asked.size() - 1]
            FakeProcess fake = FakeProcess.running()
            fake.writeStdout(stdout)
            fake.writeStderr(stderr)
            if (asked.size() == interruptedAt) {
                fake.onWaitReturn { Thread.currentThread().interrupt() }
            }
            fake.exit(exit)
            fake
        } as ProcessLaunch
        new RefRead(new GitExec(gitDir, 'git', new ProcessSupervisor(Duration.ofMillis(100)), launch))
    }

    def "FR12: a HEAD that is #form is asked of git by exactly #argvs"() {
        when:
        def answer = answering(answers).head()

        then:
        answer.map { it.hex() } == expected
        asked == argvs

        where:
        form | answers | expected | argvs
        'on a branch' | [NAMED, HELD, PEELS] | Optional.of(PEELED) | [SYMBOLIC, VERIFY, PEEL]
        'on a missing branch' | [
            NAMED,
            [
                128,
                '',
                'fatal: not a valid ref'
            ],
            [
                2,
                '',
                'error: reference does not exist'
            ],
            [0, '', '']
        ] | Optional.empty() | [
            SYMBOLIC,
            VERIFY,
            ASK,
            CONFIRM
        ]
        'detached' | [
            DETACHED,
            HELD_BY_HEAD,
            PEELS
        ] | Optional.of(PEELED) | [SYMBOLIC, VERIFY_HEAD, PEEL]
    }

    def "FR12: an exit #exit of the question what HEAD names is unavailable, with git's words"() {
        when:
        answering([
            [
                exit,
                BRANCH + '\n',
                'error: store broken'
            ]
        ]).head()

        then:
        def refused = thrown(GitObjectsException)
        refused.message == "could not read HEAD: git symbolic-ref exited ${exit}: error: store broken"
        asked == [SYMBOLIC]

        where:
        exit << [2, 3, 128]
    }

    def "FR12: a detached HEAD git does not show (exit #exit, '#printed') is unavailable, never absent"() {
        when:
        answering([
            DETACHED,
            [
                exit,
                printed,
                'fatal: no such thing'
            ]
        ]).head()

        then:
        def refused = thrown(GitObjectsException)
        refused.message == message
        asked == [SYMBOLIC, VERIFY_HEAD]

        where:
        exit | printed | message
        128 | '' | 'could not read HEAD: git show-ref exited 128: fatal: no such thing'
        2 | "${ID} HEAD\n" | 'could not read HEAD: git show-ref exited 2: fatal: no such thing'
        0 | '' | 'could not read HEAD: git show-ref exited 0 without printing one full object id beside it'
        0 | "${ID} ${BRANCH}\n" | 'could not read HEAD: git show-ref exited 0 without printing one full object id beside it'
    }

    // The interrupted answers carry what a whole one would, so only the interrupt tells them apart.
    def "FR12: an interrupt at git process #at is the library's own interruption, never an answer"() {
        when:
        answering(answers, at).head()

        then:
        thrown(GitObjectsInterruptedException)
        asked.size() == at

        cleanup:
        Thread.interrupted()

        where:
        at | answers
        1 | [NAMED]
        1 | [DETACHED]
        2 | [DETACHED, HELD_BY_HEAD]
        2 | [NAMED, HELD]
    }

    def "NFR-S1: a zero exit that named #kind is refused, and no ref is read"() {
        when:
        answering([
            [0, printed, '']
        ]).head()

        then:
        def refused = thrown(GitObjectsException)
        refused.message == 'could not read HEAD: git symbolic-ref exited 0: it did not print one full ref name. '
        asked == [SYMBOLIC]

        where:
        kind | printed
        'nothing' | ''
        'an empty line' | '\n'
        'a short name' | 'gnomish/T-1\n'
        'a cut name' | BRANCH
        'two names' | "${BRANCH}\n${BRANCH}\n"
        'an option' | '--exists\n'
    }
}
