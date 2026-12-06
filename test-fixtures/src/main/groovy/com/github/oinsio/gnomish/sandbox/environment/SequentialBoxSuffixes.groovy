package com.github.oinsio.gnomish.sandbox.environment

/**
 * The deterministic {@link BoxSuffixes} of the box fixtures (design D12 of
 * harden-verification-integrity): {@code s1}, {@code s2}, … — one per box created over the same
 * equipment — so a spec knows the names of the boxes it creates before they exist ({@link
 * BoxNames}), and a second creation of one task and role still gets a name of its own.
 */
final class SequentialBoxSuffixes implements BoxSuffixes {

    private int minted

    @Override
    synchronized String next() {
        's' + (++minted)
    }
}
