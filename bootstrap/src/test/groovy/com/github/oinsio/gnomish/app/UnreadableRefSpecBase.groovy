package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.ServeProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.serve.DaemonConditions
import com.github.oinsio.gnomish.app.serve.DirtyNotifier
import com.github.oinsio.gnomish.app.serve.PreconditionRecheck
import com.github.oinsio.gnomish.app.serve.RemoteOutageGates
import com.github.oinsio.gnomish.app.serve.RemoteOutageLedgerSink
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment

/**
 * A claimed take over a real clone whose own ref cannot be read, for the specs of FR12 and FR14 of
 * fix-torn-pair-read (design D11): the real claim choke point and the git a serve slot is handed, so a
 * spec sees the abort the tracker records and the daemon's remote condition beside it.
 */
abstract class UnreadableRefSpecBase extends TakeResumeSpecBase {

    protected DaemonConditions conditions

    def setup() {
        conditions = RemoteOutageGates.forServe(BaseRefGit.UNWIRED, cloneDir,
                new ServeProperties(0, null, null, null, null, null, null, null, null, null), new VirtualClock(),
                DirtyNotifier.NOOP, RemoteOutageLedgerSink.NONE, { kind ->
                    Optional.empty()
                } as PreconditionRecheck)
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
    }

    /** Built before a spec damages the whole ref store: the wiring asks git for the default branch. */
    protected TakeClaimAndWork serveSlot() {
        def assembly = newAssembly(FakeAgentSupport.propertiesFor('plain-round'), VirtualTimeEquipment.create())
        def wiring = slotWiring(assembly, RemoteOutageGates.signaling(taskGit, conditions))
        new TakeClaimAndWorkFactory(wiring).forSlot()
    }
}
