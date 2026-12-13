package net.rs256.jukebox.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.RotationArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.rs256.jukebox.JukeboxMod;
import net.rs256.jukebox.config.ConfigLayers;
import net.rs256.jukebox.config.ConfigScope;
import net.rs256.jukebox.config.ListenerConfig;
import net.rs256.jukebox.disc.DiscContainer;
import net.rs256.jukebox.disc.Header;
import net.rs256.jukebox.listener.ListenerDefinition;
import net.rs256.jukebox.listener.ListenerRegistry;
import net.rs256.jukebox.server.ServerRecorder;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;

/** {@code /jukebox}, for gamemasters (permission level 2). */
public final class JukeboxCommand {
    private static final SuggestionProvider<CommandSourceStack> LISTENER_IDS = (context, builder) ->
            SharedSuggestionProvider.suggest(ServerRecorder.get().listeners().merged().keySet(), builder);
    private static final SuggestionProvider<CommandSourceStack> DISCS = (context, builder) ->
            suggestDiscs(builder, ServerRecorder.DISC_EXTENSION);
    private static final SuggestionProvider<CommandSourceStack> CONVERTIBLE_DISCS = (context, builder) ->
            suggestDiscs(builder, ServerRecorder.DISC_EXTENSION, ServerRecorder.DISC_JSON_EXTENSION);

    private static final ConfigCommand.Side<CommandSourceStack> CONFIG = new ConfigCommand.Side<>() {
        @Override
        public ConfigLayers layers(CommandSourceStack source) {
            return ServerRecorder.get().configLayers();
        }

        @Override
        public int reload(CommandSourceStack source) {
            return ServerRecorder.get().reloadConfig();
        }

        @Override
        public void feedback(CommandSourceStack source, Component message) {
            source.sendSuccess(() -> message, false);
        }

        @Override
        public void failure(CommandSourceStack source, Component message) {
            source.sendFailure(message);
        }
    };

    private JukeboxCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
                Commands.literal(JukeboxMod.MOD_ID)
                        .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.literal("record")
                                .then(Commands.literal("start")
                                        .executes(context -> start(context.getSource(), null))
                                        .then(Commands.argument("name", StringArgumentType.string())
                                                .executes(context -> start(context.getSource(), StringArgumentType.getString(context, "name")))
                                        )
                                )
                                .then(Commands.literal("stop")
                                        .executes(context -> stop(context.getSource()))
                                )
                                .then(Commands.literal("cancel")
                                        .executes(context -> cancel(context.getSource()))
                                )
                                .then(Commands.literal("status")
                                        .executes(context -> status(context.getSource()))
                                )
                        )
                        .then(Commands.literal("listener")
                                .then(listScopes(Commands.literal("list")))
                                .then(Commands.literal("info")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .suggests(LISTENER_IDS)
                                                .executes(context -> listenerInfo(context.getSource(), StringArgumentType.getString(context, "id")))
                                        )
                                )
                                .then(Commands.literal("add")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .then(Commands.literal("player")
                                                        .then(scoped(Commands.argument("target", EntityArgument.player()),
                                                                (context, scope) -> addListener(context.getSource(), StringArgumentType.getString(context, "id"), new ListenerDefinition.Player(EntityArgument.getPlayer(context, "target").getUUID()), scope)))
                                                )
                                                .then(Commands.literal("pos")
                                                        .then(scoped(Commands.argument("pos", Vec3Argument.vec3()),
                                                                (context, scope) -> addPosition(context, Vec2.ZERO, context.getSource().getLevel(), scope))
                                                                .then(scoped(Commands.argument("rotation", RotationArgument.rotation()),
                                                                        (context, scope) -> addPosition(context, RotationArgument.getRotation(context, "rotation").getRotation(context.getSource()), context.getSource().getLevel(), scope))
                                                                        .then(scoped(Commands.argument("dimension", DimensionArgument.dimension()),
                                                                                (context, scope) -> addPosition(context, RotationArgument.getRotation(context, "rotation").getRotation(context.getSource()), DimensionArgument.getDimension(context, "dimension"), scope))
                                                                        )
                                                                )
                                                        )
                                                )
                                        )
                                )
                                .then(Commands.literal("remove")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .suggests(LISTENER_IDS)
                                                .executes(context -> removeListener(context.getSource(), StringArgumentType.getString(context, "id")))
                                        )
                                )
                                .then(Commands.literal("enable")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .suggests(LISTENER_IDS)
                                                .executes(context -> setListenerEnabled(context.getSource(), StringArgumentType.getString(context, "id"), true))
                                        )
                                )
                                .then(Commands.literal("disable")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .suggests(LISTENER_IDS)
                                                .executes(context -> setListenerEnabled(context.getSource(), StringArgumentType.getString(context, "id"), false))
                                        )
                                )
                                .then(Commands.literal("move")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .suggests(LISTENER_IDS)
                                                .then(Commands.argument("pos", Vec3Argument.vec3())
                                                        .executes(context -> moveListener(context.getSource(), StringArgumentType.getString(context, "id"), Vec3Argument.getVec3(context, "pos"), null))
                                                        .then(Commands.argument("rotation", RotationArgument.rotation())
                                                                .executes(context -> moveListener(context.getSource(), StringArgumentType.getString(context, "id"), Vec3Argument.getVec3(context, "pos"), RotationArgument.getRotation(context, "rotation").getRotation(context.getSource())))
                                                        )
                                                )
                                        )
                                )
                                .then(Commands.literal("scope")
                                        .then(moveScopes(Commands.argument("id", StringArgumentType.word()).suggests(LISTENER_IDS)))
                                )
                        )
                        .then(Commands.literal("disc")
                                .then(Commands.literal("list")
                                        .executes(context -> listDiscs(context.getSource()))
                                )
                                .then(Commands.literal("info")
                                        .then(Commands.argument("disc", StringArgumentType.string())
                                                .suggests(DISCS)
                                                .executes(context -> discInfo(context.getSource(), StringArgumentType.getString(context, "disc")))
                                        )
                                )
                                .then(Commands.literal("delete")
                                        .then(Commands.argument("disc", StringArgumentType.string())
                                                .suggests(DISCS)
                                                .executes(context -> deleteDisc(context.getSource(), StringArgumentType.getString(context, "disc")))
                                        )
                                )
                                .then(Commands.literal("convert")
                                        .then(Commands.argument("disc", StringArgumentType.string())
                                                .suggests(CONVERTIBLE_DISCS)
                                                .then(Commands.literal("disc")
                                                        .executes(context -> convertDisc(context.getSource(), StringArgumentType.getString(context, "disc"), false))
                                                )
                                                .then(Commands.literal("json")
                                                        .executes(context -> convertDisc(context.getSource(), StringArgumentType.getString(context, "disc"), true))
                                                )
                                        )
                                )
                        )
                        .then(ConfigCommand.tree(CONFIG))
        );
    }

    private static int start(CommandSourceStack source, @Nullable String name) {
        ServerRecorder recorder = ServerRecorder.get();
        ServerRecorder.Status status = recorder.status();
        if (status != null) {
            source.sendFailure(Messages.translatable("jukebox.command.record.already_recording", status.name()));
            return 0;
        }
        if (name == null) {
            name = recorder.defaultName();
        }

        try {
            recorder.start(name);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Messages.translatable("jukebox.command.record.invalid_name", name));
            return 0;
        } catch (FileAlreadyExistsException e) {
            source.sendFailure(Messages.translatable("jukebox.command.record.exists", Path.of(e.getFile()).getFileName().toString()));
            return 0;
        } catch (IOException e) {
            JukeboxMod.LOGGER.error("Could not start recording {}", name, e);
            source.sendFailure(Messages.translatable("jukebox.command.record.failed", e.getMessage()));
            return 0;
        }
        String started = name;
        source.sendSuccess(() -> Messages.translatable("jukebox.command.record.start", started), true);
        addRecordingPlayer(source, recorder.listeners());
        return 1;
    }

    /**
     * Adds the player who started the recording as a {@code player} listener unless one already follows them.
     * Without a player, warns when there is no listener at all; the sounds are recorded anyway.
     */
    private static void addRecordingPlayer(CommandSourceStack source, ListenerRegistry listeners) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            if (listeners.enabledListeners().isEmpty()) {
                source.sendSystemMessage(Messages.translatable("jukebox.command.record.no_listeners").withStyle(ChatFormatting.YELLOW));
            }
            return;
        }
        ListenerDefinition definition = new ListenerDefinition.Player(player.getUUID());
        if (listeners.contains(definition)) {
            return;
        }
        String id = listeners.uniqueId(player.getGameProfile().name());
        listeners.put(ConfigScope.FLASH, id, new ListenerRegistry.Entry(definition, true));
        source.sendSuccess(() -> Messages.translatable("jukebox.command.record.listener_added", id), false);
    }

    private static int stop(CommandSourceStack source) {
        ServerRecorder recorder = ServerRecorder.get();
        ServerRecorder.Status status = recorder.status();
        if (status == null) {
            source.sendFailure(Messages.translatable("jukebox.command.record.not_recording"));
            return 0;
        }

        Path disc;
        try {
            disc = recorder.stop();
        } catch (IOException e) {
            JukeboxMod.LOGGER.error("Could not save recording {}", status.name(), e);
            source.sendFailure(Messages.translatable("jukebox.command.record.failed", e.getMessage()));
            return 0;
        }
        source.sendSuccess(() -> Messages.translatable("jukebox.command.record.stop", disc.getFileName().toString(), status.ticks()), true);
        return 1;
    }

    private static int cancel(CommandSourceStack source) {
        ServerRecorder recorder = ServerRecorder.get();
        if (!recorder.isRecording()) {
            source.sendFailure(Messages.translatable("jukebox.command.record.not_recording"));
            return 0;
        }

        String name;
        try {
            name = recorder.cancel();
        } catch (IOException e) {
            JukeboxMod.LOGGER.error("Could not discard the recording", e);
            source.sendFailure(Messages.translatable("jukebox.command.record.failed", e.getMessage()));
            return 0;
        }
        source.sendSuccess(() -> Messages.translatable("jukebox.command.record.cancel", name), true);
        return 1;
    }

    private static int status(CommandSourceStack source) {
        ServerRecorder.Status status = ServerRecorder.get().status();
        if (status == null) {
            source.sendSuccess(() -> Messages.translatable("jukebox.command.record.status.idle"), false);
        } else {
            source.sendSuccess(() -> Messages.translatable("jukebox.command.record.status.recording", status.name(), status.ticks()), false);
        }
        return 1;
    }

    @FunctionalInterface
    private interface ScopedCommand {
        int run(CommandContext<CommandSourceStack> context, ConfigScope scope) throws CommandSyntaxException;
    }

    /** Runs {@code command} in the flash scope as it is, or in the scope named after it. */
    private static <T extends ArgumentBuilder<CommandSourceStack, T>> T scoped(T builder, ScopedCommand command) {
        builder.executes(context -> command.run(context, ConfigScope.FLASH));
        for (ConfigScope scope : ConfigScope.values()) {
            builder.then(Commands.literal(scope.id()).executes(context -> command.run(context, scope)));
        }
        return builder;
    }

    /** {@code list}, {@code list merged} and {@code list <scope>} */
    private static LiteralArgumentBuilder<CommandSourceStack> listScopes(LiteralArgumentBuilder<CommandSourceStack> list) {
        list.executes(context -> listListeners(context.getSource(), null));
        list.then(Commands.literal("merged").executes(context -> listListeners(context.getSource(), null)));
        for (ConfigScope scope : ConfigScope.values()) {
            list.then(Commands.literal(scope.id()).executes(context -> listListeners(context.getSource(), scope)));
        }
        return list;
    }

    /** {@code scope <id> <scope>} */
    private static RequiredArgumentBuilder<CommandSourceStack, String> moveScopes(RequiredArgumentBuilder<CommandSourceStack, String> id) {
        for (ConfigScope scope : ConfigScope.values()) {
            id.then(Commands.literal(scope.id()).executes(context -> moveListenerScope(context.getSource(), StringArgumentType.getString(context, "id"), scope)));
        }
        return id;
    }

    /** @param only the scope to list, or null for the listeners in effect */
    private static int listListeners(CommandSourceStack source, @Nullable ConfigScope only) {
        ListenerRegistry listeners = ServerRecorder.get().listeners();
        Map<String, ListenerRegistry.Entry> entries;
        if (only == null) {
            entries = listeners.merged();
        } else {
            entries = listeners.entries(only);
        }
        if (entries.isEmpty()) {
            source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.list.empty"), false);
            return 0;
        }
        for (Map.Entry<String, ListenerRegistry.Entry> entry : entries.entrySet()) {
            String scopeId;
            if (only == null) {
                scopeId = Objects.requireNonNull(listeners.scopeOf(entry.getKey())).id();
            } else {
                scopeId = only.id();
            }
            Component state = listenerState(entry.getValue());
            source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.list.entry", entry.getKey(), entry.getValue().definition().type(), scopeId, state), false);
        }
        return entries.size();
    }

    private static int listenerInfo(CommandSourceStack source, String id) {
        ListenerRegistry listeners = ServerRecorder.get().listeners();
        ConfigScope scope = listeners.scopeOf(id);
        ListenerRegistry.Entry entry = listeners.get(id);
        if (scope == null || entry == null) {
            source.sendFailure(Messages.translatable("jukebox.command.listener.unknown", id));
            return 0;
        }
        Component state = listenerState(entry);
        switch (entry.definition()) {
            case ListenerDefinition.Player player -> {
                ServerPlayer online = source.getServer().getPlayerList().getPlayer(player.uuid());
                Component name;
                if (online != null) {
                    name = Component.literal(online.getGameProfile().name());
                } else {
                    name = Messages.translatable("jukebox.command.listener.offline");
                }
                source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.info.player", id, name, player.uuid().toString(), scope.id(), state), false);
            }
            case ListenerDefinition.Position position -> source.sendSuccess(() -> Messages.translatable(
                    "jukebox.command.listener.info.pos",
                    id,
                    position.x() + " " + position.y() + " " + position.z(),
                    position.yaw() + " " + position.pitch(),
                    position.dimension(),
                    scope.id(),
                    state
            ), false);
        }
        return 1;
    }

    private static Component listenerState(ListenerRegistry.Entry entry) {
        if (entry.enabled()) {
            return Messages.translatable("jukebox.command.listener.state.enabled");
        } else {
            return Messages.translatable("jukebox.command.listener.state.disabled");
        }
    }

    private static int addPosition(CommandContext<CommandSourceStack> context, Vec2 rotation, ServerLevel level, ConfigScope scope) throws CommandSyntaxException {
        return addListener(
                context.getSource(),
                StringArgumentType.getString(context, "id"),
                position(level.dimension().identifier().toString(), Vec3Argument.getVec3(context, "pos"), rotation),
                scope
        );
    }

    /** @param rotation {@code x} is the pitch, clamped like {@code Entity#setXRot}, {@code y} is the yaw */
    private static ListenerDefinition.Position position(String dimension, Vec3 pos, Vec2 rotation) {
        return new ListenerDefinition.Position(dimension, pos.x, pos.y, pos.z, rotation.y, Mth.clamp(rotation.x, -90.0f, 90.0f));
    }

    /**
     * Writes a change of {@code id} to the file of {@code scope}, if it has one.
     * @param entry the new entry, or null to remove it
     * @return false, after telling {@code source}, if the file could not be written
     */
    private static boolean writeListener(CommandSourceStack source, ServerRecorder recorder, ConfigScope scope, String id, ListenerRegistry.@Nullable Entry entry) {
        if (scope == ConfigScope.FLASH) {
            return true;
        }
        Path file = recorder.listenerFile(scope);
        try {
            ListenerConfig.put(file, null, id, entry);
            return true;
        } catch (IOException | RuntimeException e) {
            JukeboxMod.LOGGER.error("Could not write listener {} to {}", id, file, e);
            source.sendFailure(Messages.translatable("jukebox.command.listener.write_failed", file.getFileName().toString(), String.valueOf(e.getMessage())));
            return false;
        }
    }

    private static int addListener(CommandSourceStack source, String id, ListenerDefinition definition, ConfigScope scope) {
        ServerRecorder recorder = ServerRecorder.get();
        ListenerRegistry listeners = recorder.listeners();
        if (!ListenerRegistry.isValidId(id)) {
            source.sendFailure(Messages.translatable("jukebox.command.listener.invalid_id", id));
            return 0;
        }
        if (listeners.get(scope, id) != null) {
            source.sendFailure(Messages.translatable("jukebox.command.listener.exists", id, scope.id()));
            return 0;
        }
        ListenerRegistry.Entry entry = new ListenerRegistry.Entry(definition, true);
        if (!writeListener(source, recorder, scope, id, entry)) {
            return 0;
        }
        listeners.put(scope, id, entry);
        source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.added", id, scope.id()), true);
        sendShadowed(source, listeners, id, scope);
        return 1;
    }

    /** Removes the listener in effect; one of a lower scope with the same id then takes its place. */
    private static int removeListener(CommandSourceStack source, String id) {
        ServerRecorder recorder = ServerRecorder.get();
        ListenerRegistry listeners = recorder.listeners();
        ConfigScope scope = listeners.scopeOf(id);
        if (scope == null) {
            source.sendFailure(Messages.translatable("jukebox.command.listener.unknown", id));
            return 0;
        }
        if (!writeListener(source, recorder, scope, id, null)) {
            return 0;
        }
        listeners.remove(scope, id);
        source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.removed", id, scope.id()), true);
        sendShadowed(source, listeners, id, scope);
        return 1;
    }

    private static int setListenerEnabled(CommandSourceStack source, String id, boolean enabled) {
        ServerRecorder recorder = ServerRecorder.get();
        ListenerRegistry listeners = recorder.listeners();
        ConfigScope scope = listeners.scopeOf(id);
        ListenerRegistry.Entry entry = listeners.get(id);
        if (scope == null || entry == null) {
            source.sendFailure(Messages.translatable("jukebox.command.listener.unknown", id));
            return 0;
        }
        ListenerRegistry.Entry changed = entry.withEnabled(enabled);
        if (!writeListener(source, recorder, scope, id, changed)) {
            return 0;
        }
        listeners.put(scope, id, changed);
        if (enabled) {
            source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.enabled", id), true);
        } else {
            source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.disabled", id), true);
        }
        return 1;
    }

    /** @param rotation the new rotation, or null to keep the current one */
    private static int moveListener(CommandSourceStack source, String id, Vec3 pos, @Nullable Vec2 rotation) {
        ServerRecorder recorder = ServerRecorder.get();
        ListenerRegistry listeners = recorder.listeners();
        ConfigScope scope = listeners.scopeOf(id);
        ListenerRegistry.Entry entry = listeners.get(id);
        if (scope == null || entry == null) {
            source.sendFailure(Messages.translatable("jukebox.command.listener.unknown", id));
            return 0;
        }
        if (!(entry.definition() instanceof ListenerDefinition.Position current)) {
            source.sendFailure(Messages.translatable("jukebox.command.listener.not_position", id));
            return 0;
        }
        if (rotation == null) {
            rotation = new Vec2(current.pitch(), current.yaw());
        }
        ListenerRegistry.Entry moved = entry.withDefinition(position(current.dimension(), pos, rotation));
        if (!writeListener(source, recorder, scope, id, moved)) {
            return 0;
        }
        listeners.put(scope, id, moved);
        source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.moved", id), true);
        return 1;
    }

    /** Moves the listener in effect to {@code to}, replacing one with the same id there. */
    private static int moveListenerScope(CommandSourceStack source, String id, ConfigScope to) {
        ServerRecorder recorder = ServerRecorder.get();
        ListenerRegistry listeners = recorder.listeners();
        ConfigScope from = listeners.scopeOf(id);
        ListenerRegistry.Entry entry = listeners.get(id);
        if (from == null || entry == null) {
            source.sendFailure(Messages.translatable("jukebox.command.listener.unknown", id));
            return 0;
        }
        if (from == to) {
            source.sendFailure(Messages.translatable("jukebox.command.listener.scope.same", id, to.id()));
            return 0;
        }
        if (!writeListener(source, recorder, to, id, entry)) {
            return 0;
        }
        listeners.put(to, id, entry);
        if (!writeListener(source, recorder, from, id, null)) {
            return 0;
        }
        listeners.remove(from, id);
        source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.scope.moved", id, from.id(), to.id()), true);
        sendShadowed(source, listeners, id, to);
        return 1;
    }

    /** Tells when the listener {@code id} in effect is not the one of {@code scope} that was just changed. */
    private static void sendShadowed(CommandSourceStack source, ListenerRegistry listeners, String id, ConfigScope scope) {
        ConfigScope effective = listeners.scopeOf(id);
        if (effective != null && effective != scope) {
            source.sendSuccess(() -> Messages.translatable("jukebox.command.listener.effective", id, effective.id()).withStyle(ChatFormatting.YELLOW), false);
        }
    }

    /** Names that need quotes, like the default {@code New World_...}, also match without the opening quote. */
    private static CompletableFuture<Suggestions> suggestDiscs(SuggestionsBuilder builder, String... extensions) {
        TreeSet<String> names = new TreeSet<>();
        try {
            for (String extension : extensions) {
                names.addAll(ServerRecorder.get().discNames(extension));
            }
        } catch (IOException e) {
            JukeboxMod.LOGGER.warn("Could not list the discs", e);
        }
        String remaining = builder.getRemainingLowerCase();
        for (String name : names) {
            String escaped = StringArgumentType.escapeIfRequired(name);
            if (name.toLowerCase(Locale.ROOT).startsWith(remaining) || escaped.toLowerCase(Locale.ROOT).startsWith(remaining)) {
                builder.suggest(escaped);
            }
        }
        return builder.buildFuture();
    }

    private static int listDiscs(CommandSourceStack source) {
        ServerRecorder recorder = ServerRecorder.get();
        List<String> names;
        try {
            names = recorder.discNames(ServerRecorder.DISC_EXTENSION);
        } catch (IOException e) {
            JukeboxMod.LOGGER.error("Could not list the discs", e);
            source.sendFailure(Messages.translatable("jukebox.command.disc.list.failed", e.getMessage()));
            return 0;
        }
        if (names.isEmpty()) {
            source.sendSuccess(() -> Messages.translatable("jukebox.command.disc.list.empty"), false);
            return 0;
        }
        for (String name : names) {
            try {
                Header header = DiscContainer.readHeader(recorder.discPath(name, ServerRecorder.DISC_EXTENSION));
                source.sendSuccess(() -> Messages.translatable("jukebox.command.disc.list.entry", name, header.durationTicks(), header.stats().sounds()), false);
            } catch (IOException | RuntimeException e) {
                JukeboxMod.LOGGER.warn("Could not read {}", name, e);
                source.sendSuccess(() -> Messages.translatable("jukebox.command.disc.list.unreadable", name), false);
            }
        }
        return names.size();
    }

    private static int discInfo(CommandSourceStack source, String name) {
        Path disc = existingDisc(source, name, ServerRecorder.DISC_EXTENSION);
        if (disc == null) {
            return 0;
        }
        Header header;
        try {
            header = DiscContainer.readHeader(disc);
        } catch (IOException | RuntimeException e) {
            JukeboxMod.LOGGER.error("Could not read {}", disc, e);
            source.sendFailure(Messages.translatable("jukebox.command.disc.failed", name, e.getMessage()));
            return 0;
        }
        source.sendSuccess(() -> Messages.translatable(
                "jukebox.command.disc.info.content",
                name,
                header.durationTicks(),
                header.stats().ticksRecorded(),
                header.stats().sounds(),
                header.stats().uniqueSounds()
        ), false);
        source.sendSuccess(() -> Messages.translatable(
                "jukebox.command.disc.info.origin",
                header.world(),
                header.created().toString(),
                header.source(),
                header.mcVersion(),
                header.modVersion()
        ), false);
        return 1;
    }

    private static int deleteDisc(CommandSourceStack source, String name) {
        Path disc = existingDisc(source, name, ServerRecorder.DISC_EXTENSION);
        if (disc == null) {
            return 0;
        }
        try {
            Files.delete(disc);
        } catch (IOException e) {
            JukeboxMod.LOGGER.error("Could not delete {}", disc, e);
            source.sendFailure(Messages.translatable("jukebox.command.disc.failed", name, e.getMessage()));
            return 0;
        }
        source.sendSuccess(() -> Messages.translatable("jukebox.command.disc.deleted", disc.getFileName().toString()), true);
        return 1;
    }

    /** @param toJson {@code <name>.disc} to {@code <name>.disc.json} if true, the other way around if false */
    private static int convertDisc(CommandSourceStack source, String name, boolean toJson) {
        ServerRecorder recorder = ServerRecorder.get();
        String fromExtension;
        String toExtension;
        if (toJson) {
            fromExtension = ServerRecorder.DISC_EXTENSION;
            toExtension = ServerRecorder.DISC_JSON_EXTENSION;
        } else {
            fromExtension = ServerRecorder.DISC_JSON_EXTENSION;
            toExtension = ServerRecorder.DISC_EXTENSION;
        }
        Path from = existingDisc(source, name, fromExtension);
        if (from == null) {
            return 0;
        }
        ServerRecorder.Status status = recorder.status();
        if (!toJson && status != null && status.name().equals(name)) {
            // stop() would then find its .disc already there
            source.sendFailure(Messages.translatable("jukebox.command.disc.recording", name));
            return 0;
        }

        Path to = recorder.discPath(name, toExtension);
        try {
            if (toJson) {
                DiscContainer.toJson(from, to);
            } else {
                DiscContainer.fromJson(from, to, recorder.config().storage().codec());
            }
        } catch (FileAlreadyExistsException e) {
            source.sendFailure(Messages.translatable("jukebox.command.disc.exists", to.getFileName().toString()));
            return 0;
        } catch (IOException | RuntimeException e) {
            JukeboxMod.LOGGER.error("Could not convert {}", from, e);
            source.sendFailure(Messages.translatable("jukebox.command.disc.failed", name, e.getMessage()));
            return 0;
        }
        source.sendSuccess(() -> Messages.translatable("jukebox.command.disc.converted", to.getFileName().toString()), true);
        return 1;
    }

    /** The existing {@code <name><extension>}, or null after telling {@code source} there is none. */
    private static @Nullable Path existingDisc(CommandSourceStack source, String name, String extension) {
        Path disc;
        try {
            disc = ServerRecorder.get().discPath(name, extension);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Messages.translatable("jukebox.command.disc.unknown", name + extension));
            return null;
        }
        if (!Files.isRegularFile(disc)) {
            source.sendFailure(Messages.translatable("jukebox.command.disc.unknown", name + extension));
            return null;
        }
        return disc;
    }
}
