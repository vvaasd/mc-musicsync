package dev.musicsync.server;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.commands.synchronization.SuggestionProviders;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.Permissions;

public final class MusicCommands {
    private MusicCommands() {}

    @FunctionalInterface
    public interface Control {
        int execute(CommandSourceStack source, boolean next, Identifier event);
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
                                Control execute) {
        // Keep these on the server. Client-side visibility alone cannot enforce permissions.
        dispatcher.register(Commands.literal("musicsync")
                .then(Commands.literal("start")
                        .requires(MusicCommands::mayControl)
                        .executes(command -> execute.execute(command.getSource(), false, null)))
                .then(Commands.literal("next")
                        .requires(MusicCommands::mayControl)
                        .executes(command -> execute.execute(command.getSource(), true, null)))
                .then(Commands.literal("play")
                        .requires(MusicCommands::mayControl)
                        .then(Commands.argument("sound", IdentifierArgument.id())
                                .suggests(SuggestionProviders.cast(SuggestionProviders.AVAILABLE_SOUNDS))
                                .executes(command -> execute.execute(command.getSource(), false,
                                        IdentifierArgument.getId(command, "sound"))))));
    }

    public static boolean mayControl(CommandSourceStack source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static int feedback(CommandSourceStack source, MusicSessions.ForceResult result) {
        switch (result) {
            case INVALID_EVENT -> source.sendFailure(Component.translatableWithFallback("musicsync.command.invalid_event",
                    "MusicSync: invalid sound name (maximum 256 characters)."));
            case EMPTY -> source.sendFailure(Component.translatableWithFallback("musicsync.command.empty",
                    "MusicSync: no compatible participants in this dimension. Install the same mod version on clients and use /musicsync join."));
            case ALREADY_ACTIVE -> source.sendFailure(Component.translatableWithFallback("musicsync.command.active",
                    "MusicSync: a track is already playing or being prepared. Use /musicsync next to replace it."));
            case REQUESTED -> {
                source.sendSuccess(() -> Component.translatableWithFallback("musicsync.command.requested",
                        "MusicSync: requested a shared track in %s; waiting for selection and readiness.",
                        source.getLevel().dimension().identifier().toString()), true);
                return 1;
            }
        }
        return 0;
    }
}
