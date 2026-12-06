package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.lease.LiveTenures
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch

/**
 * One pass's reads in {@code TenureOrderSpec}, in the order design D15 of
 * harden-verification-integrity gives the sweep: the objects it listed with their labels first, the
 * live tenures of the book after.
 */
final class TenurePass {

    final Map<String, Map<String, String>> listed
    final LiveTenures tenures

    TenurePass(Map<String, Map<String, String>> listed, LiveTenures tenures) {
        this.listed = listed
        this.tenures = tenures
    }

    /** The listed objects no live tenure of this instance holds, judged by base task key and epoch label. */
    Set<String> unheld() {
        listed.findAll { name, labels ->
            !tenures.holds(ScriptedDockerObjects.taskKeyOf(labels), new ClaimEpoch(labels[FactoryDockerLabels.EPOCH_LABEL] as long))
        }.keySet()
    }
}
