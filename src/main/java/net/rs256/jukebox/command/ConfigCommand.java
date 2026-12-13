package net.rs256.jukebox.command;

import com.google.gson.JsonElement;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.rs256.jukebox.JukeboxMod;
import net.rs256.jukebox.config.ConfigException;
import net.rs256.jukebox.config.ConfigKeys;
import net.rs256.jukebox.config.ConfigLayers;
import net.rs256.jukebox.config.ConfigScope;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/**
 * {@code config} of {@code /jukebox} and {@code /cjukebox}, the same tree over the {@link ConfigLayers} of each:
 * <pre>
 * config reload
 * config show [merged|global|local|flash]
 * config get &lt;key&gt;
 * config set [global|local|flash] &lt;key&gt; &lt;value&gt;   (flash without a scope)
 * config reset [global|local|flash] &lt;key&gt;
 * config save &lt;global|local&gt;                     (moves the flash values there)
 * </pre>
 */
public final class ConfigCommand {
    private ConfigCommand() {
    }

    /** What the tree needs from the side it runs on. */
    public interface Side<S> {
        ConfigLayers layers(S source);

        /** Reads the files again. @return the number of warnings */
        int reload(S source);

        void feedback(S source, Component message);

        void failure(S source, Component message);
    }

    public static <S> LiteralArgumentBuilder<S> tree(Side<S> side) {
        SuggestionProvider<S> keys = (context, builder) -> SharedSuggestionProvider.suggest(ConfigKeys.COMMAND_KEYS, builder);
        SuggestionProvider<S> values = (context, builder) -> SharedSuggestionProvider.suggest(ConfigKeys.examples(StringArgumentType.getString(context, "key")), builder);

        LiteralArgumentBuilder<S> show = LiteralArgumentBuilder.<S>literal("show")
                .executes(context -> show(side, context.getSource(), null))
                .then(LiteralArgumentBuilder.<S>literal("merged").executes(context -> show(side, context.getSource(), null)));
        LiteralArgumentBuilder<S> set = LiteralArgumentBuilder.<S>literal("set")
                .then(setKey(side, ConfigScope.FLASH, keys, values));
        LiteralArgumentBuilder<S> reset = LiteralArgumentBuilder.<S>literal("reset")
                .then(resetKey(side, ConfigScope.FLASH, keys));
        LiteralArgumentBuilder<S> save = LiteralArgumentBuilder.literal("save");
        for (ConfigScope scope : ConfigScope.values()) {
            show.then(LiteralArgumentBuilder.<S>literal(scope.id()).executes(context -> show(side, context.getSource(), scope)));
            set.then(LiteralArgumentBuilder.<S>literal(scope.id()).then(setKey(side, scope, keys, values)));
            reset.then(LiteralArgumentBuilder.<S>literal(scope.id()).then(resetKey(side, scope, keys)));
            if (scope != ConfigScope.FLASH) {
                save.then(LiteralArgumentBuilder.<S>literal(scope.id()).executes(context -> save(side, context.getSource(), scope)));
            }
        }
        return LiteralArgumentBuilder.<S>literal("config")
                .then(LiteralArgumentBuilder.<S>literal("reload").executes(context -> reload(side, context.getSource())))
                .then(show)
                .then(LiteralArgumentBuilder.<S>literal("get")
                        .then(RequiredArgumentBuilder.<S, String>argument("key", StringArgumentType.word())
                                .suggests(keys)
                                .executes(context -> get(side, context.getSource(), StringArgumentType.getString(context, "key")))
                        )
                )
                .then(set)
                .then(reset)
                .then(save);
    }

    private static <S> RequiredArgumentBuilder<S, String> setKey(Side<S> side, ConfigScope scope, SuggestionProvider<S> keys, SuggestionProvider<S> values) {
        return RequiredArgumentBuilder.<S, String>argument("key", StringArgumentType.word())
                .suggests(keys)
                .then(RequiredArgumentBuilder.<S, String>argument("value", StringArgumentType.greedyString())
                        .suggests(values)
                        .executes(context -> set(side, context, scope))
                );
    }

    private static <S> RequiredArgumentBuilder<S, String> resetKey(Side<S> side, ConfigScope scope, SuggestionProvider<S> keys) {
        return RequiredArgumentBuilder.<S, String>argument("key", StringArgumentType.word())
                .suggests(keys)
                .executes(context -> reset(side, context.getSource(), scope, StringArgumentType.getString(context, "key")));
    }

    private static <S> int reload(Side<S> side, S source) {
        int warnings = side.reload(source);
        side.feedback(source, Messages.translatable("jukebox.command.config.reload", warnings));
        return 1;
    }

    /** @param only the scope to show, or null for every key in effect and where it comes from */
    private static <S> int show(Side<S> side, S source, @Nullable ConfigScope only) {
        ConfigLayers layers = side.layers(source);
        if (only == null) {
            for (String key : ConfigKeys.LEAVES) {
                side.feedback(source, Messages.translatable("jukebox.command.config.entry", key, layers.value(key).toString(), sourceName(layers.source(key))));
            }
            return ConfigKeys.LEAVES.size();
        }
        Map<String, JsonElement> leaves = layers.leaves(only);
        if (leaves.isEmpty()) {
            side.feedback(source, Messages.translatable("jukebox.command.config.empty", only.id()));
            return 0;
        }
        for (Map.Entry<String, JsonElement> leaf : leaves.entrySet()) {
            side.feedback(source, Messages.translatable("jukebox.command.config.scope_entry", leaf.getKey(), leaf.getValue().toString()));
        }
        return leaves.size();
    }

    private static <S> int get(Side<S> side, S source, String key) {
        ConfigLayers layers = side.layers(source);
        SoundSource category = ConfigKeys.category(key);
        String value;
        String from;
        if (category != null) {
            Map<SoundSource, Float> volumes = layers.effective().export().volumes();
            if (volumes != null && volumes.containsKey(category)) {
                value = String.valueOf(volumes.get(category));
            } else {
                value = "null";
            }
            from = sourceName(layers.source(ConfigKeys.VOLUMES));
        } else if (ConfigKeys.LEAVES.contains(key)) {
            value = layers.value(key).toString();
            from = sourceName(layers.source(key));
        } else {
            side.failure(source, Messages.translatable("jukebox.command.config.unknown_key", key));
            return 0;
        }
        side.feedback(source, Messages.translatable("jukebox.command.config.entry", key, value, from));
        return 1;
    }

    private static <S> int set(Side<S> side, CommandContext<S> context, ConfigScope scope) {
        S source = context.getSource();
        String key = StringArgumentType.getString(context, "key");
        JsonElement value = ConfigKeys.parseValue(StringArgumentType.getString(context, "value"));
        ConfigLayers layers = side.layers(source);
        try {
            layers.set(scope, key, value);
        } catch (ConfigException e) {
            side.failure(source, Messages.translatable("jukebox.command.config.invalid", e.getMessage()));
            return 0;
        } catch (IOException e) {
            writeFailed(side, source, layers, scope, e);
            return 0;
        }
        side.feedback(source, Messages.translatable("jukebox.command.config.set", key, value.toString(), scope.id()));
        return 1;
    }

    private static <S> int reset(Side<S> side, S source, ConfigScope scope, String key) {
        ConfigLayers layers = side.layers(source);
        boolean removed;
        try {
            removed = layers.reset(scope, key);
        } catch (ConfigException e) {
            side.failure(source, Messages.translatable("jukebox.command.config.invalid", e.getMessage()));
            return 0;
        } catch (IOException e) {
            writeFailed(side, source, layers, scope, e);
            return 0;
        }
        if (!removed) {
            side.failure(source, Messages.translatable("jukebox.command.config.not_set", key, scope.id()));
            return 0;
        }
        side.feedback(source, Messages.translatable("jukebox.command.config.reset", key, scope.id()));
        return 1;
    }

    private static <S> int save(Side<S> side, S source, ConfigScope scope) {
        ConfigLayers layers = side.layers(source);
        int saved;
        try {
            saved = layers.save(scope);
        } catch (ConfigException e) {
            side.failure(source, Messages.translatable("jukebox.command.config.invalid", e.getMessage()));
            return 0;
        } catch (IOException e) {
            writeFailed(side, source, layers, scope, e);
            return 0;
        }
        if (saved == 0) {
            side.failure(source, Messages.translatable("jukebox.command.config.empty", ConfigScope.FLASH.id()));
            return 0;
        }
        side.feedback(source, Messages.translatable("jukebox.command.config.saved", saved, scope.id()));
        return saved;
    }

    private static <S> void writeFailed(Side<S> side, S source, ConfigLayers layers, ConfigScope scope, IOException e) {
        Path file = layers.file(scope);
        JukeboxMod.LOGGER.error("Could not write the {} config {}", scope.id(), file, e);
        String name;
        if (file == null) {
            name = scope.id();
        } else {
            name = file.getFileName().toString();
        }
        side.failure(source, Messages.translatable("jukebox.command.config.write_failed", name, String.valueOf(e.getMessage())));
    }

    private static String sourceName(@Nullable ConfigScope scope) {
        if (scope == null) {
            return "default";
        }
        return scope.id();
    }
}
