package dev.vertcode.hyperion.pack.armor;

import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IconFitTest {

    private static final float SLOT = 16f;
    private static final float CLOSE = 0.01f;

    @Test
    void fitsAChestplateWithItsArmsInsideTheSlot() {
        // A body and two arms reaching far out to the sides, like a chestplate's icon.
        JsonArray elements = elements(
                box(4, 0, 6, 12, 12, 10),
                box(-12, 2, 6, 4, 12, 10),
                box(12, 2, 6, 28, 12, 10));
        JsonObject gui = IconFit.displays(elements, IconFit.DEFAULT_MARGIN).getAsJsonObject("gui");

        float[] box = screenBox(elements, gui);
        assertTrue(box[2] - box[0] <= SLOT * IconFit.DEFAULT_MARGIN + CLOSE, "too wide: " + (box[2] - box[0]));
        assertTrue(box[3] - box[1] <= SLOT * IconFit.DEFAULT_MARGIN + CLOSE, "too tall: " + (box[3] - box[1]));
        assertTrue(scale(gui) < IconFit.GUI.most());
    }

    @Test
    void centersAModelThatSitsToOneSide() {
        JsonArray elements = elements(box(10, 10, 10, 16, 30, 16));
        JsonObject display = IconFit.displays(elements, IconFit.DEFAULT_MARGIN);

        for (String view : List.of("gui", "fixed")) {
            float[] box = screenBox(elements, display.getAsJsonObject(view));
            assertEquals(0f, (box[0] + box[2]) / 2f, CLOSE, view + " is off center sideways");
            assertEquals(0f, (box[1] + box[3]) / 2f, CLOSE, view + " is off center up and down");
        }
    }

    @Test
    void neverDrawsASmallModelBiggerThanABlock() {
        JsonArray elements = elements(box(6, 6, 6, 10, 10, 10));
        JsonObject display = IconFit.displays(elements, 1f);

        assertEquals(IconFit.GUI.most(), scale(display.getAsJsonObject("gui")), CLOSE);
        assertEquals(IconFit.FIXED.most(), scale(display.getAsJsonObject("fixed")), CLOSE);
        assertEquals(IconFit.GROUND.most(), scale(display.getAsJsonObject("ground")), CLOSE);
    }

    @Test
    void fillsLessOfTheSlotWithASmallerMargin() {
        JsonArray elements = elements(box(-8, -8, -8, 24, 24, 24));
        float wide = scale(IconFit.displays(elements, 1f).getAsJsonObject("gui"));
        float narrow = scale(IconFit.displays(elements, 0.5f).getAsJsonObject("gui"));

        assertEquals(wide / 2f, narrow, CLOSE);
    }

    @Test
    void countsAnElementsOwnRotation() {
        JsonObject element = box(0, 0, 7, 16, 16, 9);
        JsonObject rotation = new JsonObject();
        rotation.addProperty("angle", 45f);
        rotation.addProperty("axis", "z");
        rotation.add("origin", JsonParser.parseString("[8, 8, 8]"));
        element.add("rotation", rotation);
        List<Vector3f> corners = IconFit.corners(elements(element));

        float highest = corners.stream().map(Vector3f::y).max(Float::compare).orElseThrow();
        assertEquals(8f + 8f * (float) Math.sqrt(2), highest, CLOSE);
    }

    /**
     * Draw elements the way the client does a display transform, and return the box they cover
     * on screen, in pixels from the slot's middle.
     *
     * @param elements the elements
     * @param transform the display transform
     * @return min x, min y, max x, max y
     */
    static float[] screenBox(final JsonArray elements, final JsonObject transform) {
        JsonArray rotation = transform.getAsJsonArray("rotation");
        JsonArray translation = transform.getAsJsonArray("translation");
        Quaternionf turn = new Quaternionf().rotationXYZ(
                (float) Math.toRadians(rotation.get(0).getAsFloat()),
                (float) Math.toRadians(rotation.get(1).getAsFloat()),
                (float) Math.toRadians(rotation.get(2).getAsFloat()));
        float scale = scale(transform);
        float[] box = {Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (Vector3f corner : IconFit.corners(elements)) {
            Vector3f seen = turn.transform(corner.sub(8f, 8f, 8f).mul(scale)).add(
                    translation.get(0).getAsFloat(), translation.get(1).getAsFloat(), translation.get(2).getAsFloat());
            box[0] = Math.min(box[0], seen.x());
            box[1] = Math.min(box[1], seen.y());
            box[2] = Math.max(box[2], seen.x());
            box[3] = Math.max(box[3], seen.y());
        }

        return box;
    }

    static float scale(final JsonObject transform) {
        return transform.getAsJsonArray("scale").get(0).getAsFloat();
    }

    private static JsonArray elements(final JsonObject... boxes) {
        JsonArray array = new JsonArray();
        for (JsonObject box : boxes) {
            array.add(box);
        }

        return array;
    }

    private static JsonObject box(final float x1, final float y1, final float z1, final float x2, final float y2, final float z2) {
        JsonObject element = new JsonObject();
        element.add("from", JsonParser.parseString("[" + x1 + "," + y1 + "," + z1 + "]"));
        element.add("to", JsonParser.parseString("[" + x2 + "," + y2 + "," + z2 + "]"));

        return element;
    }
}
