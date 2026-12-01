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
    static final String[] ALIASES = new String[]{"startrail", "map", "startrail", "minimap"};

    /**
     * 我们**自己**注册命令用的 dispatcher。
     *
     * <p>为什么不复用 Forge 的 ClientCommandHandler：它会把手游命令树和服务端的合并，
     * 合并时服务端节点会覆盖客户端的，导致 /startrail crypt 执行不到。
     * 这里留住原始 dispatcher，本地执行时直接用，绕开合并。
     */
    private static com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack> localDispatcher;

    private StarTrailCommands() {
    }

    public static void register() {
        MinecraftForge.EVENT_BUS.addListener(StarTrailCommands::onRegisterClientCommands);
        // 登录后诊断：打印 ClientCommandHandler 合并后的命令树里 crypt 有哪些子命令
        MinecraftForge.EVENT_BUS.addListener(StarTrailCommands::onLoginDiag);
    }

    /**
     * 登录后把 /startrail crypt 重新挂回命令树。
     *
     * <p><b>为什么必须这么做</b>：服务端插件也注册了 <code>/startrail</code>，
     * Forge 合并两边命令树时（{@code ClientCommandHandler#mergeServerCommands}），
     * 服务端的 <code>startrail</code> 节点会覆盖客户端的，
     * 客户端的 <code>crypt bound</code> / <code>crypt rebind</code> 因此变成「无执行器」或直接消失。
     *
     * <p>实测日志（模组 1.1.37）：
     * <pre>
     * [CmdDiag] startrail 子节点: crypt[执行] nav[无执行器]
     * [CmdDiag] crypt 子节点: file[执行] delete[执行] help[执行] bound[无执行器]
     * </pre>
     *
     * <p>所以这里在登录后（此时合并已完成）把完整的 crypt 子树重新 addChild 上去，
     * 覆盖掉被服务端污染的那个节点。
     */
    /** 登录后还需等待的 tick 数（等到 Forge 重建完命令树再修）。 */
    private static int repairCountdown = -1;

    private static void onLoginDiag(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingIn event) {
        // ⚠️ 不能立刻修：Forge 的 ClientCommandHandler 也监听同一个 LoggingIn 事件，
        // 并且会 commands = new CommandDispatcher<>() **重建整棵树**。
        // 两个监听器顺序不确定，若我们跑在前面，修好的节点会被整个冲掉。
        // 所以挂一个倒计时，在后续 tick 里再修。
        repairCountdown = 40;   // 约 2 秒
    }

    /** 每个客户端 tick 调用：倒计时结束时修复命令树。 */
    public static void onClientTick() {
        if (repairCountdown < 0) {
            return;
        }
        if (repairCountdown-- > 0) {
            return;
        }
        repairCountdown = -1;
        repairCommandTree();
    }

    /** 把 /startrail crypt 重新挂回命令树。 */
    private static void repairCommandTree() {
        try {
            var mc = net.minecraft.client.Minecraft.getInstance();
            var conn = mc.getConnection();

            // ══ 第 1 步：重建补全树 ══
            // 必须在最前。ClientCommandHandler#mergeServerCommands 内部会执行
            //     commands = new CommandDispatcher<>();
            // 把**执行树整个重置**。如果把它放在修复执行树之后，刚修好的 crypt/rebind 会被冲掉，
            // /startrail crypt 又退回只有 file/delete/help 的旧结构（1.1.45 就是这个毛病）。
            if (conn != null && mc.level != null) {
                try {
                    var ctx = net.minecraft.commands.CommandBuildContext.configurable(
                            mc.level.registryAccess(), mc.level.enabledFeatures());
                    conn.commands = net.minecraftforge.client.ClientCommandHandler.mergeServerCommands(
                            conn.getCommands(), ctx);
                    com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.info("[CmdDiag] 第1步 补全树已重建");
                } catch (Throwable se) {
                    com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.warn(
                            "[CmdDiag] 重建补全树失败: {}", se.toString());
                }
            }

            // ══ 第 2 步：修复执行树 ══
            // 重新取 dispatcher：上一步的 mergeServerCommands 换掉了这个对象。
            var node = net.minecraftforge.client.ClientCommandHandler.getDispatcher()
                    .getRoot().getChild("startrail");
            if (node == null) {
                com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.warn("[CmdDiag] 重建后没有 startrail");
                return;
            }

            var freshCrypt = buildCryptNode();
            var existingCrypt = node.getChild("crypt");
            if (existingCrypt == null) {
                node.addChild(freshCrypt);
            } else {
                mergeNode(existingCrypt, freshCrypt);
            }
            repairNavNode(node);

            com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.info(
                    "[CmdDiag] 第2步 执行树 crypt 子节点: {}", describe(node.getChild("crypt").getChildren()));

            // ══ 第 3 步：把 crypt 的子命令名补进补全树 ══
            // 补全树（ClientPacketListener#commands）与执行树是两份数据，不会自动同步。
            // 这里只补「名字层面」的一级子命令，够让 /startrail crypt <TAB> 出现 bound / rebind。
            if (conn != null) {
                try {
                    var suggestRoot = conn.getCommands() == null ? null : conn.getCommands().getRoot();
                    var sStartrail = suggestRoot == null ? null : suggestRoot.getChild("startrail");
                    com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.info(
                            "[CmdDiag] 补全树 startrail 存在={} 子节点={}",
                            sStartrail != null,
                            sStartrail == null ? "-" : describeNames(sStartrail.getChildren()));
                    var sCrypt = sStartrail == null ? null : sStartrail.getChild("crypt");
                    com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.info(
                            "[CmdDiag] 补全树 crypt 存在={} 子节点={}",
                            sCrypt != null,
                            sCrypt == null ? "-" : describeNames(sCrypt.getChildren()));
                    int added = 0;
                    if (sCrypt != null) {
                        for (var sub : freshCrypt.getChildren()) {
                            String n = sub.getName();
                            if (sCrypt.getChild(n) == null) {
                                // 用 Brigadier 原生 LiteralCommandNode（无 command），
                                // 它的 listSuggestions 会把名字本身作为候选返回 —— 正是自动补全需要的。
                                // 之前自造的 SuggestNameNode 把整层补全搞没了。
                                @SuppressWarnings("unchecked")
                                var lit = (com.mojang.brigadier.tree.CommandNode<net.minecraft.commands.SharedSuggestionProvider>)
                                        (com.mojang.brigadier.tree.CommandNode<?>)
                                        com.mojang.brigadier.builder.LiteralArgumentBuilder.literal(n).build();
                                sCrypt.addChild(lit);
                                added++;
                            }
                        }
                    }
                    com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.info(
                            "[CmdDiag] 第3步 补全树补入 {} 个节点", added);
                } catch (Throwable se) {
                    com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.warn(
                            "[CmdDiag] 补全树补节点失败: {}", se.toString());
                }
            }

            // ══ 第 4 步：验证 ══
            try {
                var parsed = net.minecraftforge.client.ClientCommandHandler.getDispatcher()
                        .parse("startrail crypt rebind main -429 -231 431 629",
                               net.minecraftforge.client.ClientCommandHandler.getSource());
                StringBuilder ps = new StringBuilder();
                if (parsed.getContext() != null) {
                    for (var pn : parsed.getContext().getNodes()) {
                        ps.append('/').append(pn.getNode().getName());
                    }
                    ps.append(" EXEC=").append(parsed.getContext().getCommand() != null);
                }
                com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.info("[CmdDiag] 第4步 解析 rebind: {}", ps);

                var sug = net.minecraftforge.client.ClientCommandHandler.getDispatcher()
                        .getCompletionSuggestions(parsed).join();
                StringBuilder ss = new StringBuilder();
                for (var s2 : sug.getList()) ss.append(s2.getText()).append(' ');
                com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.info("[CmdDiag] 第4步 补全候选: {}", ss);
            } catch (Throwable pe) {
                com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.warn(
                        "[CmdDiag] 验证失败: {}", pe.toString());
            }
        } catch (Throwable t) {
            com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.warn("[CmdDiag] 修复失败: {}", t.toString());
        }
    }

    /**
     * 把 <code>source</code> 的整棵子树**递归**合并进 <code>target</code>。
     *
     * <p>Brigadier 的 {@link com.mojang.brigadier.tree.CommandNode#addChild} 只做一层：
     * 遇到同名节点时把 command 塞过去，但**不会递归复制它的子节点**。
     * 实测后果：crypt/rebind 节点挂上了，但它下面的 file/minX.../maxZ 全丢，
     * 于是 <code>/startrail crypt rebind main ...</code> 依然解析不到。
     *
     * <p>所以这里自己递归：目标没有该子节点就新建一个（深拷贝），有就继续往下合并。
     */
    private static void mergeNode(
            com.mojang.brigadier.tree.CommandNode<net.minecraft.commands.CommandSourceStack> target,
            com.mojang.brigadier.tree.CommandNode<net.minecraft.commands.CommandSourceStack> source) {
        for (var srcChild : source.getChildren()) {
            var existing = target.getChild(srcChild.getName());
            if (existing == null) {
                // 不存在：直接把源节点的子树整棵挂上
                target.addChild(srcChild);
            } else {
                mergeNode(existing, srcChild);
            }
        }
    }

    /** 打印任意泛型节点的子节点名。 */
    private static String describeNames(java.util.Collection<? extends com.mojang.brigadier.tree.CommandNode<?>> children) {
        StringBuilder sb = new StringBuilder();
        for (var c : children) {
            sb.append(c.getName()).append(' ');
        }
        return sb.length() == 0 ? "(空)" : sb.toString();
    }

    /** 把一个节点的子节点列表拼成可读字符串。 */
    private static String describe(java.util.Collection<? extends com.mojang.brigadier.tree.CommandNode<net.minecraft.commands.CommandSourceStack>> children) {
        StringBuilder sb = new StringBuilder();
        for (var c : children) {
            sb.append(c.getName()).append(c.getCommand() != null ? "[E]" : "[]").append(' ');
        }
        return sb.length() == 0 ? "(空)" : sb.toString();
    }

    /** 把被服务端覆盖成空壳的 nav 节点补回执行器。 */
    private static void repairNavNode(com.mojang.brigadier.tree.CommandNode<net.minecraft.commands.CommandSourceStack> parent) {
        var nav = parent.getChild("nav");
        if (nav == null) {
            return;
        }
        if (nav.getChild("help") == null) {
            nav.addChild(net.minecraft.commands.Commands.literal("help")
                    .executes(ctx -> NavCommand.help(ctx.getSource())).build());
        }
        if (nav.getChild("stop") == null) {
            nav.addChild(net.minecraft.commands.Commands.literal("stop")
                    .executes(ctx -> NavCommand.stop(ctx.getSource())).build());
        }
    }

    /** 构建一份干净的 crypt 子树（与注册时一致，但不依赖事件）。 */
    private static com.mojang.brigadier.tree.CommandNode<net.minecraft.commands.CommandSourceStack> buildCryptNode() {
        // 用中间变量逐层拼装，避免一长串嵌套 .then(...) 数错括号层级
        var fileArg = Commands.argument("file", StringArgumentType.string())
                .executes(ctx -> EncryptCommand.encrypt(ctx.getSource(), false, null,
                        StringArgumentType.getString(ctx, "file")));
        fileArg.then(Commands.literal("delete")
                .executes(ctx -> EncryptCommand.encrypt(ctx.getSource(), true, null,
                        StringArgumentType.getString(ctx, "file"))));

        // bound <file> <minX> <minZ> <maxX> <maxZ> [delete]
        var boundInner = Commands.literal("bound");
        var boundFile = Commands.argument("file", StringArgumentType.string());
        var boundMinX = Commands.argument("minX", DoubleArgumentType.doubleArg());
        var boundMinZ = Commands.argument("minZ", DoubleArgumentType.doubleArg());
        var boundMaxX = Commands.argument("maxX", DoubleArgumentType.doubleArg());
        var boundMaxZ = Commands.argument("maxZ", DoubleArgumentType.doubleArg());
        boundMaxZ.executes(ctx -> EncryptCommand.encryptBound(ctx.getSource(),
                StringArgumentType.getString(ctx, "file"),
                DoubleArgumentType.getDouble(ctx, "minX"),
                DoubleArgumentType.getDouble(ctx, "minZ"),
                DoubleArgumentType.getDouble(ctx, "maxX"),
                DoubleArgumentType.getDouble(ctx, "maxZ"),
                false));
        boundMaxZ.then(Commands.literal("delete")
                .executes(ctx -> EncryptCommand.encryptBound(ctx.getSource(),
                        StringArgumentType.getString(ctx, "file"),
                        DoubleArgumentType.getDouble(ctx, "minX"),
                        DoubleArgumentType.getDouble(ctx, "minZ"),
                        DoubleArgumentType.getDouble(ctx, "maxX"),
                        DoubleArgumentType.getDouble(ctx, "maxZ"),
                        true)));
        boundMaxX.then(boundMaxZ);
        boundMinZ.then(boundMaxX);
        boundMinX.then(boundMinZ);
        boundFile.then(boundMinX);
        boundInner.then(boundFile);

        // rebind <file> <minX> <minZ> <maxX> <maxZ>
        var rebindInner = Commands.literal("rebind");
        var rebindFile = Commands.argument("file", StringArgumentType.string());
        var rebindMinX = Commands.argument("minX", DoubleArgumentType.doubleArg());
        var rebindMinZ = Commands.argument("minZ", DoubleArgumentType.doubleArg());
        var rebindMaxX = Commands.argument("maxX", DoubleArgumentType.doubleArg());
        var rebindMaxZ = Commands.argument("maxZ", DoubleArgumentType.doubleArg());
        rebindMaxZ.executes(ctx -> EncryptCommand.rebind(ctx.getSource(),
                StringArgumentType.getString(ctx, "file"),
                DoubleArgumentType.getDouble(ctx, "minX"),
                DoubleArgumentType.getDouble(ctx, "minZ"),
                DoubleArgumentType.getDouble(ctx, "maxX"),
                DoubleArgumentType.getDouble(ctx, "maxZ")));
        rebindMaxX.then(rebindMaxZ);
        rebindMinZ.then(rebindMaxX);
        rebindMinX.then(rebindMinZ);
        rebindFile.then(rebindMinX);
        rebindInner.then(rebindFile);

        // 顶层拼装
        var crypt = Commands.literal("crypt")
                .executes(ctx -> EncryptCommand.encrypt(ctx.getSource(), false));
        crypt.then(fileArg);
        crypt.then(Commands.literal("delete")
                .executes(ctx -> EncryptCommand.encrypt(ctx.getSource(), true)));
        crypt.then(Commands.literal("help")
                .executes(ctx -> EncryptCommand.help(ctx.getSource())));
        crypt.then(boundInner);
        crypt.then(rebindInner);

        return crypt.build();
    }

    private static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        localDispatcher = event.getDispatcher();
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


   /**
    * 补全树专用节点：把自己的名字作为候选项返回。
    *
    * <p>与上一版的关键区别：{@code listSuggestions} 必须返回自己的名字，
    * 而不是空结果 —— 之前返回空会让 Brigadier 认为该节点不可补全，
    * 连带把整个 /startrail 的候选都吞掉。
    */
    private static final class SuggestNameNode<S> extends com.mojang.brigadier.tree.CommandNode<S> {
        private final String nodeName;

        SuggestNameNode(String nodeName) {
            super(null, null, null, null, false);
            this.nodeName = nodeName;
        }

        @Override public String getName() { return this.nodeName; }
        @Override public String getUsageText() { return this.nodeName; }
        @Override public boolean isValidInput(String input) { return this.nodeName.equals(input); }
        @Override protected String getSortedKey() { return this.nodeName; }
        @Override public java.util.Collection<String> getExamples() { return java.util.List.of(this.nodeName); }

        @Override
        public void parse(com.mojang.brigadier.StringReader reader,
                          com.mojang.brigadier.context.CommandContextBuilder<S> context)
                throws com.mojang.brigadier.exceptions.CommandSyntaxException {
            // 仅用于补全
        }

        @Override
        public java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> listSuggestions(
                com.mojang.brigadier.context.CommandContext<S> context,
                com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
            // 关键：返回自己的名字，让候选里出现它
            return builder.suggest(this.nodeName).buildFuture();
        }

        @Override
        public com.mojang.brigadier.builder.ArgumentBuilder<S, ?> createBuilder() {
            return com.mojang.brigadier.builder.LiteralArgumentBuilder.literal(this.nodeName);
        }
    }
}
