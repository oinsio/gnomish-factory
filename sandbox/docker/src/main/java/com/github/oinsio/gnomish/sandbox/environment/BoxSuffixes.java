package com.github.oinsio.gnomish.sandbox.environment;

/**
 * Where the suffix of a {@link BoxName} comes from (design D12 of harden-verification-integrity):
 * one call per box creation, so two boxes created for one task, role and commit never share an
 * object name. The production source is {@link RandomBoxSuffixes}; a spec hands a deterministic
 * one, so the names it asserts are known before the box exists.
 *
 * <p>Implements FR9 of harden-verification-integrity.
 */
interface BoxSuffixes {

    /**
     * A fresh suffix for one box creation.
     *
     * @return lower-case letters and digits, one to sixteen of them; never null
     */
    String next();
}
