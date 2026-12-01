package net.rs256.jukebox.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.level.storage.LevelResource;
import net.rs256.jukebox.server.ServerRecorder;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Where the client finds discs and writes exports: {@code .minecraft/jukebox/discs/}, and in singleplayer also
 * the discs of the open world, so a recording made there needs no copying. The first directory wins on a name.
 */
public final class ClientDiscs {
    private ClientDiscs() {
    }

    public static Path exportDir() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("jukebox").resolve("exports").normalize();
    }

    public static List<Path> discDirs() {
        List<Path> dirs = new ArrayList<>();
        Minecraft minecraft = Minecraft.getInstance();
        dirs.add(minecraft.gameDirectory.toPath().resolve("jukebox").resolve("discs").normalize());
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server != null) {
            dirs.add(server.getWorldPath(LevelResource.ROOT).resolve("jukebox").resolve("discs").normalize());
        }
        return dirs;
    }

    /** The {@code <name>.disc} found first, or null. */
    public static @Nullable Path find(String name) {
        for (Path dir : discDirs()) {
            Path disc = resolve(dir, name + ServerRecorder.DISC_EXTENSION);
            if (disc != null && Files.isRegularFile(disc)) {
                return disc;
            }
        }
        return null;
    }

    /** Names of every {@code .disc} in {@link #discDirs()}, sorted. */
    public static TreeSet<String> names() {
        TreeSet<String> names = new TreeSet<>();
        for (Path dir : discDirs()) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.list(dir)) {
                files.map(file -> file.getFileName().toString())
                        .filter(file -> file.length() > ServerRecorder.DISC_EXTENSION.length() && file.endsWith(ServerRecorder.DISC_EXTENSION))
                        .map(file -> file.substring(0, file.length() - ServerRecorder.DISC_EXTENSION.length()))
                        .forEach(names::add);
            } catch (IOException e) {
                // a directory that cannot be listed adds nothing
            }
        }
        return names;
    }

    /** {@code dir/fileName}, or null when {@code fileName} is not a plain file name. */
    public static @Nullable Path resolve(Path dir, String fileName) {
        Path path;
        try {
            path = dir.resolve(fileName).normalize();
        } catch (InvalidPathException e) {
            return null;
        }
        if (fileName.isEmpty() || !dir.equals(path.getParent())) {
            return null;
        }
        return path;
    }
}
