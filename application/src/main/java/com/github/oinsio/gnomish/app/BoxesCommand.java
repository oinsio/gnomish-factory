package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.app.port.run.BoxInventory;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport;
import com.github.oinsio.gnomish.app.port.run.BoxScopeAmbiguousException;
import com.github.oinsio.gnomish.app.port.run.InventoriedBox;
import com.github.oinsio.gnomish.boxes.json.BoxInventoryJsonMapper;
import com.github.oinsio.gnomish.boxes.json.BoxRemovalJsonMapper;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

/**
 * {@code gnomish boxes} and {@code gnomish boxes rm} (design D21 of model-task-run-aggregate): the
 * operator's view of every box the factory left on the Docker host, of every project, and the
 * removal of whole boxes of one scope. It works in no project, reads the runtime only through the
 * {@link BoxInventory}, and touches no task branch and no tracker.
 *
 * <p>The listing and the report go out on the console owner's human path, one row per box; with
 * {@code --json} each is one versioned document on its machine path. Exit codes: 0 for a listing, a
 * dry run, a removal that left nothing and a scope that matched nothing; 2 for a usage error, a task
 * key of two projects given with no project included ({@link BoxScopeAmbiguousException}, whose
 * message names both projects); 8 for a runtime that cannot be reached
 * ({@code ContainerRuntimeUnavailableException}, an operator precondition); 4 when a removal left an
 * object ({@link BoxesLeftException}, after the report named the box and the objects left).
 *
 * <p>Implements FR18, FR19, FR21, FR22, UX5 of model-task-run-aggregate.
 */
@Component
final class BoxesCommand {

    private final BoxesArgumentsParser parser = new BoxesArgumentsParser();
    private final BoxesTextRenderer text = new BoxesTextRenderer();
    private final BoxInventoryJsonMapper inventoryJson = new BoxInventoryJsonMapper();
    private final BoxRemovalJsonMapper removalJson = new BoxRemovalJsonMapper();
    private final BoxInventory inventory;
    private final ConsoleIO console;

    /**
     * @param inventory the boxes of the host, and their removal; never null
     * @param console the console owner every byte this command writes goes through; never null
     */
    BoxesCommand(BoxInventory inventory, ConsoleIO console) {
        this.inventory = inventory;
        this.console = console;
    }

    /**
     * @param args the raw application arguments, including the leading {@code boxes} token
     * @throws UsageException for a malformed command line, or a task key of two projects with no project
     * @throws BoxesLeftException when a removal left an object, after the report was printed
     */
    void run(ApplicationArguments args) {
        BoxesArguments arguments = parser.parse(args);
        if (!arguments.remove()) {
            List<InventoriedBox> boxes = inventory.list(arguments.selection());
            if (arguments.json()) {
                console.printMachine(inventoryJson.serialize(boxes) + ConsoleIO.LINE_END);
            } else {
                console.print(text.inventory(boxes) + ConsoleIO.LINE_END);
            }
            return;
        }
        BoxRemovalReport report;
        try {
            report = arguments.dryRun()
                    ? inventory.preview(arguments.selection())
                    : inventory.remove(arguments.selection());
        } catch (BoxScopeAmbiguousException e) {
            throw new UsageException(String.valueOf(e.getMessage()));
        }
        if (arguments.json()) {
            console.printMachine(removalJson.serialize(report, arguments.dryRun()) + ConsoleIO.LINE_END);
        } else {
            console.print(text.report(report, arguments.dryRun()) + ConsoleIO.LINE_END);
        }
        if (report.anyLeft()) {
            throw new BoxesLeftException(report.entries().stream()
                    .filter(e -> e.result() == BoxRemovalReport.Result.LEFT)
                    .count());
        }
    }
}
