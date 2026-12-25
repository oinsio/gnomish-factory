package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern

/**
 * Which sources spell a thing the build restricts, for the specs that compare those files with a list
 * ({@code PairReadBoundarySpec}, {@code RefReadBoundarySpec}). Comments are stripped, and literals joined
 * by a plus are read as one, so a word cut in two is still found.
 */
final class SourceSpelling {

    /** The end of one literal, a plus, and the start of the next one. */
    private static final Pattern JOINT = ~/["']\s*\+\s*["']/

    private SourceSpelling() {}

    /** The paths, relative to the repository root, of the files whose code spells it. */
    static Set<String> spellers(List<File> sources, Pattern spelling) {
        sources.findAll { spells(it.text, spelling) }
        .collect { RepoSourceTree.relative(it) }
        .toSet()
    }

    /** Whether the code of {@code source}, a whole file or a piece of one, spells it. */
    static boolean spells(String source, Pattern spelling) {
        (RepoSourceTree.stripComments(source).replaceAll(JOINT, '') =~ spelling).find()
    }
}
