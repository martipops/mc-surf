package net.martipops.surf;

import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;

/**
 * Tab completion for command arguments, the same on every version. 26.4 refuses a plain lambda: a suggestion must
 * be one of the game's own kinds (a fixed list the client can hold, or one only the server can work out).
 */
public final class Suggest {
    private Suggest() {}

    /** Works out suggestions on the server (maps, replays: what's in its folders). */
    @FunctionalInterface
    public interface OnServer {
        CompletableFuture<Suggestions> suggest(MinecraftServer server, SuggestionsBuilder b);
    }

    /** A fixed list (for client and server commands alike). */
    public static <S> SuggestionProvider<S> of(Collection<String> values) {
        return of(values, null);
    }

    /** A fixed list, each with a tooltip where the version shows one (26.4's fixed lists have none). */
    public static <S> SuggestionProvider<S> of(Collection<String> values, Function<String, String> tooltip) {
        List<String> list = List.copyOf(values);
        //? if >=26.4 {
        /*return new net.minecraft.commands.suggestions.SuggestLiteralString(list).toBrigadier();
        *///?} else {
        return (c, b) -> {
            String typed = b.getRemainingLowerCase();
            for (String v : list) {
                if (!v.toLowerCase(Locale.ROOT).startsWith(typed)) continue;
                if (tooltip == null) b.suggest(v);
                else b.suggest(v, net.minecraft.network.chat.Component.literal(tooltip.apply(v)));
            }
            return b.buildFuture();
        };
        //?}
    }

    /** Suggestions only the server can work out; the client asks it for them. */
    public static SuggestionProvider<CommandSourceStack> server(OnServer f) {
        //? if >=26.4 {
        /*return new net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion() {
            @Override
            public CompletableFuture<Suggestions> generate(MinecraftServer server,
                    com.mojang.brigadier.context.CommandContext<? extends net.minecraft.commands.suggestions.SuggestionContext> c,
                    SuggestionsBuilder b) {
                return f.suggest(server, b);
            }
        }.toBrigadier();
        *///?} else {
        return (c, b) -> f.suggest(c.getSource().getServer(), b);
        //?}
    }
}
