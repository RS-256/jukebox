package net.rs256.jukebox.command;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Carries the {@link ExportOptions} read so far through the redirects of {@code /cjukebox disc export}, the way
 * {@code /execute} carries its state in the source. Everything else goes to the source it wraps.
 */
public final class ExportOptionSource implements FabricClientCommandSource {
    private final FabricClientCommandSource source;
    private final ExportOptions options;

    public ExportOptionSource(FabricClientCommandSource source, ExportOptions options) {
        this.source = source;
        this.options = options;
    }

    public ExportOptions options() {
        return this.options;
    }

    public ExportOptionSource with(ExportOptions options) {
        return new ExportOptionSource(this.source, options);
    }

    @Override
    public void sendFeedback(Component message) {
        this.source.sendFeedback(message);
    }

    @Override
    public void sendError(Component message) {
        this.source.sendError(message);
    }

    @Override
    public Minecraft getClient() {
        return this.source.getClient();
    }

    @Override
    public LocalPlayer getPlayer() {
        return this.source.getPlayer();
    }

    @Override
    public Entity getEntity() {
        return this.source.getEntity();
    }

    @Override
    public Vec3 getPosition() {
        return this.source.getPosition();
    }

    @Override
    public Vec2 getRotation() {
        return this.source.getRotation();
    }

    @Override
    public ClientLevel getWorld() {
        return this.source.getWorld();
    }

    @Override
    public @Nullable Object getMeta(String key) {
        return this.source.getMeta(key);
    }

    @Override
    public Collection<String> getOnlinePlayerNames() {
        return this.source.getOnlinePlayerNames();
    }

    @Override
    public Collection<String> getCustomTabSugggestions() {
        return this.source.getCustomTabSugggestions();
    }

    @Override
    public Collection<String> getSelectedEntities() {
        return this.source.getSelectedEntities();
    }

    @Override
    public Collection<String> getAllTeams() {
        return this.source.getAllTeams();
    }

    @Override
    public Stream<Identifier> getAvailableSounds() {
        return this.source.getAvailableSounds();
    }

    @Override
    public CompletableFuture<Suggestions> customSuggestion(CommandContext<?> context) {
        return this.source.customSuggestion(context);
    }

    @Override
    public Collection<TextCoordinates> getRelevantCoordinates() {
        return this.source.getRelevantCoordinates();
    }

    @Override
    public Collection<TextCoordinates> getAbsoluteCoordinates() {
        return this.source.getAbsoluteCoordinates();
    }

    @Override
    public Set<ResourceKey<Level>> levels() {
        return this.source.levels();
    }

    @Override
    public RegistryAccess registryAccess() {
        return this.source.registryAccess();
    }

    @Override
    public FeatureFlagSet enabledFeatures() {
        return this.source.enabledFeatures();
    }

    @Override
    public void suggestRegistryElements(HolderLookup<?> registry, ElementSuggestionType type, SuggestionsBuilder builder) {
        this.source.suggestRegistryElements(registry, type, builder);
    }

    @Override
    public CompletableFuture<Suggestions> suggestRegistryElements(ResourceKey<? extends Registry<?>> registry, ElementSuggestionType type, SuggestionsBuilder builder, CommandContext<?> context) {
        return this.source.suggestRegistryElements(registry, type, builder, context);
    }

    @Override
    public PermissionSet permissions() {
        return this.source.permissions();
    }
}
