package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.e2e.gitea.GiteaAvailability
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11) against a real daemon: {@code git clone --branch <name>}
 * takes a tag of that name when the branch is missing, so the seed script itself checks which ref
 * the new clone's {@code HEAD} names. A box without the task's branch is never handed out, whatever
 * commit it was asked for; a tag beside the branch changes nothing.
 */
@IgnoreIf({
    !GiteaAvailability.dockerAvailable()
})
class ContainerSeedBranchSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'seed-1'
    static final String BRANCH = 'gnomish/seed-1'
    static final ResourceLimits LIMITS = new ResourceLimits('2', '512m', 256L, '10g')

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()
    private final DockerCli docker = new DockerCli()
    private final String key = 'seed-' + System.nanoTime()
    private Path source
    /** The branch's first commit, an ancestor of its tip. */
    private String first
    private String tip

    def setupSpec() {
        GitSandboxImage.ensureBuilt()
    }

    def setup() {
        source = initWorkingRepo(tempDir, 'factory-clone')
        commit(source, 'seed.txt', 'seed')
        first = currentHead(source)
        gitOutput(source, 'checkout', '-q', '-b', BRANCH)
        commit(source, 'work.txt', 'work')
        tip = currentHead(source)
        gitOutput(source, 'checkout', '-q', '--detach')
    }

    def cleanup() {
        ids('ps', '-aq').each { docker.run(['rm', '-f', it]) }
        ids('volume', 'ls', '-q').each { docker.run(['volume', 'rm', it]) }
        ids('network', 'ls', '-q').each { docker.run(['network', 'rm', it]) }
    }

    /** What the daemon lists under this spec's own task label. */
    private List<String> ids(String... listing) {
        def answer = docker.run((listing as List<String>) + [
            '--filter',
            'label=' + FactoryDockerLabels.taskLabelAssignment(key)
        ])
        assert answer.ok(): "docker ${listing} failed: ${answer.stderr()}"
        answer.stdout().forParsing().readLines()*.strip().findAll { it }
    }

    private ContainerTaskExecutionEnvironment env() {
        new ContainerTaskExecutionEnvironment(
                BoxEquipmentFixture.forBox(docker, GitSandboxImage.IMAGE, LIMITS, new VirtualClock()),
                BoxNames.cell(key), new BoxGitLink(source, new ContainerHarvestFetch(runner, source)),
                ChildEnvAllowlist.none(), StampFixture.tracked())
    }

    private static String inBox(ContainerTaskExecutionEnvironment e, String script) {
        def handle = e.exec(new ExecCommand(['sh', '-c', script], [:], null, StderrPolicy.MERGED))
        def out = new String(handle.output().stream().readAllBytes(), StandardCharsets.UTF_8).trim()
        assert handle.waitForExit() == 0: "in-box script failed: ${script}\n${out}"
        out
    }

    /** The task's branch is gone; a tag of its very name holds the commit it stood at. */
    private void replaceBranchWithTag() {
        gitOutput(source, 'tag', BRANCH, tip)
        gitOutput(source, 'update-ref', '-d', 'refs/heads/' + BRANCH)
        assert gitExitCode(source, 'show-ref', '--exists', 'refs/heads/' + BRANCH) == 2
        assert gitExitCode(source, 'show-ref', '--exists', 'refs/tags/' + BRANCH) == 0
    }

    // Scenario: git/git-task-persistence / A tag of the branch's name does not stand in for the branch of a box
    def "FR12: a tag of the branch's name does not stand in for the missing branch: #asked"() {
        given:
        replaceBranchWithTag()
        def box = env()

        when:
        box.materialize(BRANCH, pin.call(this) as String)

        then: 'the seed step is refused, and the message names the missing branch and what HEAD was'
        def refused = thrown(DockerCommandFailedException)
        refused.message.startsWith('docker seed clone for ' + key)
        refused.message.contains('the box has no branch refs/heads/' + BRANCH +
                ': after the seed clone its HEAD is detached at ' + tip)

        and: 'no container was started, the helper is gone, and the environment runs nothing'
        ids('ps', '-aq') == []

        when:
        box.exec(ExecCommand.of(['true']))

        then:
        thrown(IllegalStateException)

        when: 'what the part-way creation left is disposed'
        box.dispose()

        then:
        ids('volume', 'ls', '-q') == []
        ids('network', 'ls', '-q') == []

        where:
        asked | pin
        'the tag\'s own commit' | { it.tip }
        'an earlier commit the tag reaches' | { it.first }
        'no commit' | { null }
    }

    // The continued round reads no branch before its clone: its box is asked for a commit alone.
    // Scenario: git/git-task-persistence / A tag of the branch's name does not stand in for the branch of a box
    def "FR12: the round box hands out no box for a missing branch and records none"() {
        given:
        replaceBranchWithTag()
        def rounds = new RoundBox({ RoundToken served ->
            env()
        }, runner, source, TASK, new CurrentRound())

        when:
        rounds.forRound(RoundToken.of(tip), TestLaws.empty())

        then:
        def refused = thrown(DockerCommandFailedException)
        refused.message.contains('the box has no branch refs/heads/' + BRANCH)
        rounds.current().empty
        ids('ps', '-aq') == []
    }

    // Scenario: git/git-task-persistence / Operator tags do not enter the box
    def "FR12: the box is on the task branch and holds no tag: #label"() {
        given: 'a tag of the branch\'s name, where there is one, names another commit than the branch'
        if (tagged) {
            gitOutput(source, 'tag', BRANCH, first)
        }
        def box = env()

        when:
        box.materialize(BRANCH, pinned ? first : null)

        then:
        inBox(box, 'git symbolic-ref HEAD') == 'refs/heads/' + BRANCH
        inBox(box, 'git rev-parse HEAD') == (pinned ? first : tip)
        inBox(box, 'git for-each-ref refs/tags') == ''

        where:
        label | tagged | pinned
        'a tag of its name beside the branch' | true | false
        'a tag of its name, and a commit asked' | true | true
        'no tag' | false | false
        'no tag, and a commit asked' | false | true
    }
}
