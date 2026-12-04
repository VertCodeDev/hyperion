package dev.vertcode.hyperion.pack.armor;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Fit an item model's inventory, ground and item frame views to its elements, so the model sits
 * inside the slot, centered, however big the armor piece is.
 *
 * <p>The client draws a view as {@code translation + rotation * (scale * (point - 8))}, in
 * pixels. This turns every element corner the way the view does, measures the box it covers on
 * screen, and picks the scale that makes that box a share of the slot, and the translation that
 * puts its middle in the slot's middle. Like vanilla's blocks, a view is never drawn bigger than
 * a block would be.
 */
final class IconFit {

    /**
     * How much of the slot an icon fills when the config does not say.
     */
    static final float DEFAULT_MARGIN = 0.9f;

    static final View GUI = new View("gui", 30f, 225f, 0f, 16f, 0.625f, false, 0f);
    static final View GROUND = new View("ground", 0f, 0f, 0f, 8f, 0.5f, true, 2f);
    static final View FIXED = new View("fixed", 0f, 180f, 0f, 16f, 0.5f, true, 0f);
    // In hand like vanilla's blocks: turned the same way, never bigger than a block held.
    static final View THIRD_RIGHT = new View("thirdperson_righthand", 75f, 45f, 0f, 6f, 0.375f, true, 2.5f);
    static final View THIRD_LEFT = new View("thirdperson_lefthand", 75f, 225f, 0f, 6f, 0.375f, true, 2.5f);
    static final View FIRST_RIGHT = new View("firstperson_righthand", 0f, 45f, 0f, 6.4f, 0.4f, true, 0f);
    static final View FIRST_LEFT = new View("firstperson_lefthand", 0f, 225f, 0f, 6.4f, 0.4f, true, 0f);
    static final List<View> VIEWS = List.of(GUI, GROUND, FIXED, THIRD_RIGHT, THIRD_LEFT, FIRST_RIGHT, FIRST_LEFT);

    private static final float CENTER = 8f;
    private static final float MOST_TRANSLATION = 80f;
    private static final float SMALLEST = 0.001f;
    private static final float PRECISION = 10_000f;
    private static final String[] AXES = {"x", "y", "z"};

    private IconFit() {
    }

    /**
     * Fit every view to a model's elements.
     *
     * @param elements the model's elements, as written
     * @param margin how much of the slot the model fills, above 0 and at most 1
     * @return the display transforms, by view name
     */
    static JsonObject displays(final JsonArray elements, final float margin) {
        List<Vector3f> corners = corners(elements);
        JsonObject display = new JsonObject();
        for (View view : VIEWS) {
            display.add(view.name(), fit(corners, view, margin));
        }

        return display;
    }

    /**
     * Fit one view to some points.
     *
     * @param corners the points, in model pixels
     * @param view the view
     * @param margin how much of the slot the model fills
     * @return the display transform
     */
    static JsonObject fit(final List<Vector3f> corners, final View view, final float margin) {
        Quaternionf turn = new Quaternionf().rotationXYZ(
                (float) Math.toRadians(view.x()), (float) Math.toRadians(view.y()), (float) Math.toRadians(view.z()));
        Vector3f min = new Vector3f(Float.MAX_VALUE);
        Vector3f max = new Vector3f(-Float.MAX_VALUE);
        for (Vector3fc corner : corners) {
            Vector3f seen = turn.transform(new Vector3f(corner).sub(CENTER, CENTER, CENTER));
            min.min(seen);
            max.max(seen);
        }

        if (corners.isEmpty()) {
            return transform(view, view.most(), new Vector3f(0f, view.lift(), 0f));
        }

        float size = Math.max(max.x() - min.x(), max.y() - min.y());
        float scale = Math.min(view.most(), view.target() * margin / Math.max(SMALLEST, size));
        Vector3f middle = new Vector3f(min).add(max).mul(0.5f * scale);
        Vector3f translation = new Vector3f(-middle.x(), -middle.y() + view.lift(), view.depth() ? -middle.z() : 0f);

        return transform(view, scale, translation);
    }

    /**
     * Return the corners of some elements, each turned by its own rotation.
     *
     * @param elements the elements
     * @return the corners, in model pixels
     */
    static List<Vector3f> corners(final JsonArray elements) {
        List<Vector3f> corners = new ArrayList<>();
        for (JsonElement json : elements) {
            JsonObject element = json.getAsJsonObject();
            Vector3f from = vector(element.getAsJsonArray("from"));
            Vector3f to = vector(element.getAsJsonArray("to"));
            Quaternionf turn = null;
            Vector3f origin = null;
            if (element.has("rotation")) {
                JsonObject rotation = element.getAsJsonObject("rotation");
                float angle = (float) Math.toRadians(rotation.get("angle").getAsFloat());
                String axis = rotation.get("axis").getAsString();
                turn = new Quaternionf().rotateAxis(angle,
                        axis.equals(AXES[0]) ? 1f : 0f, axis.equals(AXES[1]) ? 1f : 0f, axis.equals(AXES[2]) ? 1f : 0f);
                origin = vector(rotation.getAsJsonArray("origin"));
            }

            for (int index = 0; index < 8; index++) {
                Vector3f corner = new Vector3f(
                        (index & 1) == 0 ? from.x() : to.x(),
                        (index & 2) == 0 ? from.y() : to.y(),
                        (index & 4) == 0 ? from.z() : to.z());
                if (turn != null) {
                    turn.transform(corner.sub(origin)).add(origin);
                }

                corners.add(corner);
            }
        }

        return corners;
    }

    private static Vector3f vector(final JsonArray array) {
        return new Vector3f(array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat());
    }

    private static JsonObject transform(final View view, final float scale, final Vector3fc translation) {
        JsonArray rotation = new JsonArray();
        rotation.add(view.x());
        rotation.add(view.y());
        rotation.add(view.z());
        JsonArray moved = new JsonArray();
        moved.add(round(clamp(translation.x())));
        moved.add(round(clamp(translation.y())));
        moved.add(round(clamp(translation.z())));
        JsonArray scales = new JsonArray();
        for (int index = 0; index < 3; index++) {
            scales.add(round(scale));
        }

        JsonObject transform = new JsonObject();
        transform.add("rotation", rotation);
        transform.add("translation", moved);
        transform.add("scale", scales);

        return transform;
    }

    private static float clamp(final float value) {
        return Math.max(-MOST_TRANSLATION, Math.min(MOST_TRANSLATION, value));
    }

    private static float round(final float value) {
        // Adding 0 turns -0 into 0, so the JSON never says -0.0.
        return Math.round(value * PRECISION) / PRECISION + 0f;
    }

    /**
     * One way the client shows an item.
     *
     * @param name the display key, such as {@code gui}
     * @param x the view's turn around X, in degrees
     * @param y the turn around Y
     * @param z the turn around Z
     * @param target the size the model fills at a margin of 1, in pixels
     * @param most the largest scale, a block's in vanilla
     * @param depth whether the model is centered in depth too
     * @param lift how far the model is raised once centered, in pixels
     */
    record View(String name, float x, float y, float z, float target, float most, boolean depth, float lift) {
    }
}
