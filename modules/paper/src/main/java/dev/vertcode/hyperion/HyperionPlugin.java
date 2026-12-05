package dev.vertcode.hyperion;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.logging.Level;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.EventManager;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;

import dev.vertcode.hyperion.api.Hyperion;
import dev.vertcode.hyperion.api.armor.ArmorSet;
import dev.vertcode.hyperion.api.event.ArmorLoadEvent;
import dev.vertcode.hyperion.api.event.BlueprintLoadEvent;
import dev.vertcode.hyperion.api.version.Feature;
import dev.vertcode.hyperion.api.version.MinecraftVersion;
import dev.vertcode.hyperion.armor.ArmorItems;
import dev.vertcode.hyperion.armor.ArmorLoader;
import dev.vertcode.hyperion.armor.ArmorTracker;
import dev.vertcode.hyperion.armor.HyperionArmorRegistry;
import dev.vertcode.hyperion.armor.HyperionArmorSet;
import dev.vertcode.hyperion.bedrock.BedrockLink;
import dev.vertcode.hyperion.bedrock.BedrockPlayers;
import dev.vertcode.hyperion.bedrock.BedrockToken;
import dev.vertcode.hyperion.behavior.BuiltinTypes;
import dev.vertcode.hyperion.behavior.HyperionBehaviorRegistry;
import dev.vertcode.hyperion.blueprint.BlueprintRegistry;
import dev.vertcode.hyperion.blueprint.HyperionFormatRegistry;
import dev.vertcode.hyperion.blueprint.ModelSpawner;
import dev.vertcode.hyperion.blueprint.ReloadResult;
import dev.vertcode.hyperion.command.HyperionCommands;
import dev.vertcode.hyperion.config.HyperionConfig;
import dev.vertcode.hyperion.config.HyperionMessages;
import dev.vertcode.hyperion.config.MessageBook;
import dev.vertcode.hyperion.debug.DebugViews;
import dev.vertcode.hyperion.effect.HyperionEffects;
import dev.vertcode.hyperion.player.HyperionPlayerAnimations;
import dev.vertcode.hyperion.listener.ArmorEquipListener;
import dev.vertcode.hyperion.listener.ArmorListener;
import dev.vertcode.hyperion.listener.BaseEntityListener;
import dev.vertcode.hyperion.listener.BedrockListener;
import dev.vertcode.hyperion.listener.CanvasWorldListener;
import dev.vertcode.hyperion.listener.EffectListener;
import dev.vertcode.hyperion.listener.PlayerAnimationListener;
import dev.vertcode.hyperion.listener.EntityBoxListener;
import dev.vertcode.hyperion.listener.HitboxListener;
import dev.vertcode.hyperion.listener.ModelListener;
import dev.vertcode.hyperion.listener.PackListener;
import dev.vertcode.hyperion.listener.RiderInputListener;
import dev.vertcode.hyperion.listener.SeatListener;
import dev.vertcode.hyperion.listener.StaffToolListener;
import dev.vertcode.hyperion.model.HyperionModelRegistry;
import dev.vertcode.hyperion.model.ModelManager;
import dev.vertcode.hyperion.pack.PackFormat;
import dev.vertcode.hyperion.pack.PackManager;
import dev.vertcode.hyperion.skin.HyperionSkins;
import dev.vertcode.hyperion.ui.Gallery;
import dev.vertcode.hyperion.ui.Menus;
import dev.vertcode.hyperion.ui.Previews;

public final class HyperionPlugin extends JavaPlugin {

    private static final String LOADED = "Loaded %d model(s) in %d ms: %d failed, %d warning(s)";
    private static final String LOAD_FAILED = "Loading the models failed";
    private static final String LINK_FAILED = "The Bedrock link could not start on port %d; is the port in use?";
    private static final String ARMOR_LOADED = "Loaded %d armor set(s)";
    private static final String ARMOR_TEMPLATE = "armor-template.bbmodel";
    private static final String PLAYER_TEMPLATE = "player-template.bbmodel";
    private static final String CACHE = "cache";

    private @Nullable BlueprintRegistry registry;
    private @Nullable PackManager packs;
    private @Nullable ModelManager models;
    private @Nullable HyperionEffects effects;
    private @Nullable DebugViews debug;
    private @Nullable Previews previews;
    private @Nullable HyperionArmorRegistry armor;
    private @Nullable ArmorItems armorItems;
    private @Nullable ArmorTracker armorTracker;
    private @Nullable HyperionPlayerAnimations playerAnimations;
    private List<PacketListenerCommon> packetListeners = List.of();
    private @Nullable BedrockLink bedrockLink;

    @Override
    public void onEnable() {
        // Files
        HyperionMessages.install(MessageBook.load(this));
        HyperionConfig config = HyperionConfig.load(this);

        // Blueprints
        Executor async = task -> this.getServer().getAsyncScheduler().runNow(this, scheduled -> task.run());
        HyperionFormatRegistry formats = new HyperionFormatRegistry();
        BlueprintRegistry registry = new BlueprintRegistry(
                this.getDataPath().resolve("models"),
                formats,
                async,
                this.getLogger()
        );
        PluginManager events = this.getServer().getPluginManager();
        registry.onLoad(blueprint -> events.callEvent(new BlueprintLoadEvent(blueprint)));
        this.registry = registry;

        // Resource pack
        MinecraftVersion version = MinecraftVersion.current();
        PackFormat format = PackFormat.ofServer(version, this.getServer().getClass().getClassLoader());
        PackManager packs = new PackManager(this, registry, async, config.pack(), version, format);
        packs.configure(config.pack());
        packs.bedrock(config.bedrock().enabled());
        this.packs = packs;

        // Bedrock
        BedrockPlayers bedrock = new BedrockPlayers();
        BedrockLink link = config.bedrock().enabled() ? this.startLink(config.bedrock().linkPort(), packs, bedrock) : null;
        this.bedrockLink = link;

        // Models
        DebugViews debug = new DebugViews(config.debug());
        this.debug = debug;
        HyperionBehaviorRegistry behaviors = new HyperionBehaviorRegistry();
        ModelManager models = new ModelManager(this, registry, behaviors, version, config.models(), config.pack(), debug);
        models.bedrock(bedrock, link);
        BuiltinTypes.register(this, behaviors, models);
        packs.hiddenBones(BuiltinTypes.hidesCubes(() -> models.settings().behaviors()));
        registry.useSpawner(models);
        this.models = models;

        // Skins and animations on players
        HyperionSkins skins = new HyperionSkins(Feature.ITEM_MODEL_DEFINITIONS.availableOn(version), async, this.getLogger());
        models.skins(skins);
        HyperionPlayerAnimations playerAnimations = new HyperionPlayerAnimations(this, models, registry, config.playerAnimations());
        this.playerAnimations = playerAnimations;
        this.savePlayerTemplate();

        // Armor
        ArmorItems armorItems = new ArmorItems(version, config.pack().baseItem());
        HyperionArmorRegistry armor = new HyperionArmorRegistry(
                this.getDataPath().resolve(ArmorLoader.FOLDER),
                this.getDataPath().resolve(CACHE),
                this.getServer().getMinecraftVersion(),
                armorItems,
                config.armor(),
                this.getLogger()
        );
        ArmorTracker armorTracker = new ArmorTracker(armor, events);
        armor.useTracker(armorTracker);
        packs.armor(armor::build);
        packs.onBuilt(built -> {
            models.refresh(built);
            armorItems.use(built.armor());
        });
        this.armor = armor;
        this.armorItems = armorItems;
        this.armorTracker = armorTracker;

        // Effects
        HyperionEffects effects = new HyperionEffects(this, models, registry, config.effects(), debug);
        models.effects(effects);
        async.execute(() -> effects.registerFolder(this, HyperionEffects.NAMESPACE, effects.prepareFolder()));
        this.effects = effects;

        // Api
        HyperionModelRegistry modelRegistry = new HyperionModelRegistry(registry, models, packs);
        Hyperion.install(new HyperionService(modelRegistry, models, behaviors, formats, effects, armor, skins, playerAnimations));
        registry.reloadAll()
                .whenComplete(this::logLoad)
                .thenApply(result -> {
                    this.prepareArmorFolder();
                    this.reloadArmor();
                    return result;
                })
                .thenCompose(result -> packs.rebuild());

        // Listeners
        events.registerEvents(new PackListener(packs), this);
        events.registerEvents(new BedrockListener(bedrock), this);
        Menus menus = Menus.load(this, version);
        Previews previews = new Previews(this, models, config.gallery());
        this.previews = previews;
        events.registerEvents(new ModelListener(models, modelRegistry, behaviors, effects, this, menus), this);
        events.registerEvents(new SeatListener(models), this);
        events.registerEvents(new EffectListener(effects.cameras(), effects.hidden()), this);
        events.registerEvents(new StaffToolListener(debug, previews), this);
        events.registerEvents(new ArmorListener(armorTracker), this);
        events.registerEvents(new PlayerAnimationListener(playerAnimations, skins, registry), this);
        events.registerEvents(new ArmorEquipListener(armor, armorTracker, events, !Feature.EQUIPPABLE.availableOn(version)), this);
        CanvasWorldListener.register(
                this,
                player -> {
                    models.lose(player.getUniqueId(), false);
                    playerAnimations.stop(player);
                    effects.cameras().release(player);
                },
                player -> models.lose(player.getUniqueId(), false)
        );
        EventManager packets = PacketEvents.getAPI().getEventManager();
        this.packetListeners = List.of(
                packets.registerListener(new BaseEntityListener(models), PacketListenerPriority.NORMAL),
                packets.registerListener(new HitboxListener(models), PacketListenerPriority.NORMAL),
                packets.registerListener(new EntityBoxListener(models.interactions()), PacketListenerPriority.MONITOR),
                packets.registerListener(new RiderInputListener(models.interactions()), PacketListenerPriority.MONITOR)
        );

        // Commands
        Gallery gallery = new Gallery(this, registry, models, effects, previews, menus, armor);
        HyperionCommands.register(this, registry, packs, models, effects, debug, gallery, armor, playerAnimations, skins);
    }

    @Override
    public void onDisable() {
        // Effects and previews, then models
        if (this.effects != null) {
            this.effects.stopAll();
        }

        if (this.previews != null) {
            this.previews.clearAll();
        }

        if (this.playerAnimations != null) {
            this.playerAnimations.stopAll();
        }

        if (this.models != null) {
            this.models.shutdown();
        }

        for (PacketListenerCommon listener : this.packetListeners) {
            PacketEvents.getAPI().getEventManager().unregisterListener(listener);
        }

        if (this.bedrockLink != null) {
            this.bedrockLink.stop();
        }

        // Api
        if (this.registry != null) {
            this.registry.useSpawner(ModelSpawner.UNAVAILABLE);
        }

        Hyperion.uninstall();

        // Resource pack
        if (this.packs != null) {
            this.packs.shutdown();
        }
    }

    /**
     * Read {@code messages.yml} and {@code config.yml} again and use them from now on. Reads
     * files, so call it off the tick threads.
     */
    public void reloadFiles() {
        HyperionMessages.install(MessageBook.load(this));
        HyperionConfig config = HyperionConfig.load(this);
        if (this.packs != null) {
            this.packs.configure(config.pack());
        }

        if (this.models != null) {
            this.models.configure(config.models(), config.pack());
        }

        if (this.effects != null) {
            this.effects.configure(config.effects());
            this.effects.reload();
        }

        if (this.debug != null) {
            this.debug.configure(config.debug());
        }

        if (this.previews != null) {
            this.previews.configure(config.gallery());
        }

        if (this.playerAnimations != null) {
            this.playerAnimations.configure(config.playerAnimations());
        }

        if (this.armor != null && this.armorItems != null) {
            this.armor.configure(config.armor());
            this.armorItems.baseItem(config.pack().baseItem());
            this.reloadArmor();
        }
    }

    /**
     * Load the armor sets again, tell plugins, and compare what every online player wears with
     * the new sets. Reads files, so call it off the tick threads; the pack is rebuilt after.
     */
    private void reloadArmor() {
        HyperionArmorRegistry current = this.armor;
        ArmorTracker tracker = this.armorTracker;
        if (current == null || tracker == null) {
            return;
        }

        List<HyperionArmorSet> sets = current.load();
        this.getLogger().info(String.format(ARMOR_LOADED, sets.size()));
        List<ArmorSet> published = List.copyOf(sets);
        this.getServer().getAsyncScheduler().runNow(this, task -> this.getServer().getPluginManager()
                .callEvent(new ArmorLoadEvent(published)));
        tracker.recheck(this, this.getServer().getOnlinePlayers());
    }

    /**
     * Put the Blockbench template of a player model in the data folder on first start. It is a
     * ready player rig to animate; copy it into {@code models/} to use it.
     */
    private void savePlayerTemplate() {
        try {
            if (!Files.exists(this.getDataPath().resolve(PLAYER_TEMPLATE))) {
                this.saveResource(PLAYER_TEMPLATE, false);
            }
        } catch (IllegalArgumentException exception) {
            this.getLogger().log(Level.WARNING, "Could not save the player model template", exception);
        }
    }

    /**
     * Make the armor folder on first start, with Blockbench's armor template next to it.
     */
    private void prepareArmorFolder() {
        HyperionArmorRegistry current = this.armor;
        if (current == null || Files.isDirectory(current.folder())) {
            return;
        }

        try {
            Files.createDirectories(current.folder());
            if (!Files.exists(this.getDataPath().resolve(ARMOR_TEMPLATE))) {
                this.saveResource(ARMOR_TEMPLATE, false);
            }
        } catch (IOException | IllegalArgumentException exception) {
            this.getLogger().log(Level.WARNING, "Could not make the armor folder", exception);
        }
    }

    /**
     * Start the link the Geyser extension follows, with the token from
     * {@code bedrock-token.txt}, made on first start.
     *
     * @param port the port to listen on
     * @param packs where the Bedrock pack comes from
     * @param players where the extension's player reports go
     * @return the link, or null when it could not start, which is logged
     */
    private @Nullable BedrockLink startLink(final int port, final PackManager packs, final BedrockPlayers players) {
        try {
            String token = BedrockToken.load(this.getDataPath().resolve(BedrockToken.FILE));
            return BedrockLink.start(port, token, packs::bedrockPack, players);
        } catch (IOException exception) {
            this.getLogger().log(Level.SEVERE, String.format(LINK_FAILED, port), exception);
            return null;
        }
    }

    /**
     * Log how the first load of the models went.
     *
     * @param result what the load did, or null when it failed outright
     * @param error why it failed, or null when it worked
     */
    private void logLoad(final @Nullable ReloadResult result, final @Nullable Throwable error) {
        if (result == null) {
            this.getLogger().log(Level.SEVERE, LOAD_FAILED, error);
            return;
        }

        this.getLogger().info(String.format(
                LOADED,
                result.loaded().size(),
                result.millis(),
                result.failed().size(),
                result.warnings()
        ));
    }
}
