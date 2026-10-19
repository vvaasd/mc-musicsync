package dev.musicsync.client;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import dev.musicsync.network.MusicProtocol.ClientPacket;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.server.permissions.Permissions;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/** Explicitly forward admin subcommands: the local /musicsync root otherwise consumes them. */
public final class ClientAdminCommands {
    private ClientAdminCommands() {}

    public static LiteralArgumentBuilder<FabricClientCommandSource> addTo(
            LiteralArgumentBuilder<FabricClientCommandSource> root) {
        return root
                .then(literal("start").requires(ClientAdminCommands::mayControl).executes(ClientAdminCommands::forward))
                .then(literal("next").requires(ClientAdminCommands::mayControl).executes(ClientAdminCommands::forward))
                .then(literal("play").requires(ClientAdminCommands::mayControl)
                        .then(argument("sound", IdentifierArgument.id())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggestResource(
                                        context.getSource().getAvailableSounds(), builder))
                                .executes(ClientAdminCommands::forward)));
    }

    private static boolean mayControl(FabricClientCommandSource source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    private static int forward(CommandContext<FabricClientCommandSource> context) {
        var source = context.getSource();
        if (!ClientPlayNetworking.canSend(ClientPacket.TYPE)) {
            source.sendError(Component.translatable("musicsync.sync.unsupported"));
            return 0;
        }
        // These commands contain no signed chat arguments. Sending the vanilla packet directly
        // avoids re-entering the client command dispatcher; the server still checks OP permissions.
        source.getClient().getConnection().send(new ServerboundChatCommandPacket(context.getInput()));
        return 1;
    }
}
