package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.gittransfer.GitInvocation
import com.github.oinsio.gnomish.gittransfer.GitTransfer
import com.github.oinsio.gnomish.gittransfer.TransferSource.SeedPath
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR3, design D3 of add-sandbox-core; FR2 of add-serve-sandbox-lifecycle: the one-shot seed-clone
 * helper's argv, asserted literally.
 *
 * <p>{@code ContainerTaskExecutionEnvironmentUnitSpec} already asserts that the materializer
 * issues this command — but it does so by comparing against {@code DockerCommands.seedClone(...)}
 * itself, so it cannot see the argv being wrong, only being different from what the materializer
 * asked for. The properties below are the ones a wrong argv would silently cost: the helper is
 * throwaway ({@code --rm}) and anonymous (no {@code --name}, which is exactly why the sweep's role
 * classifier recognizes it by its namelessness, task 3.3), it is network-less, it mounts the
 * factory clone read-only, and it carries the full four-label ownership set like every other
 * factory object.
 */
class DockerSeedCloneCommandSpec extends Specification {

    static final String KEY = 'org-repo-42'
    static final String GIT_CONFIG_GLOBAL = 'GIT_CONFIG_GLOBAL'
    static final RunOwnership OWNERSHIP = StampFixture.tracked('proj-1')

    /** FR9 of own-git-invocation-policy: the policy's event-level hook switches, after its eight pairs. */
    static final String HOOK_SWITCHES = GitInvocation.configPairs().drop(16).join(' ')

    // Scenario: sandbox/execution-environment / Every factory object is labelled from creation
    def "seedClone is a throwaway, anonymous, network-less helper with the full ownership label set"() {
        when:
        def argv = DockerCommands.seedClone(BoxNames.name(KEY), 'gnomish/img', '/factory/clone', 'gnomish/task-x', null, StampFixture.seedHelper(BoxNames.name(KEY), OWNERSHIP))

        then: 'throwaway and anonymous: --rm, and no --name for the sweep to classify it by'
        argv[0..1] == ['run', '--rm']
        !argv.contains('--name')

        and: 'the whole stamp, in the same order every other factory object carries it'
        argv[2..15] == [
            '--label',
            'com.github.oinsio.gnomish.factory=true',
            '--label',
            'com.github.oinsio.gnomish.task=' + KEY,
            '--label',
            'com.github.oinsio.gnomish.mode=tracked',
            '--label',
            'com.github.oinsio.gnomish.project=proj-1',
            '--label',
            'com.github.oinsio.gnomish.role=seed-helper',
            '--label',
            'com.github.oinsio.gnomish.instance=' + StampFixture.INSTANCE.value(),
            '--label',
            'com.github.oinsio.gnomish.epoch=7'
        ]

        and: 'no network, the factory clone read-only, the task volume at the working copy'
        argv[16..21] == [
            '--network',
            'none',
            '-v',
            '/factory/clone:' + DockerSeedCloneCommand.SEED_SOURCE + ':ro',
            '-v',
            'gnomish-vol-' + KEY + '-s1:' + ContainerTaskExecutionEnvironment.WORKING_COPY
        ]

        and: 'the branch reaches the constant script as a positional parameter, never interpolated'
        argv[22] == 'gnomish/img'
        argv[23..24] == ['sh', '-c']
        !argv[25].contains('gnomish/task-x')
        argv[26..27] == ['gnomish', 'gnomish/task-x']

        and: 'no pin argument when none was chosen'
        argv.size() == 28
    }

    def "an explicit commit pin is appended as the script's second positional parameter"() {
        when:
        def argv = DockerCommands.seedClone(BoxNames.name(KEY), 'gnomish/img', '/factory/clone', 'gnomish/task-x', 'abc123', StampFixture.seedHelper(BoxNames.name(KEY), OWNERSHIP))

        then:
        argv.size() == 29
        argv[-3..-1] == [
            'gnomish',
            'gnomish/task-x',
            'abc123'
        ]
        !argv[25].contains('abc123')
    }

    def "a manual-mode helper differs from a tracked one in the mode label and the epoch it has no tenure for"() {
        given:
        def manual = DockerCommands.seedClone(
                BoxNames.name(KEY), 'gnomish/img', '/factory/clone', 'gnomish/task-x', null,
                StampFixture.seedHelper(BoxNames.name(KEY), StampFixture.manual('proj-1')))

        def tracked = DockerCommands.seedClone(
                BoxNames.name(KEY), 'gnomish/img', '/factory/clone', 'gnomish/task-x', null, StampFixture.seedHelper(BoxNames.name(KEY), OWNERSHIP))

        expect:
        manual.contains('com.github.oinsio.gnomish.mode=manual')
        tracked.contains('com.github.oinsio.gnomish.mode=tracked')

        and: 'a manual helper carries no epoch: its mode has no tenure (design D14 of harden-verification-integrity)'
        !manual.any { it.startsWith(FactoryDockerLabels.EPOCH_LABEL) }
        tracked.contains(FactoryDockerLabels.EPOCH_LABEL + '=' + StampFixture.EPOCH.token())

        and: 'nothing else about the helper changes with the ownership mode'
        def trackedWithoutEpoch = new ArrayList<String>(tracked)
        def at = trackedWithoutEpoch.indexOf(FactoryDockerLabels.EPOCH_LABEL + '=' + StampFixture.EPOCH.token())
        trackedWithoutEpoch.remove(at)
        trackedWithoutEpoch.remove(at - 1)
        manual.findAll { it != 'com.github.oinsio.gnomish.mode=manual' } ==
        trackedWithoutEpoch.findAll {
            it != 'com.github.oinsio.gnomish.mode=tracked'
        }
    }

    // FR7, design D6 of own-git-transfer-argv: the identity claim "the seed script's environment
    //     is the owner's" — the clone line is the SeedPath value rendered, with the branch
    //     placeholder as "$1" and the global file the script writes safe.directory into.
    // Scenario: git/git-transfer / The seed clone's branch stays a positional parameter
    def "the seed script's clone line is the owner's SeedPath value, rendered with the branch as the shell word \$1"() {
        given: "the owner's value for the helper's fixed paths"
        def owner = GitTransfer.clone(new SeedPath(
                        Path.of(DockerSeedCloneCommand.SEED_SOURCE), Path.of(ContainerTaskExecutionEnvironment.WORKING_COPY)))

        when:
        def script = DockerCommands.seedClone(
                BoxNames.name(KEY), 'gnomish/img', '/factory/clone', 'gnomish/task-x', null, StampFixture.seedHelper(BoxNames.name(KEY), OWNERSHIP))[25]

        then: 'the production script is the rendering of that value, and nothing else'
        script == DockerSeedCloneCommand.seedScript(owner)

        and: 'the clone line, literally: unsets first, then the assignments, then git and the owner\'s argv, the invocation policy\'s pairs first (FR4 of own-git-invocation-policy), the eight spelled here and the event-level hook switches after them (FR9; their list is pinned by GitInvocationSpec)'
        script.readLines().contains('env'
                + ' -u GIT_CONFIG_PARAMETERS -u GIT_CONFIG_COUNT -u GIT_OBJECT_DIRECTORY'
                + ' -u GIT_ALTERNATE_OBJECT_DIRECTORIES -u GIT_WORK_TREE -u GIT_INDEX_FILE'
                + ' GIT_ALLOW_PROTOCOL=file GIT_CONFIG_GLOBAL=/tmp/gnomish-seed-gitconfig'
                + ' GIT_CONFIG_SYSTEM=/dev/null XDG_CONFIG_HOME=/dev/null'
                + ' git -c core.hooksPath=/dev/null -c commit.gpgSign=false -c tag.gpgSign=false'
                + ' -c core.fsmonitor=false -c branch.autoSetupMerge=false -c maintenance.auto=false -c gc.auto=0'
                + ' -c core.useReplaceRefs=false'
                + ' ' + HOOK_SWITCHES
                + ' -c fetch.recurseSubmodules=no -c submodule.recurse=false -c fetch.prune=false'
                + ' -c fetch.fsckObjects=true -c transfer.fsckObjects=true'
                + ' -c fetch.fsck.badTimezone=ignore -c fetch.fsck.missingSpaceBeforeDate=ignore'
                + ' -c fetch.fsck.zeroPaddedFilemode=ignore'
                + ' clone --no-local --no-hardlinks --single-branch --no-tags --no-recurse-submodules'
                + ' --branch "$1" --end-of-options /gnomish/src /gnomish/work')

        and: 'the script writes safe.directory into the very file the owner names as the global scope'
        script.contains("export GIT_CONFIG_GLOBAL=${owner.environment().get('GIT_CONFIG_GLOBAL').get()}\n")
        owner.environment().get('GIT_CONFIG_GLOBAL').get() == SeedPath.SAFE_DIRECTORY_CONFIG
        script.contains('git config --global --add safe.directory ' + DockerSeedCloneCommand.SEED_SOURCE + '\n')
        script.contains('git config --global --add safe.directory ' + DockerSeedCloneCommand.SEED_SOURCE + '/.git\n')

        and: 'the branch is the helper\'s first positional parameter and never part of the literal'
        script.contains('--branch "$1" --end-of-options')
        !script.contains(GitTransfer.BRANCH_PARAMETER)
        !script.contains('gnomish/task-x')

        and: 'FR9, D12 of harden-verification-integrity: no reuse branch — the helper seeds a new volume only, and a pin is applied after the clone'
        !script.contains('if [ ! -d')
        !script.contains('fi\ncd ')
        script.contains('if [ -n "${2:-}" ]; then git reset --hard "$2"; fi')

        and: 'FR12 of fix-torn-pair-read: between the clone and the pin, HEAD must name the branch, compared as a quoted word'
        def lines = script.readLines()
        def check = lines.indexOf('at=$(git symbolic-ref -q HEAD) || at="detached at $(git rev-parse HEAD || true)"')
        lines[check - 1] == 'cd ' + ContainerTaskExecutionEnvironment.WORKING_COPY
        lines[check + 1..check + 4] == [
            'if [ "$at" != "refs/heads/$1" ]; then',
            '    printf \'%s\\n\' "the box has no branch refs/heads/$1: after the seed clone its HEAD is $at" >&2',
            '    exit 1',
            'fi'
        ]
        lines.findIndexOf { it.contains('git reset --hard "$2"') } > check + 4

        and: 'the box keeps no remote at all — harvest fetches factory-side'
        script.contains('git remote remove origin')
    }

    def "a clone value that names no global file cannot be rendered: safe.directory would have nowhere to go"() {
        given: "the owner's value with its global-file entry #label"
        def owner = GitTransfer.clone(new SeedPath(Path.of('/src'), Path.of('/dest')))
        def environment = new LinkedHashMap<>(owner.environment())
        if (entry == null) {
            environment.remove(GIT_CONFIG_GLOBAL)
        } else {
            environment[GIT_CONFIG_GLOBAL] = entry
        }

        when:
        DockerSeedCloneCommand.seedScript(new GitTransfer(owner.argv(), environment))

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('GIT_CONFIG_GLOBAL')

        where:
        label | entry
        'unset' | Optional.<String>empty()
        'missing' | null
    }

    def "a word that would need shell quoting is refused, never quoted: #label"() {
        given: "the owner's value with one element replaced by #label"
        def owner = GitTransfer.clone(new SeedPath(Path.of('/src'), Path.of('/dest')))
        def argv = owner.argv().collect { it == '--no-local' ? argvWord : it }
        def environment = new LinkedHashMap<>(owner.environment())
        environment.putAll(environmentEntries)

        when:
        DockerSeedCloneCommand.seedScript(new GitTransfer(argv, environment))

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('shell quoting')
        e.message.contains(word)

        where:
        label | argvWord | environmentEntries | word
        'an argv element with $' | '--x=$HOME' | [:] | '--x=$HOME'
        'an argv element with space'| '--x y' | [:] | '--x y'
        'a value with a quote' | '--no-local' | [GIT_ALLOW_PROTOCOL: Optional.of('fi"le')] | 'fi"le'
        'an unset name with ;' | '--no-local' | ['GIT_X;rm': Optional.empty()] | 'GIT_X;rm'
    }
}
