package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.port.AttemptCommitWorkspace
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.executorcontract.Capability
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.standin.StandIn

/**
 * Design D14 of fix-egress-denial-channel: a {@code program} check request in a box of its own reads
 * that box's denials when its try ends — the read the check round asks before the box's release — and
 * a consult's box is read the same way; a request that got no box reads none.
 *
 * <p>FR14 of fix-egress-denial-channel.
 */
class ProgramCheckBindingDenialsSpec extends ProgramPollSpecBase {

    static final CheckRef REF = CheckRef.of(0, VerifyChecks.command('lint'))
    static final Denial DENIED = new Denial(new Finding('egress denied: x.example', 'x.example', null), new DenialIdentity('s', '1'))

    private ProgramCheckBinding binding(FreshBoxSource boxes) {
        def declaration = new ExecutorDeclaration(ProgramFixtures.NAME, ExecutorDeclaration.Type.PROGRAM,
                [
                    StandIn.executor('reference').toString()
                ], [:], [], [])
        new ProgramCheckBinding(new DescribedProgram(declaration, ProgramFixtures.describe([Capability.POLL]), []),
        ProgramFixtures.equipment(stderrParent), runs, boxes)
    }

    private static FreshBoxSource over(TaskExecutionEnvironment box) {
        def acquired = new CheckEnvironmentSource.Acquired() {
                    TaskExecutionEnvironment environment() {
                        box
                    }

                    void close() {}
                }
        [freshBox: { String c, List<String> e ->
                acquired
            }, judgeBox: { String c, List<String> e ->
                acquired
            }] as FreshBoxSource
    }

    def "FR14: a program check's try reads the denials of its own box, at the read"() {
        given:
        def box = Mock(TaskExecutionEnvironment)
        def bound = binding(over(box)).bind(REF, {
            -> 'a' * 40
        } as AttemptCommitWorkspace)

        when:
        def read = bound.denials().read()

        then:
        1 * box.readDenials() >> [DENIED]
        read == [DENIED]
    }

    def "FR14: an arbiter consult's binding reads its own judge box too"() {
        given:
        def box = Mock(TaskExecutionEnvironment)
        def bound = binding(over(box)).consulted({
            -> 'a' * 40
        } as AttemptCommitWorkspace)

        when:
        def read = bound.denials().read()

        then:
        1 * box.readDenials() >> [DENIED]
        read == [DENIED]
    }

    def "FR14: a request whose box could not be built reads no denial"() {
        given:
        FreshBoxSource failing = [freshBox: { String c, List<String> e ->
                throw new IllegalStateException('no runtime')
            },
            judgeBox: { String c, List<String> e ->
                throw new IllegalStateException('no runtime')
            }] as FreshBoxSource

        expect:
        binding(failing).bind(REF, {
            -> 'a' * 40
        } as AttemptCommitWorkspace).denials().read() == []
    }
}
