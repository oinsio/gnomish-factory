package com.github.oinsio.gnomish.boxes.json;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.oinsio.gnomish.app.port.run.InventoriedBox;
import java.time.Duration;
import java.util.List;

/**
 * Serializes the box inventory as the {@code box-inventory} contract, version 1 (design D21 of
 * model-task-run-aggregate): the document {@code gnomish boxes --json} prints, pinned by {@code
 * box-inventory-v1.reference.json}. A missing value is a JSON {@code null}, never an omitted field.
 * {@link #box} is the one mapping of a box, which the removal report's mapper uses too.
 *
 * <p>Implements FR18, FR22 of model-task-run-aggregate.
 */
public final class BoxInventoryJsonMapper {

    /** The version every document of this contract carries. */
    static final int VERSION = 1;

    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * The document of the contract, version 1.
     *
     * @param boxes the boxes the listing selected, in the order the runtime listed them
     * @return the pretty-printed document
     */
    public String serialize(List<InventoriedBox> boxes) {
        return write(
                mapper,
                new BoxInventoryDto(
                        VERSION, boxes.stream().map(BoxInventoryJsonMapper::box).toList()));
    }

    /** One box, with the fields the listing shows. */
    static BoxDto box(InventoriedBox box) {
        Duration age = box.age();
        return new BoxDto(
                box.projectId(),
                box.taskKey(),
                box.mode(),
                box.role(),
                box.recognized(),
                BoxWords.word(box.condition()),
                box.objects(),
                age == null ? null : age.toSeconds());
    }

    /** Pretty-prints {@code document}, a tree of plain records with no cycle. */
    static String write(ObjectMapper mapper, Object document) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(document);
        } catch (JsonProcessingException e) {
            // Plain records of strings, numbers and lists: unreachable in practice.
            throw new IllegalStateException("failed to serialize a box document", e);
        }
    }
}
