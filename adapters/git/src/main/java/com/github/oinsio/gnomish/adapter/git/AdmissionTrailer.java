package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.domain.branch.TipRelation;

/**
 * The trailer of the operator's admission commit (design D27 of harden-verification-integrity): it
 * names the registered commit the foreign range stood on and the tip it ended at, so the branch's
 * history says which commits a human vouched for. Like the claim-epoch trailer it is provenance for
 * a reader, never an input: nothing classifies a branch by it, since a commit's text is something
 * the gnome can write.
 *
 * <p>Implements FR22 of harden-verification-integrity.
 */
final class AdmissionTrailer {

    /** The trailer key, namespaced as the factory's other trailers are. */
    static final String KEY = "Gnomish-Admitted-Range";

    private AdmissionTrailer() {}

    /**
     * Appends the trailer to {@code message}, inside the message's trailer block when it already has
     * one (the claim epoch's), so git reads both as trailers.
     *
     * @param message the service message, stamped or not
     * @param reading the pair the admission closes; its tip stands above its register
     * @return the message with the trailer {@code Gnomish-Admitted-Range: <register>..<tip>}
     * @throws IllegalStateException if the reading has no range above its register
     */
    static String append(String message, RegisterReading reading) {
        if (!(reading.relation() instanceof TipRelation.AboveRegister(String register, String tip))) {
            throw new IllegalStateException("an admission closes a range above the register: "
                    + JudgedRange.describe(reading).forLog());
        }
        String trailer = KEY + ": " + register + ".." + tip;
        return message + (message.contains("\n\n") ? "\n" : "\n\n") + trailer;
    }
}
