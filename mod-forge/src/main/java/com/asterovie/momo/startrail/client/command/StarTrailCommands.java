package com.asterovie.momo.startrail.client.command;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.common.MinecraftForge;

/**
 * Registers the StarTrail client commands. Forge executes client commands locally (see
 * {@code ClientCommandHandler}) and forwards anything it cannot parse to the server, so the
 * server-side {@code /startrail ...} plugin commands keep working.
 */
public final class StarTrailCommands {
    /** Same aliases the Fabric build accepted. */
    private static final String[] ALIASES = new String[]{"startrail", "map", "startrail", "minimap"};

    private StarTrailCommands() {
    }

    public static void register() {
        MinecraftForge.EVENT_BUS.addListener(StarTrailCommands::onRegisterClientCommands);
    }

    private static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        for (String alias : ALIASES) {
            event.getDispatcher().register(
                    Commands.literal(alias)
                            .then(Commands.literal("crypt")
                                    .executes(ctx -> EncryptCommand.encrypt(ctx.getSource(), false))
                                    .then(Commands.argument("file", StringArgumentType.string())
                                        .executes(ctx -> EncryptCommand.encrypt(ctx.getSource(), false, null,
                                            StringArgumentType.getString(ctx, "file")))
                                        .then(Commands.literal("delete")
                                            .executes(ctx -> EncryptCommand.encrypt(ctx.getSource(), true, null,
                                                StringArgumentType.getString(ctx, "file")))))
                                    .then(Commands.literal("delete")
                                        .executes(ctx -> EncryptCommand.encrypt(ctx.getSource(), true)))
                                    .then(Commands.literal("help")
                                        .executes(ctx -> EncryptCommand.help(ctx.getSource())))
                                    .then(Commands.literal("bound")
                                        .then(Commands.argument("file", StringArgumentType.string())
                                            .then(Commands.argument("minX", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("minZ", DoubleArgumentType.doubleArg())
                                                    .then(Commands.argument("maxX", DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument("maxZ", DoubleArgumentType.doubleArg())
                                                            .executes(ctx -> EncryptCommand.encryptBound(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "file"),
                                                                DoubleArgumentType.getDouble(ctx, "minX"),
                                                                DoubleArgumentType.getDouble(ctx, "minZ"),
                                                                DoubleArgumentType.getDouble(ctx, "maxX"),
                                                                DoubleArgumentType.getDouble(ctx, "maxZ"),
                                                                false))
                                                            .then(Commands.literal("delete")
                                                                .executes(ctx -> EncryptCommand.encryptBound(ctx.getSource(),
                                                                    StringArgumentType.getString(ctx, "file"),
                                                                    DoubleArgumentType.getDouble(ctx, "minX"),
                                                                    DoubleArgumentType.getDouble(ctx, "minZ"),
                                                                    DoubleArgumentType.getDouble(ctx, "maxX"),
                                                                    DoubleArgumentType.getDouble(ctx, "maxZ"),
                                                                    true))))))))
                                    .then(Commands.literal("rebind")
                                        .then(Commands.argument("file", StringArgumentType.string())
                                            .then(Commands.argument("minX", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("minZ", DoubleArgumentType.doubleArg())
                                                    .then(Commands.argument("maxX", DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument("maxZ", DoubleArgumentType.doubleArg())
                                                            .executes(ctx -> EncryptCommand.rebind(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "file"),
                                                                DoubleArgumentType.getDouble(ctx, "minX"),
                                                                DoubleArgumentType.getDouble(ctx, "minZ"),
                                                                DoubleArgumentType.getDouble(ctx, "maxX"),
                                                                DoubleArgumentType.getDouble(ctx, "maxZ")))))))))))
                            .then(Commands.literal("nav")
                                    .then(Commands.literal("help")
                                            .executes(ctx -> NavCommand.help(ctx.getSource())))
                                    .then(Commands.literal("stop")
                                            .executes(ctx -> NavCommand.stop(ctx.getSource())))
                                    .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                            .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                    .executes(ctx -> NavCommand.nav(
                                                            ctx.getSource(),
                                                            DoubleArgumentType.getDouble(ctx, "x"),
                                                            DoubleArgumentType.getDouble(ctx, "z")))))));
        }
    }
}
