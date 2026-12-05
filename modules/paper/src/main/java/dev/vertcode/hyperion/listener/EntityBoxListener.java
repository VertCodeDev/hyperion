package dev.vertcode.hyperion.listener;

import java.util.UUID;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.VecDelta;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import org.jspecify.annotations.Nullable;

import dev.vertcode.hyperion.model.EntityBox;
import dev.vertcode.hyperion.model.ModelInteractions;
import dev.vertcode.hyperion.render.Packets;

/**
 * Sends every move of an entity that carries an entity box again for the box's stand, right
 * after the entity's own, so the box follows the entity on each viewer's screen along the very
 * same path. See {@code EntityBox}.
 *
 * <p>Runs on the network threads, for every entity move the server sends, so it reads nothing
 * while no entity has a box and only the id while the entity is not one of them.
 */
public final class EntityBoxListener implements PacketListener {

    private final ModelInteractions index;

    /**
     * Create the listener.
     *
     * @param index where entity boxes are noted
     */
    public EntityBoxListener(final ModelInteractions index) {
        this.index = index;
    }

    @Override
    public void onPacketSend(final PacketSendEvent event) {
        if (!this.index.hasEntityBoxes()) {
            return;
        }

        PacketTypeCommon type = event.getPacketType();
        if (type != PacketType.Play.Server.ENTITY_RELATIVE_MOVE
            && type != PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION
            && type != PacketType.Play.Server.ENTITY_POSITION_SYNC
            && type != PacketType.Play.Server.ENTITY_TELEPORT
            && type != PacketType.Play.Server.SPAWN_ENTITY
            && type != PacketType.Play.Server.DESTROY_ENTITIES) {
            return;
        }

        User user = event.getUser();
        UUID viewer = user.getUUID();
        if (viewer == null) {
            return;
        }

        PacketWrapper<?> follow = null;
        if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE) {
            WrapperPlayServerEntityRelativeMove packet = new WrapperPlayServerEntityRelativeMove(event);
            EntityBox box = this.index.entityBox(packet.getEntityId());
            if (box != null) {
                VecDelta delta = packet.getDelta();
                follow = delta != null
                    ? box.moved(viewer, delta, packet.isOnGround())
                    : box.moved(viewer, packet.getDeltaX(), packet.getDeltaY(), packet.getDeltaZ(), packet.isOnGround());
            }
        } else if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION) {
            WrapperPlayServerEntityRelativeMoveAndRotation packet = new WrapperPlayServerEntityRelativeMoveAndRotation(event);
            EntityBox box = this.index.entityBox(packet.getEntityId());
            if (box != null) {
                VecDelta delta = packet.getDelta();
                follow = delta != null
                    ? box.moved(viewer, delta, packet.isOnGround())
                    : box.moved(viewer, packet.getDeltaX(), packet.getDeltaY(), packet.getDeltaZ(), packet.isOnGround());
            }
        } else if (type == PacketType.Play.Server.ENTITY_POSITION_SYNC) {
            WrapperPlayServerEntityPositionSync packet = new WrapperPlayServerEntityPositionSync(event);
            EntityBox box = this.index.entityBox(packet.getId());
            if (box != null) {
                follow = packet.getPosition() != null
                    ? box.synced(viewer, packet.getPosition(), packet.isOnGround())
                    : box.synced(viewer, packet.getValues().getPosition(), packet.isOnGround());
            }
        } else if (type == PacketType.Play.Server.ENTITY_TELEPORT) {
            WrapperPlayServerEntityTeleport packet = new WrapperPlayServerEntityTeleport(event);
            EntityBox box = this.index.entityBox(packet.getEntityId());
            if (box != null) {
                follow = box.teleported(viewer, packet);
            }
        } else if (type == PacketType.Play.Server.SPAWN_ENTITY) {
            WrapperPlayServerSpawnEntity packet = new WrapperPlayServerSpawnEntity(event);
            EntityBox box = this.index.entityBox(packet.getEntityId());
            if (box != null) {
                follow = box.spawned(viewer, packet.getPosition(), false);
            }
        } else {
            WrapperPlayServerDestroyEntities packet = new WrapperPlayServerDestroyEntities(event);
            for (int id : packet.getEntityIds()) {
                EntityBox box = this.index.entityBox(id);
                if (box != null) {
                    box.gone(viewer);
                }
            }
        }

        this.after(event, user, follow);
    }

    private void after(final PacketSendEvent event, final User user, final @Nullable PacketWrapper<?> follow) {
        if (follow != null) {
            event.getTasksAfterSend().add(() -> Packets.send(user, follow));
        }
    }
}
