package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.runner.AgentCheckBinding
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException.Unavailability
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.workspace.fake.AttemptCommitWorkspaces
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import java.nio.file.Files

/**
 * FR11, FR12 of add-decision-arbiter (design D13, D14): a judge check's fresh box that the runtime
 * could not create is an {@code environment} failure the run's retry owner issues again in a new box,
 * and the check is cannot-verify once its retries end the same way; a box whose self-check failed is
 * {@code refused}, issued once, its one box the only box. Driven through the run's check dispatch
 * over the {@code claude} entry's check half in fresh boxes.
 */
class JudgeCheckBoxRetrySpec extends JudgeDispatchSpecBase {

    final List<String> asked = []

    /** Fresh boxes whose first {@code failures} materializes fail with {@code unavailability}. */
    private FreshBoxSource failingFirst(int failures, Unavailability unavailability) {
        { String commit, List<String> egress ->
            asked << commit
            if (asked.size() <= failures) {
                throw new CheckEnvironmentUnavailableException(unavailability, "box ${asked.size()} failed")
            }
            def box = new HostTaskExecutionEnvironment(Files.createDirectories(root.resolve("fresh-${asked.size()}")),
                    new VirtualClock(), ChildEnvAllowlist.none(), launch)
            box.materialize('gnomish/TASK-7', null)
            new CheckEnvironmentSource.Acquired() {
                        TaskExecutionEnvironment environment() {
                            box
                        }

                        void close() {
                            box.dispose()
                        }
                    }
        } as FreshBoxSource
    }

    private ExecutionResult judged(FreshBoxSource boxes) {
        def runners = runners(new FakeDialect())
        def dispatch = dispatch(AgentCheckBinding.inFreshBoxes(runners, boxes), runners, PipelineLaw.ofContent(['first.md': CRITERIA]))
        verdict = '{"passed":true,"findings":[]}'
        run(dispatch, JudgeChecks.agent('first.md', 'opus'), AttemptCommitWorkspaces.at('b' * 40))
    }

    // Scenario: sandbox/execution-environment / A check during a runtime outage follows the retry capability
    def "FR12: a judge check whose fresh box the runtime cannot create is tried in three boxes and is cannot-verify"() {
        when:
        def result = judged(failingFirst(3, Unavailability.BOX_NOT_CREATED))

        then: 'three materializes at the attempt commit, no agent launched, and no fourth'
        asked == ['b' * 40] * 3
        agentLaunches.isEmpty()

        and: 'an infrastructure failure naming environment, the tries and the last failure'
        def failed = result.status() as ExecutionResult.Failed
        failed.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
        failed.reason().forLog().contains('environment: after 3 tries: ')
        failed.reason().forLog().contains('box 3 failed')
    }

    def "FR12: a judge check whose first fresh box the runtime cannot create passes in the second"() {
        when:
        def result = judged(failingFirst(1, Unavailability.BOX_NOT_CREATED))

        then:
        asked.size() == 2
        agentLaunches.size() == 1
        derived(result) instanceof Verdict.Pass
    }

    // Scenario: executor/infrastructure-retry / A failed self-check is not retried
    // Scenario: sandbox/sandbox-egress / Fresh judge environment is self-checked too
    def "FR11, FR12: a judge check whose fresh box failed its self-check is refused, issued once in its one box"() {
        when:
        def result = judged(failingFirst(3, Unavailability.SELF_CHECK_FAILED))

        then: 'one box — the one the source keeps for inspection — and no vote ran'
        asked.size() == 1
        agentLaunches.isEmpty()

        and: 'an infrastructure failure with the reason refused'
        def failed = result.status() as ExecutionResult.Failed
        failed.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
        failed.reason().forLog().startsWith('refused: ')
    }
}
