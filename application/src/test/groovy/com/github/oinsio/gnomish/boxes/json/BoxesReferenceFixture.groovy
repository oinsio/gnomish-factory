package com.github.oinsio.gnomish.boxes.json

import com.github.oinsio.gnomish.app.port.run.BoxCondition
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Entry
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result
import com.github.oinsio.gnomish.app.port.run.InventoriedBox
import java.time.Duration

/**
 * The deterministic samples the two box contracts' reference files are written from (design D21 of
 * model-task-run-aggregate): a stopped round box, a running judge box, a remnant and an object no
 * box holds.
 */
final class BoxesReferenceFixture {

    private BoxesReferenceFixture() {}

    static InventoriedBox stopped() {
        new InventoriedBox('a1b2c3d4e5f6a7b8', 'gh-7', 'tracked', 'main', BoxCondition.STOPPED, [
            'gnomish-box-gh-7-k3m9',
            'gnomish-guard-gh-7-k3m9',
            'gnomish-vol-gh-7-k3m9',
            'gnomish-net-gh-7-k3m9'
        ], Duration.ofDays(3).plusHours(4))
    }

    static InventoriedBox running() {
        new InventoriedBox('a1b2c3d4e5f6a7b8', 'gh-8', 'manual', 'judge', BoxCondition.RUNNING, [
            'gnomish-box-gh-8-j-p2q7',
            'gnomish-guard-gh-8-j-p2q7'
        ], Duration.ofMinutes(95))
    }

    static InventoriedBox remnant() {
        new InventoriedBox('f0e1d2c3b4a59687', 'gh-9', 'tracked', 'main', BoxCondition.REMNANT, ['gnomish-vol-gh-9-z8x1'], Duration.ofDays(12))
    }

    static InventoriedBox unrecognized() {
        new InventoriedBox(null, null, null, InventoriedBox.UNRECOGNIZED, BoxCondition.REMNANT, ['stray-volume'], null)
    }

    /** The listing of every box of the host. */
    static List<InventoriedBox> inventory() {
        [
            stopped(),
            running(),
            remnant(),
            unrecognized()
        ]
    }

    /** A removal that removed one box, skipped a running one and left the volume of a third. */
    static BoxRemovalReport removal() {
        new BoxRemovalReport([
            Entry.of(stopped(), Result.REMOVED),
            Entry.of(running(), Result.SKIPPED_RUNNING),
            new Entry(remnant(), Result.LEFT, ['gnomish-vol-gh-9-z8x1'])
        ])
    }

    /** The dry run of the same removal. */
    static BoxRemovalReport dryRun() {
        new BoxRemovalReport([
            Entry.of(stopped(), Result.WOULD_REMOVE),
            Entry.of(running(), Result.SKIPPED_RUNNING),
            Entry.of(remnant(), Result.WOULD_REMOVE)
        ])
    }
}
