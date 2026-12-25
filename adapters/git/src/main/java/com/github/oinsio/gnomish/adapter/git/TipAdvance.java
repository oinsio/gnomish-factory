package com.github.oinsio.gnomish.adapter.git;

/**
 * The move of the task branch a best-effort push follows, as two commit ids ({@link BestEffortPush}).
 * The ancestry is asked about the commit the caller decided to push for, never about whatever {@code
 * HEAD} resolves to by then (design D11 of fix-torn-pair-read).
 *
 * <p>Implements NFR-S1 of add-git-workflow; FR12 of fix-torn-pair-read.
 *
 * @param from the tip the push must descend from
 * @param to the tip the caller read, or the commit it landed on the branch
 */
record TipAdvance(String from, String to) {}
