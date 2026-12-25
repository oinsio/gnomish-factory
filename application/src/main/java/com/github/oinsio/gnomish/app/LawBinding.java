package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.gitobjects.ObjectId;
import java.nio.file.Path;

/**
 * Which tree one invocation's pipeline law is bound to (design D12 of add-base-ref-resolution):
 * the working tree of a repository, or the git objects of one commit — the <em>law commit</em>.
 * A run assembles from exactly one binding, chosen by fact rather than by mode: any path that
 * resolved a ref binds {@link AtRevision} (take, serve, container, manual {@code run --base}), a
 * manual resume whose pin names a branch or a tag binds {@link AtRef}, while the git-less in-place
 * mode and manual {@code run} without {@code --base} bind {@link WorkingTree}, where an uncommitted
 * edit is meant to be law.
 *
 * <p><b>The one owner of the law-root rule.</b> The law root is the {@code .gnomish} directory —
 * of the working tree, or of the law commit's own tree — which is also the root the loader
 * validates file references against, so a reference that validates at load reads at run in every
 * medium. That rule is spelled here and nowhere else: no call site resolves {@code .gnomish}, and
 * a binding hands its realization a root that is already right for its medium.
 *
 * <p><b>The one owner of "law belongs to this repository".</b> A binding knows the repository it
 * reads from: the git objects a revision peels in, the working tree a {@code .gnomish/} directory
 * sits under, and the repository the external-check pin guard reads its repository-relative pin
 * paths from. Carrying the root inside the binding — rather than beside it as a second {@code
 * Path} — is what makes the binding a value with an invariant instead of a bag: a law commit and
 * a pin path can no longer be read from two different repositories by a transposed argument. In
 * the in-place mode the "repository" root may not be a repository at all; the pin guard then
 * degrades fail-closed, which is the binding's caller's documented contract, not a defect here.
 *
 * <p><b>A revision or a ref, not yet a commit.</b> A binding is a value the use-case layer states;
 * peeling either to its commit needs git, which lives an adapter down. It is therefore resolved
 * exactly once, where the law source is opened, and the same commit is handed to the law reader and
 * to the pin guard — so law and pin come from one SHA by construction, which the pre-D12 {@code
 * "HEAD"} pin could not promise.
 *
 * <p>Implements FR11, FR12, M5 of add-base-ref-resolution; FR12 of fix-torn-pair-read.
 */
public sealed interface LawBinding {

    /** The law root's directory name, in a working tree and in a git tree alike. */
    String LAW_ROOT = ".gnomish";

    /**
     * The repository this binding's law belongs to: the root the working tree or the bare objects
     * are opened under, and the root the external-check pin guard's pin paths are relative to.
     *
     * @return the repository root; never null
     */
    Path repositoryRoot();

    /**
     * Binds law to the working tree under {@code repositoryRoot} — the in-place mode's {@code
     * --dir} workspace, or the factory clone in a manual {@code run} without {@code --base}.
     *
     * @param repositoryRoot the project root whose {@code .gnomish/} directory holds the law
     * @return the working-tree binding; never null
     */
    static LawBinding workingTree(Path repositoryRoot) {
        return new WorkingTree(repositoryRoot);
    }

    /**
     * Binds law to the {@code .gnomish/} tree of whatever commit {@code revision} peels to in the
     * repository at {@code repositoryRoot}, read straight out of git objects with no checkout: the
     * factory clone's working tree, index and {@code HEAD} then play no part in the law.
     *
     * @param repositoryRoot the factory clone the revision is resolved in
     * @param revision a commit id, or a revision as an operator wrote it, which git searches for in
     *     several namespaces; a ref the factory names itself is bound by {@link #atRef}
     * @return the git-objects binding; never null
     */
    static LawBinding atRevision(Path repositoryRoot, String revision) {
        return new AtRevision(repositoryRoot, revision);
    }

    /**
     * Binds law to the {@code .gnomish/} tree of the commit the ref {@code refName} peels to, read
     * from exactly that ref: a tag called {@code refs/heads/x} never answers for a missing {@code
     * refs/heads/x}, as it would for a revision of the same text (design D11 of
     * fix-torn-pair-read).
     *
     * @param repositoryRoot the factory clone the ref is read in
     * @param refName the full ref name, such as {@code refs/heads/main}
     * @return the git-objects binding; never null
     * @throws IllegalArgumentException if {@code refName} does not start with {@code refs/}
     */
    static LawBinding atRef(Path repositoryRoot, String refName) {
        return new AtRef(repositoryRoot, refName);
    }

    /**
     * Binds law to {@code commit} itself — the shape a binding takes once its revision has been
     * peeled, so opening the law again is a lookup and never a second resolution.
     *
     * @param repositoryRoot the repository whose objects hold {@code commit}
     * @param commit the already-peeled law commit
     * @return the git-objects binding at that commit; never null
     */
    static LawBinding atCommit(Path repositoryRoot, ObjectId commit) {
        return new AtCommit(repositoryRoot, commit);
    }

    /**
     * Law from a working tree.
     *
     * @param repositoryRoot the project root the {@link #lawRoot} sits under
     */
    record WorkingTree(Path repositoryRoot) implements LawBinding {

        /**
         * The {@code .gnomish/} directory of the working tree — resolved here, by the one owner of
         * the rule, so no realization or call site spells it.
         *
         * @return the law root directory; never null
         */
        public Path lawRoot() {
            return repositoryRoot.resolve(LAW_ROOT);
        }
    }

    /**
     * Law from git objects at one revision.
     *
     * @param repositoryRoot the repository the revision is resolved in
     * @param revision the revision the law commit is read from
     */
    record AtRevision(Path repositoryRoot, String revision) implements LawBinding {}

    /**
     * Law from git objects at one ref, read by its full name.
     *
     * @param repositoryRoot the repository the ref is read in
     * @param refName the full name of the ref the law commit is read from; a name outside {@code
     *     refs/} is refused, because git would search for it
     */
    record AtRef(Path repositoryRoot, String refName) implements LawBinding {

        private static final String NAMESPACE = "refs/";

        public AtRef {
            if (!refName.startsWith(NAMESPACE)) {
                throw new IllegalArgumentException("not a full ref name: " + refName);
            }
        }
    }

    /**
     * Law from git objects at an already-peeled commit.
     *
     * @param repositoryRoot the repository the commit's objects live in
     * @param commit the law commit
     */
    record AtCommit(Path repositoryRoot, ObjectId commit) implements LawBinding {}
}
