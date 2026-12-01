package net.rs256.jukebox.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.rs256.jukebox.JukeboxMod;
import net.rs256.jukebox.audio.WavFormat;
import net.rs256.jukebox.client.ClientDiscs;
import net.rs256.jukebox.client.ExportJob;
import net.rs256.jukebox.client.RenderScheduler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /cjukebox}, run by the client alone.
 * <p>
 * {@code disc export <disc>} renders with {@link RenderScheduler.Settings#DEFAULT} for the disc's own choice of
 * listener, see {@link RenderScheduler#defaultListener}.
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

    private JukeboxClientCommand() {
    }

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(ClientCommandManager.literal("c" + JukeboxMod.MOD_ID)
                .then(ClientCommandManager.literal("disc")
                        .then(ClientCommandManager.literal("export")
                                .then(ClientCommandManager.argument("disc", StringArgumentType.string())
                                        .suggests(DISCS)
                                        .executes(context -> export(context.getSource(), StringArgumentType.getString(context, "disc")))
                                )
                        )
                )
        );
    }

    private static int export(FabricClientCommandSource source, String name) {
        if (ExportJob.isRunning()) {
            source.sendError(Messages.translatable("jukebox.command.export.running"));
            return 0;
        }
        Path disc = ClientDiscs.find(name);
        if (disc == null) {
            source.sendError(Messages.translatable("jukebox.command.disc.unknown", name + ".disc"));
            return 0;
        }
        String listener;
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
        String fileName = name + "_" + listener + ".wav";
        Path wav = ClientDiscs.resolve(ClientDiscs.exportDir(), fileName);
        if (wav == null) {
            source.sendError(Messages.translatable("jukebox.command.export.invalid_out", fileName));
            return 0;
        }
        if (Files.exists(wav)) {
            source.sendError(Messages.translatable("jukebox.command.disc.exists", wav.getFileName().toString()));
            return 0;
        }

        RenderScheduler.Settings settings = RenderScheduler.Settings.DEFAULT;
        RenderScheduler scheduler;
        try {
            scheduler = RenderScheduler.open(source.getClient().getSoundManager(), disc, listener, wav, settings);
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
