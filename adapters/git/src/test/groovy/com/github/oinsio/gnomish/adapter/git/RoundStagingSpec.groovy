package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR5, NFR-R1 of add-signal-transitions (design D22 as amended): the one staging of a working copy, on
 * real git. The host's calls and the script a box runs are held to the same rows.
 */
class RoundStagingSpec extends Specification implements BareGitRepoFixture {

    static final String STATE = '.gnomish-task'

    @TempDir
    Path tempDir

    GitProcessRunner runner = new GitProcessRunner()
    Path repo

    def setup() {
        repo = initWorkingRepo(tempDir, 'repo')
        commit(repo, '.gitignore', '.gnomish-task/\nbuild/\n')
    }

    private void write(String path) {
        def file = repo.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, 'x')
    }

    /** The staging through {@code medium}: the host's call, or the box's script with its one argument. */
    private void stage(String medium) {
        if (medium == 'host') {
            assert new RoundStaging(runner, repo).stage().empty
        } else {
            assert script(RoundStaging.STAGE_SCRIPT).exit == 0
        }
    }

    private Map script(String text) {
        def builder = new ProcessBuilder('sh', '-c', text, 'gnomish', STATE).directory(repo.toFile()).redirectErrorStream(true)
        TestChildEnvironment.cleared(builder)
        def process = builder.start()
        def output = process.inputStream.text
        assert process.waitFor(30, TimeUnit.SECONDS)
        [exit: process.exitValue(), output: output]
    }

    private List<String> staged() {
        gitOutput(repo, 'diff', '--cached', '--name-status', 'HEAD').readLines()*.replace('\t', ' ').sort()
    }

    def "FR5: the #medium staging takes the ignored state directory and leaves another ignored path out"() {
        given:
        write('.gnomish-task/decisions/own.json')
        write('build/out.bin')
        write('work.txt')

        when:
        stage(medium)

        then:
        staged() == [
            'A .gnomish-task/decisions/own.json',
            'A work.txt'
        ]

        where:
        medium << ['host', 'box']
    }

    def "FR5: the #medium staging succeeds with no state directory"() {
        given:
        write('work.txt')

        when:
        stage(medium)

        then:
        staged() == ['A work.txt']

        where:
        medium << ['host', 'box']
    }

    def "FR5: the #medium staging succeeds with an empty state directory"() {
        given:
        Files.createDirectories(repo.resolve(STATE))
        write('work.txt')

        when:
        stage(medium)

        then:
        staged() == ['A work.txt']

        where:
        medium << ['host', 'box']
    }

    def "FR5: the #medium staging takes the deletion of a tracked state directory"() {
        given:
        write('.gnomish-task/state.json')
        gitOutput(repo, 'add', '-f', STATE)
        commitAll(repo, 'envelope')
        Files.delete(repo.resolve('.gnomish-task/state.json'))
        Files.delete(repo.resolve(STATE))

        when:
        stage(medium)

        then:
        staged() == ['D .gnomish-task/state.json']

        where:
        medium << ['host', 'box']
    }

    def "FR5: #path is a leftover: #expected, on the host and in the box alike"() {
        given:
        write(path)

        expect:
        new RoundStaging(runner, repo).hasLeftovers() == expected
        !script(RoundStaging.LEFTOVERS_SCRIPT).output.blank == expected

        where:
        path || expected
        'build/out.bin' || false
        'work.txt' || true
        '.gnomish-task/decisions/own.json' || true
    }

    def "FR5: dropping the untracked files leaves nothing the staging would take, and other ignored files stay"() {
        given:
        write('.gnomish-task/decisions/own.json')
        write('build/out.bin')
        write('work.txt')
        def staging = new RoundStaging(runner, repo)

        expect:
        staging.dropUntracked().empty
        !staging.hasLeftovers()
        !Files.exists(repo.resolve('work.txt'))
        !Files.exists(repo.resolve('.gnomish-task/decisions/own.json'))
        Files.exists(repo.resolve('build/out.bin'))
    }

    def "FR5: a refused '#command' is answered by its own name, with git's words"() {
        given:
        Files.createDirectories(repo.resolve(STATE))
        def argv = command.split(' ').drop(1).toList()
        def git = new OneStepAnswers(runner, { List a ->
            a == argv
        }, GitCommandResult.of(1, '', 'fatal: refused\n'))

        when:
        def refused = act.call(new RoundStaging(git, repo)) as Optional<RoundStaging.Refused>

        then:
        refused.get().command() == command
        refused.get().result().stderr().contains('fatal: refused')

        where:
        command | act
        'git add -A' | { RoundStaging s ->
            s.stage()
        }
        'git add -f -- .gnomish-task' | { RoundStaging s ->
            s.stage()
        }
        'git clean -fd' | { RoundStaging s ->
            s.dropUntracked()
        }
        'git clean -fdx -- .gnomish-task' | { RoundStaging s ->
            s.dropUntracked()
        }
    }
}
