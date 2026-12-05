package dev.vertcode.hyperion.model;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import dev.vertcode.hyperion.api.model.Model;
import dev.vertcode.hyperion.api.model.behavior.builtin.SeatBehavior;
import dev.vertcode.hyperion.api.model.bone.Bone;

/**
 * What a hit or click on a hitbox's interaction reaches.
 */
public interface HitboxTarget {

    /**
     * Return the model the hitbox belongs to.
     *
     * @return the model
     */
    Model model();

    /**
     * Return the hitbox bone.
     *
     * @return the bone, or null for the box around the whole model
     */
    @Nullable Bone bone();

    /**
     * Return whether hits pass on to the entity carrying the model.
     *
     * @return true to hurt the entity
     */
    boolean forwardsDamage();

    /**
     * Return the entity a hit or click on this box is aimed straight at, as if the player had
     * touched that entity: the packet is pointed at it at once, before the server reads it, so the
     * game's own reach, charge, crits, sweeps and damage run exactly as for the entity itself.
     * {@link dev.vertcode.hyperion.api.event.ModelInteractEvent} still fires, but cancelling it
     * cannot stop the touch, just as it cannot for a touch on the entity.
     *
     * @return the entity's id, or -1 for a box whose touches go through the event first
     */
    default int aimsAt() {
        return -1;
    }

    /**
     * Return who sits in the model's seats. A hitbox is kept from them: from inside it, it would
     * catch every click they make.
     *
     * @return the riders' ids
     */
    default Set<UUID> riders() {
        Set<UUID> riders = new HashSet<>();
        for (SeatBehavior seat : this.model().seats()) {
            seat.passenger().ifPresent(rider -> riders.add(rider.getUniqueId()));
        }

        return riders;
    }
}
