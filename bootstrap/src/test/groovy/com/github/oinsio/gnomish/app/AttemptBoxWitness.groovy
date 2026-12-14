package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.agent.AgentProgressListener
import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource
import com.github.oinsio.gnomish.app.port.agent.TerminalClose
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.charset.StandardCharsets
import java.nio.file.Path

/**
 * Watches a container run's boxes from inside the run, at the boundaries of each attempt (task 11.1
 * of harden-verification-integrity): the production support is decorated, never replaced, so every
 * box is the one the run itself created. At each step it records which round box serves the round,
 * what a probe run in a live box sees of the fake agent's leftovers ({@code leave-behind}: a file
 * under the task user's home and a detached process), how long each box creation and disposal took,
 * and it has {@link SweepWitness} sweep the host. It records; the spec asserts.
 */
final class AttemptBoxWitness {

    /**
     * Prints {@code file=<present|absent> process=<present|absent>} for the fake agent's leftovers. The
     * script never spells the leftover's word whole, so its own command line is not counted.
     */
    private static final String PROBE = 'n=gnomish-fake; h=$(getent passwd "$(id -u)" | cut -d: -f6); ' +
    'f=absent; [ -e "$h/.cache/$n-leftover" ] && f=present; p=absent; ' +
    'for d in /proc/[0-9]*; do tr "\\000" " " < "$d/cmdline" 2>/dev/null | grep -q "$n-leftove[r]" && p=present; done; ' +
    'echo "file=$f process=$p"'

    final String taskId
    final SweepWitness sweeps
    /** The round box serving each round, in order of opening. */
    final List<String> roundBoxes = []
    /** Each step's probe line, by step name. */
    final Map<String, String> probes = [:]
    /** Each step's box state as the spec asserts it, by step name. */
    final Map<String, Object> facts = [:]
    /** Milliseconds of each timed box operation, by step name. */
    final Map<String, Long> millis = [:]
    private int round
    private int chain

    AttemptBoxWitness(String taskId, SweepWitness sweeps) {
        this.taskId = taskId
        this.sweeps = sweeps
    }

    /** {@code inner}'s supports, each watched by this witness. */
    ContainerSupportFactory over(ContainerSupportFactory inner) {
        { Path cloneDir, String id, PipelineDefinition definition, List<String> scrub ->
            new Support(inner.create(cloneDir, id, definition, scrub))
        } as ContainerSupportFactory
    }

    private static String probe(TaskExecutionEnvironment box) {
        def handle = box.exec(new ExecCommand(['sh', '-c', PROBE], [:], null, StderrPolicy.MERGED))
        def out = new String(handle.output().stream().readAllBytes(), StandardCharsets.UTF_8).trim()
        handle.waitForExit()
        out
    }

    private <T> T timed(String step, Closure<T> work) {
        long start = System.nanoTime()
        T result = work.call()
        millis[step] = (System.nanoTime() - start).intdiv(1_000_000L) as long
        result
    }

    /** The task's box containers other than the round box, newest first: the verification box while a chain runs. */
    private List<String> otherBoxes() {
        sweeps.objects().keySet().findAll {
            it.startsWith("gnomish-box-${taskId}") && !roundBoxes.contains(it)
        } as List<String>
    }

    private final class Support implements SandboxRunSupport {
        @Delegate
        private final SandboxRunSupport inner

        Support(SandboxRunSupport inner) {
            this.inner = inner
        }

        @Override
        TaskExecutionEnvironment firstBox(EnvironmentLaw law) {
            def box = timed('first box') { inner.firstBox(law) }
            sweeps.pass('first box')
            box
        }

        @Override
        SandboxRunPieces pieces(PendingVerification pending, EnvironmentLaw law) {
            def p = inner.pieces(pending, law)
            new SandboxRunPieces(new WatchedRounds(p.executorRounds()), new Checks(p.checkEnvironments()), p.freshBoxes(),
                    p.attemptReader(), p.attemptDelivery(), p.rounds(), p.pendingVerification(), p.diskProbe(), p.attemptClone())
        }
    }

    private final class WatchedRounds implements RoundEnvironmentSource {
        private final RoundEnvironmentSource inner

        WatchedRounds(RoundEnvironmentSource inner) {
            this.inner = inner
        }

        @Override
        RoundEnvironmentSource.Round openRound(StageExecutor.Request request) {
            def n = ++round
            def previous = roundBoxes ? roundBoxes.last() : null
            def opened = timed("open round ${n}".toString()) {
                inner.openRound(request)
            }
            roundBoxes << ContainerE2eDocker.named('box', taskId)
            facts["round ${n}: previous box exists at the open".toString()] = previous != null && ContainerE2eDocker.containerExists(previous)
            probes["round ${n} at its open".toString()] = probe(opened.environment())
            sweeps.pass("round ${n} open")
            new WatchedRound(opened, n)
        }

        @Override
        RoundEnvironmentSource.Round continueRound(StageExecutor.Request request) {
            inner.continueRound(request)
        }

        @Override
        RoundIdentity identity() {
            inner.identity()
        }
    }

    private final class WatchedRound implements RoundEnvironmentSource.Round {
        @Delegate
        private final RoundEnvironmentSource.Round inner
        private final int n

        WatchedRound(RoundEnvironmentSource.Round inner, int n) {
            this.inner = inner
            this.n = n
        }

        @Override
        AgentProgressListener roundListener() {
            inner.roundListener()
        }

        @Override
        void closeRound(TerminalClose close) {
            probes["round ${n} after its agent".toString()] = probe(inner.environment())
            inner.closeRound(close)
            sweeps.pass("round ${n} closed")
        }
    }

    private final class Checks implements CheckEnvironmentSource {
        private final CheckEnvironmentSource inner

        Checks(CheckEnvironmentSource inner) {
            this.inner = inner
        }

        @Override
        CheckEnvironmentSource.Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
            def n = ++chain
            def acquired = timed("verification box ${n}".toString()) {
                inner.acquire(check, workspace)
            }
            facts["chain ${n}: round box running".toString()] = ContainerE2eDocker.containerRunning(roundBoxes.last())
            facts["chain ${n}: verification boxes".toString()] = otherBoxes()
            probes["verification box ${n}".toString()] = probe(acquired.environment())
            sweeps.pass("chain ${n} acquired")
            acquired
        }

        @Override
        void chainEnded(AttemptKey key) {
            timed("chain end ${chain}".toString()) { inner.chainEnded(key) }
            facts["chain ${chain}: boxes left after its end".toString()] = otherBoxes()
            sweeps.pass("chain ${chain} ended")
        }

        @Override
        List<Denial> heldBoxDenials() {
            inner.heldBoxDenials()
        }
    }
}
