/**
 * The protected paths of a law (FR2, FR3, FR4 of harden-verification-integrity; design D8,
 * {@code ProtectedPathMatcher} row as amended 2026-12-04): the factory's one glob grammar
 * ({@link com.github.oinsio.gnomish.domain.verification.ProtectedGlob}), the one matcher built
 * from its values ({@link com.github.oinsio.gnomish.domain.verification.ProtectedPathMatcher}),
 * and the protected changes it finds. JDK-only: no {@code java.nio.file} matcher, since the
 * grammar is the factory's and not the default file system's.
 *
 * <p>Null-marked (JSpecify): every type usage in this package is non-null by default; nullable ones
 * must carry an explicit {@code @Nullable}.
 */
@NullMarked
package com.github.oinsio.gnomish.domain.verification;

import org.jspecify.annotations.NullMarked;
