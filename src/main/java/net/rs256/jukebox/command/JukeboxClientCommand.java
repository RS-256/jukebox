package net.rs256.jukebox.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.sounds.SoundSource;
import net.rs256.jukebox.JukeboxMod;
import net.rs256.jukebox.audio.WavFormat;
import net.rs256.jukebox.client.ClientDiscs;
import net.rs256.jukebox.client.ExportJob;
import net.rs256.jukebox.client.LoopbackHost;
import net.rs256.jukebox.client.RenderScheduler;
import net.rs256.jukebox.disc.DiscContainer;
import net.rs256.jukebox.disc.Header;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * {@code /cjukebox}, run by the client alone.
 * <p>
 * {@code disc export <disc> [options...]} reads its options like {@code /execute}: every option value redirects
 * back to {@code <disc>}, whose children are the options, so they come in any order and any number, the last one
 * of a kind winning. What was read so far travels in an {@link ExportOptionSource}.
 * Without {@code listener <id>} the disc's own choice is used, see {@link RenderScheduler#defaultListener}.
 */
public final class JukeboxClientCommand {
    private static final Map<String, WavFormat> FORMATS = new LinkedHashMap<>();
    private static final Map<String, Integer> CHANNELS = new LinkedHashMap<>();

    static {
        FORMATS.put("f32", WavFormat.PCM_F32);
        FORMATS.put("i32", WavFormat.PCM_I32);
        FORMATS.put("i24", WavFormat.PCM_I24);
        FORMATS.put("i16", WavFormat.PCM_I16);
        FORMATS.put("u8", WavFormat.PCM_U8);
        CHANNELS.put("mono", 1);
        CHANNELS.put("stereo", 2);
    }

    /** Names that need quotes, like the default {@code New World_...}, also match without the opening quote. */
    private static final SuggestionProvider<FabricClientCommandSource> DISCS = (context, builder) -> {
        String remaining = builder.getRemainingLowerCase();
        for (String name : ClientDiscs.names()) {
            String escaped = StringArgumentType.escapeIfRequired(name);
            if (name.toLowerCase(Locale.ROOT).startsWith(remaining) || escaped.toLowerCase(Locale.ROOT).startsWith(remaining)) {
                builder.suggest(escaped);
            }
        }
        return builder.buildFuture();
    };

    /**
     * From the header; a disc from before 0.2.0 has none to offer. Suggestions get the context of the first
     * segment even after a redirect, so {@code <disc>} is there.
     */
    private static final SuggestionProvider<FabricClientCommandSource> LISTENERS = (context, builder) -> {
        Path disc = ClientDiscs.find(StringArgumentType.getString(context, "disc"));
        if (disc != null) {
            try {
                for (Header.Listener listener : DiscContainer.readHeader(disc).listeners()) {
                    if (listener.id().startsWith(builder.getRemainingLowerCase())) {
                        builder.suggest(listener.id());
                    }
                }
            } catch (IOException | RuntimeException e) {
                // nothing to suggest from a disc that cannot be read
            }
        }
        return builder.buildFuture();
    };

    private JukeboxClientCommand() {
    }

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        ArgumentCommandNode<FabricClientCommandSource, String> disc = ClientCommandManager.argument("disc", StringArgumentType.string())
                .suggests(DISCS)
                .executes(context -> export(context.getSource(), options(context)))
                .build();
        disc.addChild(option(disc, "listener", StringArgumentType.word(), LISTENERS,
                (options, context) -> options.withListener(StringArgumentType.getString(context, "value"))));
        disc.addChild(option(disc, "rate", IntegerArgumentType.integer(8000, 192000), null,
                (options, context) -> options.withSampleRate(IntegerArgumentType.getInteger(context, "value"))));
        disc.addChild(choice(disc, "format", FORMATS, ExportOptions::withFormat));
        disc.addChild(choice(disc, "channels", CHANNELS, ExportOptions::withChannels));
        LiteralCommandNode<FabricClientCommandSource> volume = ClientCommandManager.literal("volume").build();
        for (SoundSource category : SoundSource.values()) {
            volume.addChild(option(disc, category.getName(), FloatArgumentType.floatArg(0.0f, 1.0f), null,
                    (options, context) -> options.withVolume(category, FloatArgumentType.getFloat(context, "value"))));
        }
        disc.addChild(volume);
        disc.addChild(option(disc, "tail", IntegerArgumentType.integer(0, 600000), null,
                (options, context) -> options.withTailMaxMs(IntegerArgumentType.getInteger(context, "value"))));
        disc.addChild(option(disc, "range-filter", BoolArgumentType.bool(), null,
                (options, context) -> options.withApplyRangeFilter(BoolArgumentType.getBool(context, "value"))));
        disc.addChild(option(disc, "out", StringArgumentType.string(), null,
                (options, context) -> options.withOut(StringArgumentType.getString(context, "value"))));

        dispatcher.register(ClientCommandManager.literal("c" + JukeboxMod.MOD_ID)
                .then(ClientCommandManager.literal("disc")
                        .then(ClientCommandManager.literal("export")
                                .then(disc)
                        )
                )
        );
    }

    /** {@code <name> <value>}: runs, or goes on with the next option. */
    private static <T> LiteralCommandNode<FabricClientCommandSource> option(
            ArgumentCommandNode<FabricClientCommandSource, String> disc,
            String name,
            ArgumentType<T> type,
            @Nullable SuggestionProvider<FabricClientCommandSource> suggestions,
            BiFunction<ExportOptions, CommandContext<FabricClientCommandSource>, ExportOptions> apply
    ) {
        return ClientCommandManager.literal(name)
                .then(ClientCommandManager.argument("value", type)
                        .suggests(suggestions)
                        .executes(context -> export(context.getSource(), apply.apply(options(context), context)))
                        .redirect(disc, context -> source(context, apply.apply(options(context), context)))
                )
                .build();
    }

    /** {@code <name> <one of choices>} */
    private static <T> LiteralCommandNode<FabricClientCommandSource> choice(
            ArgumentCommandNode<FabricClientCommandSource, String> disc,
            String name,
            Map<String, T> choices,
            BiFunction<ExportOptions, T, ExportOptions> apply
    ) {
        LiteralCommandNode<FabricClientCommandSource> node = ClientCommandManager.literal(name).build();
        for (Map.Entry<String, T> choice : choices.entrySet()) {
            node.addChild(ClientCommandManager.literal(choice.getKey())
                    .executes(context -> export(context.getSource(), apply.apply(options(context), choice.getValue())))
                    .redirect(disc, context -> source(context, apply.apply(options(context), choice.getValue())))
                    .build());
        }
        return node;
    }

    /** Before the first redirect {@code <disc>} is in the context, after it in the source. */
    private static ExportOptions options(CommandContext<FabricClientCommandSource> context) {
        if (context.getSource() instanceof ExportOptionSource source) {
            return source.options();
        }
        return ExportOptions.of(StringArgumentType.getString(context, "disc"));
    }

    private static ExportOptionSource source(CommandContext<FabricClientCommandSource> context, ExportOptions options) {
        if (context.getSource() instanceof ExportOptionSource source) {
            return source.with(options);
        }
        return new ExportOptionSource(context.getSource(), options);
    }

    private static int export(FabricClientCommandSource source, ExportOptions options) {
        String name = options.disc();
        if (ExportJob.isRunning()) {
            source.sendError(Messages.translatable("jukebox.command.export.running"));
            return 0;
        }
        Path disc = ClientDiscs.find(name);
        if (disc == null) {
            source.sendError(Messages.translatable("jukebox.command.disc.unknown", name + ".disc"));
            return 0;
        }
        if (!LoopbackHost.isFormatSupported(options.sampleRate(), options.channels())) {
            source.sendError(Messages.translatable("jukebox.command.export.unsupported", options.sampleRate(), options.channels()));
            return 0;
        }
        String listener = options.listener();
        if (listener == null) {
            try {
                listener = RenderScheduler.defaultListener(disc, source.getClient().getUser().getProfileId());
            } catch (IOException | RuntimeException e) {
                JukeboxMod.LOGGER.error("Could not read {}", disc, e);
                source.sendError(Messages.translatable("jukebox.command.disc.failed", name, String.valueOf(e.getMessage())));
                return 0;
            }
            if (listener == null) {
                source.sendError(Messages.translatable("jukebox.command.export.no_listener", name));
                return 0;
            }
        }
        String fileName = options.fileName(listener);
        Path wav = ClientDiscs.resolve(ClientDiscs.exportDir(), fileName);
        if (wav == null) {
            source.sendError(Messages.translatable("jukebox.command.export.invalid_out", fileName));
            return 0;
        }
        if (Files.exists(wav)) {
            source.sendError(Messages.translatable("jukebox.command.disc.exists", wav.getFileName().toString()));
            return 0;
        }

        RenderScheduler.Settings settings = options.settings();
        RenderScheduler scheduler;
        try {
            scheduler = RenderScheduler.open(source.getClient().getSoundManager(), source.getClient().options, disc, listener, wav, settings);
        } catch (IOException | RuntimeException e) {
            JukeboxMod.LOGGER.error("Could not start exporting {}", disc, e);
            source.sendError(Messages.translatable("jukebox.export.failed", wav.getFileName().toString(), String.valueOf(e.getMessage())));
            return 0;
        }
        ExportJob.start(scheduler, wav);
        source.sendFeedback(Messages.translatable(
                "jukebox.command.export.started",
                name,
                listener,
                wav.getFileName().toString(),
                settings.sampleRate(),
                name(CHANNELS, settings.channels()),
                name(FORMATS, settings.format())
        ));
        return 1;
    }

    private static <T> String name(Map<String, T> choices, T value) {
        for (Map.Entry<String, T> choice : choices.entrySet()) {
            if (choice.getValue().equals(value)) {
                return choice.getKey();
            }
        }
        return String.valueOf(value);
    }
}
