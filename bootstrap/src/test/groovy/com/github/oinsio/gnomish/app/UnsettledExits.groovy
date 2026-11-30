package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.sandbox.environment.DockerResult

/**
 * The exits of {@code UnsettledRunExitSpec}: every way the review of task 3.1 found a claimed run
 * leaving with its box released by nothing (design D15 as amended 2026-11-30 of
 * harden-verification-integrity, task 3.1a). Each row names the exit, arms its fault in an {@link
 * UnsettledExitWorld}, and recognizes the result the run left with, so a row whose fault stopped
 * reaching its exit fails rather than passing over another one.
 */
final class UnsettledExits {

    private UnsettledExits() {}

    /** {@code [exit, arm, left]} per row. */
    static final List<List<Object>> ROWS = [
        [
            'an exception out of the engine',
            { UnsettledExitWorld w ->
                w.supportFault = {
                    new UnsettledExitFaults.EngineThrows(it)
                }
            },
            { aborted(it, 'the engine broke') }
        ],
        [
            'an exception out of the branch adoption after the first box',
            { UnsettledExitWorld w ->
                w.gitFault = { g ->
                    g.withBranches(new UnsettledExitFaults.AdoptionThrowsAfterBox(g.branches(), {
                        boxCreated(w)
                    }))
                }
            },
            { aborted(it, 'the branch is not in this clone') }
        ],
        [
            'a failed recordAborted',
            { UnsettledExitWorld w ->
                w.supportFault = {
                    new UnsettledExitFaults.RecordAbortedThrows(it)
                }
            },
            { aborted(it, 'the aborted outcome could not be recorded') }
        ],
        [
            'an exception out of a check\'s binding',
            { UnsettledExitWorld w ->
                w.supportFault = {
                    new UnsettledExitFaults.CheckBindingThrows(it)
                }
            },
            { it instanceof TakeResult.AwaitingHuman }
        ],
        [
            'a revocation',
            { UnsettledExitWorld w ->
                // D16 of harden-verification-integrity: the loss is recorded under the tenure the
                // run holds, so it is written once the claim is issued, when the run's box is built.
                w.supportFault = {
                    def ref = UnsettledExitWorld.REF
                    w.lossFlag.claimLost(ref, w.git.epochs().epochFor(ref.id()).get(), 'the claim was lost')
                    new UnsettledExitFaults.PersistLands(it)
                }
            },
            { it instanceof TakeResult.Revoked }
        ],
        [
            'a keep whose Docker listing failed',
            { UnsettledExitWorld w ->
                def scripted = w.docker.onRun
                w.docker.onRun = { List<String> args ->
                    args.take(2) == ['ps', '-a'] ? DockerResult.of(1, '', 'daemon gone') : scripted(args)
                }
            },
            {
                it instanceof TakeResult.Aborted && !it.cause().contains('uncaught exception')
            }
        ],
    ]

    /**
     * The resume's exits through its law binding, {@code [exit, refused, left]} per row: a resume asks
     * for no box (design D11 of harden-verification-integrity, task 4.1) — it settles the kept box of
     * the run before it and leaves the next box to the round that opens — so these leave no box of
     * their own, which {@code UnsettledRunExitSpec} pins apart from {@link #ROWS}.
     */
    static final List<List<Object>> RESUME_ROWS = [
        [
            'a park of the resume\'s law binding',
            true,
            { it instanceof TakeResult.AwaitingHuman }
        ],
        [
            'a release of the resume\'s law binding',
            false,
            { it instanceof TakeResult.InfrastructureUnavailable }
        ],
    ]

    /**
     * A first take that leaves its branch at its stage with no outcome (its {@code recordAborted}
     * fails), then the resume's law binding parks ({@code refused}) or releases.
     */
    static void resumeOver(UnsettledExitWorld w, boolean refused) {
        w.prior = {
            w.supportFault = {
                new UnsettledExitFaults.RecordAbortedThrows(it)
            }
        }
        w.gitFault = { g ->
            g.withBaseRefs(new UnsettledExitFaults.LawUnresolved(g.baseRefs(), refused))
        }
    }

    private static boolean aborted(Object result, String cause) {
        result instanceof TakeResult.Aborted && result.cause().contains(cause)
    }

    private static boolean boxCreated(UnsettledExitWorld w) {
        w.docker.runs.any { it.take(2) == ['run', '-d'] }
    }
}
