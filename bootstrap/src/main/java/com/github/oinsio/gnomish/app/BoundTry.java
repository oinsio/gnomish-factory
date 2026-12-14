package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.agent.RoundDenialRead;
import com.github.oinsio.gnomish.app.port.check.BoundCheck;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.StackTraces;
import com.github.oinsio.gnomish.domain.engine.port.RunEndingRefusal;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.FailureClass;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.executorcontract.Role;
import com.github.oinsio.gnomish.executorcontract.Status;
import com.github.oinsio.gnomish.executorcontract.Usage;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The end of one try of a request over a bound environment, and the one owner of it (design D20 of
 * fix-egress-denial-channel, amending D14): {@link #run} hands the bound executor to the try's work,
 * then reads the try's egress denials through the bound check's {@code TryDenials} role, then runs the
 * bound check's release, whatever the work answered or threw. The read is best-effort ({@link
 * RoundDenialRead#ofCheckTry}, NFR-R1): a read that throws is no denial and one {@code GF218} line
 * naming the executor and the role, and the try's answer stands.
 *
 * <p>Once the environment is bound, no {@code RuntimeException} but a {@link RunEndingRefusal} leaves
 * {@link #run} (design D21): a throw of the work, or of the release, becomes the try's answer — a
 * contract result {@code failed} / {@code infrastructure} with the reason {@code no-result}, the
 * factory's words as its reason and the rendered trace as its details — and one {@code GF219} ERROR
 * line names the role and the executor, with the throwable. The reason is never {@code environment},
 * so {@code InfrastructureRetry} does not issue the request again; the caller reads the try's denials
 * from {@link #denials} on the line it reaches with the answer. When the work answered and the release
 * then threw, the release's failure is the answer, and the work's usage and reported denials stay on
 * it: the box of that answer was not released as the run expects, which the operator must see. When
 * both threw, the work's throw is the answer, the release's suppressed on it.
 *
 * <p>A {@link RunEndingRefusal}, and an {@code Error}, pass unchanged (D3 of add-subscription-limit-gate:
 * the refusal is the run's, and the request stays unrecorded): the try is still read and released,
 * a release that throws is suppressed on what passes, and when the read returned denials one {@code
 * GF220} WARN line names the role, the executor and their number, never a destination (NFR-S4), since
 * no record will carry them. A throw before the environment is bound — the caller's {@code bind} —
 * never reaches this class and propagates as before.
 *
 * <p>Converting a throw does not touch the thread's interrupt status: {@link Work#on} declares no
 * {@code InterruptedException}, so a work that was interrupted and threw an unchecked wrapper keeps
 * whatever flag it left set, and the run's next wait or check sees it.
 *
 * <p>One instance serves one request: the check round's {@code verdict} request and the arbiter
 * consult's {@code decision} request each build one and run every try of the request through it, so
 * {@link #denials} holds the denials of every try, oldest try first (a retry binds a new environment,
 * so a new guard start). Its two callers are {@code CheckRound} and {@code ConsultRound}; neither
 * spells the read or the release itself, so a caller has no way to release a bound environment that
 * skips the read ({@code GuardLogReadOwnerSpec} asserts the release is run in this file alone).
 *
 * <p>Nothing is held across the work, the read or the release: the instance is used by the one
 * thread that issues the request's tries one after the other, and it takes no lock.
 *
 * <p>Implements FR14, FR21, FR23, NFR-R1 of fix-egress-denial-channel.
 */
final class BoundTry {

    private static final Logger log = LoggerFactory.getLogger(BoundTry.class);

    private final String executor;
    private final Role role;
    private final List<Denial> denials = new ArrayList<>();

    /**
     * @param executor the registry name of the request's executor, which the try's lines name; never
     *     null
     * @param role the role of the request, which the try's lines name; never null
     */
    BoundTry(String executor, Role role) {
        this.executor = executor;
        this.role = role;
    }

    /**
     * Runs one try: {@code work} over {@code bound}, then the read of the try's denials into {@link
     * #denials}, then {@code bound}'s release, whatever the work answered or threw.
     *
     * @param bound the executor bound for this try, with its release and its read; never null
     * @param work what the try sends the bound executor; never null
     * @return what the work answered, or the try's infrastructure failure when the work or the release
     *     threw
     * @throws RunEndingRefusal the work's refusal that ends the run, unchanged
     */
    ExecutorResult run(BoundCheck bound, Work work) {
        int before = denials.size();
        ExecutorResult answer;
        try {
            answer = work.on(bound);
        } catch (RunEndingRefusal | Error passing) {
            endUnder(bound, passing);
            if (denials.size() > before) {
                // throwable-not-subject: the throw passes to the run, whose classifier reports it;
                //     this line reports only the denials no record will carry.
                log.warn(
                        OperatorEvent.BOUND_TRY_DENIALS_UNRECORDED.head()
                                + "a try ended in a throw that passes to the run; its egress denials are not"
                                + " recorded: role="
                                + role.wire()
                                + " executor={} denials={}",
                        executor,
                        denials.size() - before);
            }
            throw passing;
        } catch (RuntimeException thrown) {
            endUnder(bound, thrown);
            return threw(thrown, "the request threw after its environment was bound", Usage.absent(), List.of());
        }
        try {
            end(bound);
        } catch (RuntimeException thrown) {
            return threw(thrown, "the release of the request's environment threw", answer.usage(), answer.denials());
        }
        return answer;
    }

    /** Ends the try under a throw of its work: a release that throws is suppressed on that throw. */
    private void endUnder(BoundCheck bound, Throwable primary) {
        try {
            end(bound);
        } catch (RuntimeException released) {
            primary.addSuppressed(released);
        }
    }

    private void end(BoundCheck bound) {
        try {
            // Read while the environment is still held: the release disposes it.
            denials.addAll(RoundDenialRead.ofCheckTry(bound.denials(), executor, role));
        } finally {
            // An environment lives for this one try: a retry binds a new one.
            bound.release().run();
        }
    }

    /** The try's answer to a throw: the one line, then the factory's infrastructure failure. */
    private ExecutorResult threw(
            RuntimeException thrown,
            String why,
            Usage usage,
            List<com.github.oinsio.gnomish.executorcontract.Denial> reported) {
        log.error(
                OperatorEvent.BOUND_TRY_THREW.head()
                        + "a try threw; answering it as an infrastructure failure: role="
                        + role.wire()
                        + " executor={}",
                executor,
                thrown);
        return new ExecutorResult(
                Status.FAILED,
                FailureClass.INFRASTRUCTURE,
                null,
                UntrustedText.factory(why),
                null,
                usage,
                reported,
                null,
                null,
                // The trace quotes whatever the failing machinery captured: carried, never raw (D4 of
                // type-untrusted-text).
                StackTraces.render(thrown),
                InfrastructureReason.NO_RESULT,
                null);
    }

    /**
     * The denials of every try run so far, oldest try first.
     *
     * @return a copy; never null
     */
    List<Denial> denials() {
        return List.copyOf(denials);
    }

    /** What one try sends the executor bound for it. */
    @FunctionalInterface
    interface Work {

        /**
         * Sends the try's request to the executor bound for it.
         *
         * @param bound the try's bound executor; never null
         * @return the executor's answer
         */
        ExecutorResult on(BoundCheck bound);
    }
}
