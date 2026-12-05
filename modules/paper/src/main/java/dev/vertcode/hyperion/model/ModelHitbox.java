package dev.vertcode.hyperion.model;

import java.util.List;
import java.util.UUID;

import com.github.retrooper.packetevents.protocol.player.User;
import org.bukkit.util.BoundingBox;
import org.jspecify.annotations.Nullable;

/**
 * The one box a model is hit by when it has no box per bone: {@link ModelBox} around the model,
 * or {@link EntityBox}, the box of the entity carrying it. Only the thread that owns the model
 * calls it.
 */
interface ModelHitbox {

    /**
     * Put the box where it belongs for this frame.
     *
     * @param viewers the Java players who see the model
     */
    void place(List<User> viewers);

    /**
     * Return where the box was put last frame, for the hitboxes debug view.
     *
     * @return the box in the world, or null before its first frame
     */
    @Nullable BoundingBox bounds();

    /**
     * Remove the box from one player.
     *
     * @param player the player's id
     */
    void hide(UUID player);

    /**
     * Remove the box from everyone and forget it.
     */
    void remove();
}
