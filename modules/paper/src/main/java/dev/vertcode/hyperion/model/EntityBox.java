package dev.vertcode.hyperion.model;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.EntityPositionData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.teleport.RelativeFlag;
import com.github.retrooper.packetevents.protocol.vector.positionpath.LinearPositionPath;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.VecDelta;
import com.github.retrooper.packetevents.util.Vector3d;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.jspecify.annotations.Nullable;

import dev.vertcode.hyperion.api.model.Model;
import dev.vertcode.hyperion.api.model.bone.Bone;
import dev.vertcode.hyperion.render.MarkerData;
import dev.vertcode.hyperion.render.Packets;

/**
 * The box of the entity carrying a model, given to the model's Java viewers.
 *
 * <p>The entity is hidden under the model, and a Java client draws neither the body nor the F3+B
 * box of a hidden entity, though the box is still there and is what a player hits. So each Java
 * viewer gets an interaction of the entity's size, which F3+B draws, that a hit or click passes
 * straight through to the entity ({@link #aimsAt()}).
 *
 * <p>The interaction has to move with the entity exactly as the entity moves on the viewer's
 * screen. An interaction cannot smooth its own moves and cannot sit lower than the top of an
 * entity it rides, so it rides an invisible marker armor stand, whose riders sit at its feet and
 * which smooths its moves the way every living entity does. Every move the server sends the viewer
 * for the entity is sent again for the stand, from the same spot, in the same tick
 * ({@link dev.vertcode.hyperion.listener.EntityBoxListener}): the stand follows the same path as
 * the entity, and the box with it, with nothing a tick behind.
 *
 * <p>The box is the entity's own size, read every frame, so a mob that grows or shrinks takes its
 * box along. Bedrock players are never sent it: Geyser shows them the entity's box and they hit
 * it as always.
 *
 * <p>Threads: {@link #place}, {@link #hide} and {@link #remove} run on the thread that owns the
 * model; the moves come in on each viewer's network thread.
 */
public final class EntityBox implements HitboxTarget, ModelHitbox {

    private static final float MIN_SIZE = 0.05f;
    private static final ServerVersion PATHS = ServerVersion.V_26_3;
    private static final ServerVersion SYNCS = ServerVersion.V_1_21_2;

    private final HyperionModel model;
    private final Entity entity;
    private final int carrierId;
    private final ModelInteractions index;
    private final int standId = SpigotReflectionUtil.generateEntityId();
    private final UUID standUuid = UUID.randomUUID();
    private final int boxId = SpigotReflectionUtil.generateEntityId();
    private final UUID boxUuid = UUID.randomUUID();
    private final ServerVersion version = PacketEvents.getAPI().getServerManager().getVersion();
    // Who has the box, and where each viewer's client last put the entity, from its packets.
    private final Map<UUID, User> shown = new ConcurrentHashMap<>();
    private final Map<UUID, Vector3d> seen = new ConcurrentHashMap<>();
    private float width;
    private float height;
    private @Nullable BoundingBox bounds;

    /**
     * Create the box and note it, so hits on it and the entity's moves are found.
     *
     * @param model the model
     * @param entity the entity carrying it
     * @param index where hitboxes are noted
     */
    EntityBox(final HyperionModel model, final Entity entity, final ModelInteractions index) {
        this.model = model;
        this.entity = entity;
        this.carrierId = entity.getEntityId();
        this.index = index;
        index.hitbox(this.boxId, this);
        index.entityBox(this.carrierId, this);
    }

    @Override
    public void place(final List<User> viewers) {
        if (!this.entity.isValid() || (this.entity instanceof LivingEntity living && living.isDead())) {
            this.hideAll();
            return;
        }

        float nextWidth = Math.max(MIN_SIZE, (float) this.entity.getWidth());
        float nextHeight = Math.max(MIN_SIZE, (float) this.entity.getHeight());
        if ((nextWidth != this.width || nextHeight != this.height) && !this.shown.isEmpty()) {
            List<EntityData<?>> size = MarkerData.interaction(nextWidth, nextHeight);
            for (User user : this.shown.values()) {
                Packets.send(user, Packets.metadata(this.boxId, size));
            }
        }

        this.width = nextWidth;
        this.height = nextHeight;
        this.bounds = this.entity.getBoundingBox();

        Set<UUID> riders = this.riders();
        Set<UUID> current = new HashSet<>();
        Location here = null;
        for (User user : viewers) {
            UUID id = user.getUUID();
            if (id == null || riders.contains(id) || id.equals(this.entity.getUniqueId())) {
                continue;
            }

            current.add(id);
            if (this.shown.containsKey(id)) {
                continue;
            }

            if (here == null) {
                here = this.entity.getLocation();
            }

            // The entity's spawn is caught when the model came with it. A model put on an entity
            // the viewer already had starts from where the entity is now, close to where their
            // client has it, until the server next sends the entity's full position.
            Vector3d known = this.seen.computeIfAbsent(id, unknown -> new Vector3d(this.entity.getX(), this.entity.getY(), this.entity.getZ()));
            Location at = new Location(here.getWorld(), known.getX(), known.getY(), known.getZ());
            this.shown.put(id, user);
            Packets.send(user, Packets.spawn(this.standId, this.standUuid, EntityTypes.ARMOR_STAND, at));
            Packets.send(user, Packets.metadata(this.standId, MarkerData.stand()));
            Packets.send(user, Packets.spawn(this.boxId, this.boxUuid, EntityTypes.INTERACTION, at));
            Packets.send(user, Packets.metadata(this.boxId, MarkerData.interaction(nextWidth, nextHeight)));
            Packets.send(user, Packets.passengers(this.standId, new int[] {this.boxId}));
        }

        for (UUID id : Set.copyOf(this.shown.keySet())) {
            if (!current.contains(id)) {
                this.hide(id);
            }
        }
    }

    @Override
    public @Nullable BoundingBox bounds() {
        return this.bounds;
    }

    @Override
    public void hide(final UUID player) {
        User user = this.shown.remove(player);
        if (user != null) {
            Packets.send(user, Packets.destroy(new int[] {this.boxId, this.standId}));
        }
    }

    @Override
    public void remove() {
        this.hideAll();
        this.index.forgetHitbox(this.boxId);
        this.index.forgetEntityBox(this.carrierId, this);
        this.seen.clear();
    }

    private void hideAll() {
        for (UUID id : Set.copyOf(this.shown.keySet())) {
            this.hide(id);
        }

        this.bounds = null;
    }

    /**
     * Note where the server put the entity for a viewer it was spawned for.
     *
     * @param viewer the viewer
     * @param at where it spawned
     * @param onGround whether it spawned on the ground
     * @return the stand's move to the same spot, for a viewer who still has the box, or null
     */
    public @Nullable PacketWrapper<?> spawned(final UUID viewer, final Vector3d at, final boolean onGround) {
        this.seen.put(viewer, at);

        return this.shown.containsKey(viewer) ? this.follow(new LinearPositionPath(at), at, onGround) : null;
    }

    /**
     * Follow a relative move of the entity for a viewer.
     *
     * @param viewer the viewer
     * @param delta the move, as the server sent it
     * @param onGround whether the entity is on the ground
     * @return the stand's move to send right after, or null when the viewer has no box or the spot
     *     of the entity on their client is not known yet
     */
    public @Nullable PacketWrapper<?> moved(final UUID viewer, final VecDelta delta, final boolean onGround) {
        Vector3d from = this.seen.get(viewer);
        if (from == null) {
            return null;
        }

        Vector3d to = delta.apply(from);
        this.seen.put(viewer, to);

        return this.shown.containsKey(viewer) ? this.follow(delta.applyAsPath(from), to, onGround) : null;
    }

    /**
     * Follow a relative move of the entity for a viewer on a server from before 26.3, whose moves
     * carry one step.
     *
     * @param viewer the viewer
     * @param dx how far it moved east
     * @param dy how far it moved up
     * @param dz how far it moved south
     * @param onGround whether the entity is on the ground
     * @return the stand's move to send right after, or null
     */
    public @Nullable PacketWrapper<?> moved(final UUID viewer, final double dx, final double dy, final double dz, final boolean onGround) {
        Vector3d from = this.seen.get(viewer);
        if (from == null) {
            return null;
        }

        long x = VecDelta.encode(dx);
        long y = VecDelta.encode(dy);
        long z = VecDelta.encode(dz);
        Vector3d to = VecDelta.decode(from, x, y, z);
        this.seen.put(viewer, to);

        return this.shown.containsKey(viewer) ? this.follow(new LinearPositionPath(to), to, onGround) : null;
    }

    /**
     * Follow a move of the entity to a spot, the way a server of 26.3 or newer sends it now and
     * then and after a long move.
     *
     * @param viewer the viewer
     * @param path where it went
     * @param onGround whether the entity is on the ground
     * @return the stand's move to send right after, or null
     */
    public @Nullable PacketWrapper<?> synced(final UUID viewer, final PositionPath path, final boolean onGround) {
        Vector3d to;
        try {
            to = path.getEndPosition();
        } catch (IllegalStateException empty) {
            return null;
        }

        this.seen.put(viewer, to);

        return this.shown.containsKey(viewer) ? this.follow(path, to, onGround) : null;
    }

    /**
     * Follow a move of the entity to a spot, the way a server from 1.21.2 to 26.2 sends it.
     *
     * @param viewer the viewer
     * @param to where it went
     * @param onGround whether the entity is on the ground
     * @return the stand's move to send right after, or null
     */
    public @Nullable PacketWrapper<?> synced(final UUID viewer, final Vector3d to, final boolean onGround) {
        this.seen.put(viewer, to);

        return this.shown.containsKey(viewer) ? this.follow(new LinearPositionPath(to), to, onGround) : null;
    }

    /**
     * Follow a teleport of the entity.
     *
     * @param viewer the viewer
     * @param packet the entity's teleport
     * @return the same teleport for the stand, or null
     */
    public @Nullable PacketWrapper<?> teleported(final UUID viewer, final WrapperPlayServerEntityTeleport packet) {
        RelativeFlag relative = packet.getRelativeFlags();
        Vector3d position = packet.getPosition();
        Vector3d from = this.seen.get(viewer);
        if (from == null && relative != null && (relative.has(RelativeFlag.X) || relative.has(RelativeFlag.Y) || relative.has(RelativeFlag.Z))) {
            return null;
        }

        if (from != null && relative != null) {
            position = new Vector3d(
                relative.has(RelativeFlag.X) ? from.getX() + position.getX() : position.getX(),
                relative.has(RelativeFlag.Y) ? from.getY() + position.getY() : position.getY(),
                relative.has(RelativeFlag.Z) ? from.getZ() + position.getZ() : position.getZ()
            );
        }

        this.seen.put(viewer, position);
        if (!this.shown.containsKey(viewer)) {
            return null;
        }

        // The stand stands where the entity stood, so a relative teleport takes it to the same spot.
        return new WrapperPlayServerEntityTeleport(
            this.standId,
            new EntityPositionData(packet.getPosition(), Vector3d.zero(), 0f, 0f),
            relative == null ? RelativeFlag.NONE : relative,
            packet.isOnGround()
        );
    }

    /**
     * Forget where a viewer's client had the entity, once it was removed from them.
     *
     * @param viewer the viewer
     */
    public void gone(final UUID viewer) {
        this.seen.remove(viewer);
    }

    private PacketWrapper<?> follow(final PositionPath path, final Vector3d to, final boolean onGround) {
        if (this.version.isNewerThanOrEquals(PATHS)) {
            return new WrapperPlayServerEntityPositionSync(this.standId, path, 0f, 0f, onGround);
        }

        if (this.version.isNewerThanOrEquals(SYNCS)) {
            return new WrapperPlayServerEntityPositionSync(this.standId, new EntityPositionData(to, Vector3d.zero(), 0f, 0f), onGround);
        }

        return new WrapperPlayServerEntityTeleport(this.standId, to, 0f, 0f, onGround);
    }

    @Override
    public Model model() {
        return this.model;
    }

    @Override
    public @Nullable Bone bone() {
        return null;
    }

    @Override
    public boolean forwardsDamage() {
        return true;
    }

    @Override
    public int aimsAt() {
        return this.carrierId;
    }
}
