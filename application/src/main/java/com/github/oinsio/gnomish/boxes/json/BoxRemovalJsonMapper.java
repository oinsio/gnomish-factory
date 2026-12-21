package com.github.oinsio.gnomish.boxes.json;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport;

/**
 * Serializes the report of an operator's removal, or of its dry run, as the {@code box-removal}
 * contract, version 1 (design D21 of model-task-run-aggregate): the document {@code gnomish boxes rm
 * --json} prints, pinned by {@code box-removal-v1.reference.json}. Each entry holds the box as the
 * inventory shows it, the result's word and the objects left.
 *
 * <p>Implements FR19, FR21, FR22 of model-task-run-aggregate.
 */
public final class BoxRemovalJsonMapper {

    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * The document of the contract, version 1.
     *
     * @param report what the removal or its dry run did to each box in scope
     * @param dryRun whether the call was a dry run
     * @return the pretty-printed document
     */
    public String serialize(BoxRemovalReport report, boolean dryRun) {
        return BoxInventoryJsonMapper.write(
                mapper,
                new BoxRemovalDto(
                        BoxInventoryJsonMapper.VERSION,
                        dryRun,
                        report.entries().stream()
                                .map(e -> new BoxRemovalEntryDto(
                                        BoxInventoryJsonMapper.box(e.box()), BoxWords.word(e.result()), e.left()))
                                .toList()));
    }
}
