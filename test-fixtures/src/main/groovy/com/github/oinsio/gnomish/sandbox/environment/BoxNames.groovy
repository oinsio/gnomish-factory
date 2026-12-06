package com.github.oinsio.gnomish.sandbox.environment

/**
 * The box names a spec builds or expects (design D12 of harden-verification-integrity): {@link
 * #name} is the name the {@code n}-th box of a task and role created over fixture equipment gets
 * from {@link SequentialBoxSuffixes}; {@link #cell} is the unnamed cell an environment built
 * directly by a spec takes; {@link #minted} is a cell already holding the first name, for a spec of
 * a collaborator of a materialized box (the guard, the self-check, the exec launches).
 */
final class BoxNames {

    private BoxNames() {
    }

    static BoxName name(String taskKey, ObjectRole role = ObjectRole.MAIN_BOX, int n = 1) {
        new BoxName(taskKey, role, 's' + n)
    }

    static BoxNameCell cell(String taskKey, ObjectRole role = ObjectRole.MAIN_BOX) {
        new BoxNameCell(taskKey, role)
    }

    static BoxNameCell minted(String taskKey, ObjectRole role = ObjectRole.MAIN_BOX) {
        def cell = new BoxNameCell(taskKey, role)
        cell.mint(new SequentialBoxSuffixes())
        cell
    }
}
