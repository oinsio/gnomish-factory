package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.runner.AgentCheckBinding
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.AttemptCommitWorkspaces
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Files

/**
 * Design D14 of fix-egress-denial-channel, for a {@code judge} check: the request's own box is read
 * when its try ends, through the check round, so the judge check's result carries the denials its box
 * recorded — each judge its own box's — and a judge on the host, whose environment holds no guard,
 * carries none.
 *
 * <p>FR14 of fix-egress-denial-channel.
 */
class JudgeCheckDenialsSpec extends JudgeDispatchSpecBase {

    static Denial denial(String host, String event) {
        new Denial(new Finding("egress denied: ${host}".toString(), host, null), new DenialIdentity('start-1', event))
    }

    /** A host box standing in for a judge box whose guard recorded {@link #recorded}, read once. */
    static final class GuardedBox implements TaskExecutionEnvironment {
        @Delegate
        final HostTaskExecutionEnvironment host
        final List<Denial> recorded
        int reads

        GuardedBox(HostTaskExecutionEnvironment host, List<Denial> recorded) {
            this.host = host
            this.recorded = recorded
        }

        @Override
        List<Denial> readDenials() {
            reads++
            reads == 1 ? recorded : []
        }
    }

    // Scenario: sandbox/sandbox-egress / A judge's denial is recorded with the judge check
    def "FR14: a judge request refused in its own box carries that box's denial, each judge its own"() {
        given:
        List<GuardedBox> boxes = []
        Map<String, List<Denial>> refusals = [first: [denial('first.example', '1')], second: [denial('second.example', '1')]]
        FreshBoxSource source = { String commit, List<String> egress ->
            def dir = Files.createDirectories(root.resolve("judge-${boxes.size()}"))
            def host = new HostTaskExecutionEnvironment(dir, new VirtualClock(), ChildEnvAllowlist.none(), launch)
            host.materialize('gnomish/TASK-7', null)
            def box = new GuardedBox(host, boxes.isEmpty() ? refusals.first : refusals.second)
            boxes << box
            new CheckEnvironmentSource.Acquired() {
                        TaskExecutionEnvironment environment() {
                            box
                        }

                        void close() {
                            box.dispose()
                        }
                    }
        } as FreshBoxSource
        def runners = runners(new FakeDialect())
        def law = PipelineLaw.ofContent(['first.md': CRITERIA, 'second.md': CRITERIA])
        def dispatch = dispatch(AgentCheckBinding.inFreshBoxes(runners, source), runners, law)
        verdict = '{"passed":true,"findings":[]}'
        def attempt = AttemptCommitWorkspaces.at('b' * 40)

        when:
        def first = run(dispatch, JudgeChecks.agent('first.md', 'opus'), attempt, 0)
        def second = run(dispatch, JudgeChecks.agent('second.md', 'opus'), attempt, 1)

        then:
        first.denials() == refusals.first
        second.denials() == refusals.second
        boxes*.reads == [1, 1]
    }

    // Scenario: sandbox/sandbox-egress / A check on the host records no denial
    def "FR14: a judge on the host carries an empty denials list"() {
        given:
        def runners = runners(new FakeDialect())
        def law = PipelineLaw.ofContent(['first.md': CRITERIA])
        def dispatch = dispatch(AgentCheckBinding.onHost(runners, ChildEnvAllowlist.none(), launch, TestLaws.empty()), runners, law)
        verdict = '{"passed":true,"findings":[]}'

        when:
        def result = run(dispatch, JudgeChecks.agent('first.md', 'opus'), new DirectoryWorkspace(Files.createDirectories(root.resolve('wc'))), 0)

        then:
        derived(result) instanceof com.github.oinsio.gnomish.domain.engine.Verdict.Pass
        result.denials() == []
    }
}
