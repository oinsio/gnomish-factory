package com.github.oinsio.gnomish.adapter.agent.runner

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.port.AttemptCommitWorkspace
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import spock.lang.Timeout

/**
 * Design D14 of fix-egress-denial-channel: a judge request in a box of its own reads that box's
 * denials when its try ends; a request on the host, whose environment holds no guard, reads none; and
 * a request whose box could not be built reads none.
 *
 * <p>FR14 of fix-egress-denial-channel.
 */
@Timeout(60)
class AgentCheckBindingDenialsSpec extends AgentEntrySpecBase {

    static final Denial DENIED = new Denial(new Finding('egress denied: x.example', 'x.example', null), new DenialIdentity('s', '1'))

    def "FR14: a judge request's try reads the denials of its own box, at the read"() {
        given:
        def box = Mock(TaskExecutionEnvironment)
        def acquired = new CheckEnvironmentSource.Acquired() {
                    TaskExecutionEnvironment environment() {
                        box
                    }

                    void close() {}
                }
        FreshBoxSource boxes = { String commit, List<String> egress ->
            acquired
        } as FreshBoxSource
        def bound = AgentCheckBinding.inFreshBoxes(runners(), boxes).bind({
            -> 'abc123'
        } as AttemptCommitWorkspace)

        when:
        def read = bound.denials().read()

        then:
        1 * box.readDenials() >> [DENIED]
        read == [DENIED]
    }

    def "FR14: a request on the host reads no denial"() {
        given:
        def bound = AgentCheckBinding.onHost(runners(), ChildEnvAllowlist.none(), launch, TestLaws.empty())
                .bind(new DirectoryWorkspace(workspace))

        expect:
        bound.denials().read() == []

        cleanup:
        bound?.release()?.run()
    }

    def "FR14: a request whose box could not be built reads no denial"() {
        given:
        FreshBoxSource boxes = { String commit, List<String> egress ->
            throw new IllegalStateException('no image')
        } as FreshBoxSource

        expect:
        AgentCheckBinding.inFreshBoxes(runners(), boxes).bind({
            -> 'abc123'
        } as AttemptCommitWorkspace).denials().read() == []
    }
}
