package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.ClosedRounds
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Path
import java.util.function.Function
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Design D14 of fix-egress-denial-channel: the read of the box a check source holds across the chain,
 * which every built-in check's try asks. The sandboxed source reads its held verification box — each
 * read answering what the box recorded since the previous one, so the checks of one chain get their
 * own — and none when it holds no box; the host and runless sources hold none and answer none.
 *
 * <p>FR14 of fix-egress-denial-channel.
 */
class CheckSourceHeldBoxDenialsSpec extends Specification {

    private static final String SHA = 'a'.repeat(40)

    @TempDir
    Path tempDir

    static Denial denial(String host, String event) {
        new Denial(new Finding("egress denied: ${host}".toString(), host, null), new DenialIdentity('start-1', event))
    }

    private static SandboxCheckEnvironmentSource sandbox(TaskExecutionEnvironment box) {
        new SandboxCheckEnvironmentSource(({ String commit ->
            box
        } as Function<String, TaskExecutionEnvironment>),
        RequestBoxesFixture.none(), 'gnomish/t', TestLaws.recording())
    }

    def "FR14: a sandboxed source holding no box answers none and reads nothing"() {
        given:
        def box = Mock(TaskExecutionEnvironment)

        when:
        def read = sandbox(box).heldBoxDenials()

        then:
        read == []
        0 * box.readDenials()
    }

    def "FR14: the held verification box is read once per ask, each ask answering the box's new denials"() {
        given: 'the box answers each read with what it recorded since the previous one'
        def box = Mock(TaskExecutionEnvironment)
        def source = sandbox(box)
        source.acquire(VerifyChecks.command('npm ci'), new RecordedAttemptCommitWorkspace(ClosedRounds.at(SHA)))

        when: 'two checks of the chain each ask once'
        def first = source.heldBoxDenials()
        def second = source.heldBoxDenials()

        then:
        2 * box.readDenials() >>> [
            [denial('one.example', '1')],
            [denial('two.example', '2')]
        ]
        first == [denial('one.example', '1')]
        second == [denial('two.example', '2')]
    }

    def "FR14: after the chain ended the source holds no box, so it answers none"() {
        given:
        def box = Mock(TaskExecutionEnvironment)
        def source = sandbox(box)
        source.acquire(VerifyChecks.command('npm ci'), new RecordedAttemptCommitWorkspace(ClosedRounds.at(SHA)))
        source.chainEnded(new AttemptKey('T-1', 'build', 0))

        when:
        def read = source.heldBoxDenials()

        then:
        read == []
        0 * box.readDenials()
    }

    def "FR14: a request box of the same source is not the held box: its denials are not the built-ins' read"() {
        given: 'a request box with a denial, and no verification box held'
        def requestBox = Mock(TaskExecutionEnvironment) {
            readDenials() >> [denial('judge.example', '1')]
        }
        def source = new SandboxCheckEnvironmentSource(({ String commit ->
            throw new AssertionError('no verification box')
        } as Function<String, TaskExecutionEnvironment>),
        new SandboxCheckEnvironmentSource.RequestBoxes({ c, e ->
            requestBox
        }, { c, e ->
            requestBox
        }), 'gnomish/t',
        TestLaws.recording())
        source.judgeBox(SHA, [])

        expect:
        source.heldBoxDenials() == []
    }

    def "FR14: the host source holds no box and answers none, also after a check ran"() {
        given:
        def source = new HostCheckEnvironmentSource(new VirtualClock(), ChildEnvAllowlist.none(), TestLaws.recording())
        source.acquire(VerifyChecks.command('true'), new DirectoryWorkspace(tempDir)).close()

        expect:
        source.heldBoxDenials() == []
    }

    def "FR14: the runless source holds no box and answers none"() {
        expect:
        new RunlessCheckEnvironments().heldBoxDenials() == []
    }
}
