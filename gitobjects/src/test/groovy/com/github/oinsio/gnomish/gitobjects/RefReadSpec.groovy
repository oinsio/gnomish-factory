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
 * FR12 of fix-torn-pair-read (design D11): what {@link RefRead} asks git and how it judges the
 * answers that no real repository can be asked for. Each git process is a {@link FakeProcess}, and
 * the answers are given in the order the processes start.
 */
class RefReadSpec extends Specification {

    static final String REF = 'refs/heads/gnomish/T-1'
    static final String ID = 'a' * 40
    static final String PEELED = 'b' * 40
    static final String SHOWN = "${ID} ${REF}\n"
    static final List<String> VERIFY = ['show-ref', '--verify', REF]
    static final List<String> ASK = ['show-ref', '--exists', REF]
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
    static final List HELD = [0, SHOWN, '']
    static final List UNRESOLVED = [
        128,
        '',
        'fatal: not a valid ref'
    ]
    static final List EXISTS = [0, '', '']
    static final List MISSING = [
        2,
        '',
        'error: reference does not exist'
    ]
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

    def "FR12: a ref that resolves is shown by its exact name, and only its id is peeled"() {
        when:
        def answer = answering([HELD, PEELS]).commit(REF)

        then:
        answer.get().hex() == PEELED
        asked == [VERIFY, PEEL]
    }

    def "FR12: a ref that git reported missing is absent once git found the main worktree's HEAD"() {
        when:
        def answer = answering([UNRESOLVED, MISSING, EXISTS]).commit(REF)

        then:
        answer.isEmpty()
        asked == [VERIFY, ASK, CONFIRM]
    }

    def "FR12: a missing ref whose confirmation exits #exit is unavailable, with git's words"() {
        when:
        answering([
            UNRESOLVED,
            MISSING,
            [
                exit,
                '',
                'error: no store here'
            ]
        ]).commit(REF)

        then:
        def refused = thrown(GitObjectsException)
        refused.message == "could not read ${REF}: git show-ref exited ${exit}: git reports the ref as missing, but main-worktree/HEAD cannot be read either. error: no store here"
        asked == [VERIFY, ASK, CONFIRM]

        where:
        exit << [1, 2, 3, 128]
    }

    def "FR12: a ref that git first refused to show and then called existing is read once more"() {
        when:
        def answer = answering([
            UNRESOLVED,
            EXISTS,
            HELD,
            PEELS
        ]).commit(REF)

        then:
        answer.get().hex() == PEELED
        asked == [VERIFY, ASK, VERIFY, PEEL]
    }

    def "FR12: a ref that exists and still does not resolve is refused after one repeat"() {
        when:
        answering([
            UNRESOLVED,
            EXISTS,
            [
                128,
                '',
                'fatal: broken twice\n'
            ]
        ]).commit(REF)

        then:
        def refused = thrown(GitObjectsException)
        refused.message == "could not read ${REF}: git show-ref exited 128: the ref exists and does not resolve. fatal: broken twice"
        asked == [VERIFY, ASK, VERIFY]
    }

    def "FR12: an exit #exit of the existence question is unavailable, with git's words"() {
        when:
        answering([
            UNRESOLVED,
            [
                exit,
                '',
                'error: store broken'
            ]
        ]).commit(REF)

        then:
        def refused = thrown(GitObjectsException)
        refused.message == "could not read ${REF}: git show-ref exited ${exit}: error: store broken"

        where:
        exit << [1, 3, 128]
    }

    def "FR12: an id that does not peel (exit #exit, '#printed') is unavailable, and the ref is not read again"() {
        when:
        answering([
            HELD,
            [
                exit,
                printed,
                'error: no commit there'
            ]
        ]).commit(REF)

        then:
        def refused = thrown(GitObjectsException)
        refused.message == message
        asked == [VERIFY, PEEL]

        where:
        exit | printed | message
        1 | '' | "could not read ${REF}: git rev-parse exited 1: what it names does not peel to a commit. error: no commit there"
        128 | '' | "could not read ${REF}: git rev-parse exited 128: what it names does not peel to a commit. error: no commit there"
        0 | '' | 'git rev-parse exited 0 without printing a full object id'
        0 | ID.drop(1) | 'git rev-parse exited 0 without printing a full object id'
    }

    // The interrupted answers carry what a whole one would, so only the interrupt tells them apart.
    def "FR12: an interrupt at git process #at is the library's own interruption, never an answer"() {
        when:
        answering(answers, at).commit(REF)

        then:
        thrown(GitObjectsInterruptedException)
        asked.size() == at
        Thread.interrupted()

        cleanup:
        Thread.interrupted()

        where:
        at | answers
        1 | [HELD]
        2 | [
            UNRESOLVED,
            [2, '', '']
        ]
        3 | [UNRESOLVED, EXISTS, HELD]
        3 | [UNRESOLVED, MISSING, EXISTS]
        2 | [HELD, PEELS]
    }

    def "NFR-S1: a zero exit that printed #kind is refused at the #reading reading"() {
        when:
        answering(reading == 'first' ? [
            [0, printed, '']
        ] : [
            UNRESOLVED,
            EXISTS,
            [0, printed, '']
        ]).commit(REF)

        then:
        def refused = thrown(GitObjectsException)
        refused.message == "could not read ${REF}: git show-ref exited 0 without printing one full object id beside it"

        where:
        [reading, [kind, printed]] << [
            ['first', 'second'],
            [
                ['nothing', ''],
                ['a short id', SHOWN.drop(1)],
                ['an id alone', "${ID}\n"],
                [
                    'another name',
                    "${ID} refs/heads/other\n"
                ],
                [
                    'a name that only ends like it',
                    "${ID} refs/tags/${REF}\n"
                ],
                [
                    'a cut name',
                    SHOWN.take(SHOWN.size() - 2)
                ],
                ['two lines', SHOWN + SHOWN],
                [
                    'a space before the id',
                    ' ' + SHOWN
                ],
                [
                    'a line above it',
                    "warning\n${SHOWN}"
                ]
            ]
        ].combinations()
    }

    def "FR12: '#name' is no full ref name and is refused before git is asked"() {
        when:
        answering([]).commit(name)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message == 'not a full ref name: ' + name
        asked.empty

        where:
        name << [
            'gnomish/T-1',
            'HEAD',
            'heads/refs/x',
            'refs',
            '-refs/x',
            ID
        ]
    }
}
