package com.asterovie.momo.startrail.client.command;

import com.asterovie.momo.startrail.client.StarTrailMod;
import com.asterovie.momo.startrail.client.crypto.ImageBoundMeta;
import com.asterovie.momo.startrail.client.crypto.ImageCrypto;
import java.io.File;
import java.nio.file.Files;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.loading.FMLPaths;

/**
 * Local (client side) image encryption command, reachable as
 * {@code /startrail crypt}, {@code /startrail crypt delete} and {@code /startrail crypt help}.
 *
 * <p>The Fabric build intercepted {@code ClientPacketListener#sendCommand} with a Mixin to keep
 * these commands local. Forge has first class support for client commands
 * ({@code RegisterClientCommandsEvent} + {@code ClientCommandHandler}), so the Mixin is not
 * needed and the command tree is registered directly - see {@link StarTrailCommands}.
 */
public final class EncryptCommand {
    private EncryptCommand() {
    }

    public static int encrypt(CommandSourceStack source, boolean deleteOriginal) {
        return encrypt(source, deleteOriginal, null);
    }

    /**
     * 加密图片并写入坐标绑定（坐标会**一起加密**进文件）。
     *
     * <p>用法：{@code /startrail crypt bound <minX> <minZ> <maxX> <maxZ> [delete]}
     *
     * <p>坐标语义与服务端 {@code images.yml} 一致：
     * {@code (minX, minZ)} = 图片左上角（西北），{@code (maxX, maxZ)} = 右下角（东南）。
     */
    public static int encryptBound(CommandSourceStack source,
                                   double minX, double minZ, double maxX, double maxZ,
                                   boolean deleteOriginal) {
        ImageBoundMeta meta = new ImageBoundMeta(minX, minZ, maxX, maxZ, "world", "");
        return encrypt(source, deleteOriginal, meta);
    }

    /**
     * 加密图片，并可把坐标绑定写进文件。
     *
     * @param bound 坐标绑定信息（null 或空 = 不写，保持旧格式）
     */
    public static int encrypt(CommandSourceStack source, boolean deleteOriginal, ImageBoundMeta bound) {
        File root = getModDir();
        if (root == null) {
            feedback(source, Component.literal("§c无法定位 startrail 配置目录"));
            return 1;
        }

        int totalOk = 0;
        int totalFail = 0;
        boolean anyProcessed = false;

        for (String sub : new String[]{"map", "legend", "mm"}) {
            File dir = new File(root, sub);
            if (!dir.isDirectory()) {
                continue;
            }

            File[] images = dir.listFiles((d, name) -> {
                String lower = name.toLowerCase();
                return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg");
            });
            if (images == null || images.length == 0) {
                continue;
            }

            anyProcessed = true;
            int ok = 0;
            int fail = 0;
            StringBuilder failNames = new StringBuilder();

            for (File img : images) {
                try {
                    byte[] raw = Files.readAllBytes(img.toPath());
                    // 同一批图片共用一份绑定信息（一般都是同一张大地图）
                    byte[] enc = ImageCrypto.encrypt(raw, img.getName(), bound);
                    String base = img.getName();
                    int dot = base.lastIndexOf(46);
                    if (dot > 0) {
                        base = base.substring(0, dot);
                    }

                    File out = new File(dir, base + ".startrail");
                    Files.write(out.toPath(), enc);
                    if (deleteOriginal) {
                        Files.deleteIfExists(img.toPath());
                    }

                    ok++;
                } catch (Exception e) {
                    fail++;
                    if (failNames.length() > 0) {
                        failNames.append(", ");
                    }
                    failNames.append(img.getName());
                    StarTrailMod.LOGGER.error("加密失败: {}/{}", new Object[]{sub, img.getName(), e});
                }
            }

            totalOk += ok;
            totalFail += fail;
            feedback(source, Component.literal(
                    "§a  " + sub + "/: 成功 §e" + ok + "§a, 失败 §e" + fail + (fail > 0 ? " §c(" + failNames + ")" : "")));
        }

        if (!anyProcessed) {
            feedback(source, Component.literal("§e没有找到任何 PNG/JPG 图片。"));
            feedback(source, Component.literal("§7扫描目录: " + root.getAbsolutePath() + "/{map,legend,mm}"));
            return 1;
        }

        feedback(source, Component.literal(
                "§a[StarTrail] 加密完成: 共成功 §e" + totalOk + "§a 个, 失败 §e" + totalFail + "§a 个"
                        + (deleteOriginal ? " §7（已删除明文）" : " §7（明文已保留）")));
        feedback(source, Component.literal("§7提示: 分发给玩家时只拷贝 .startrail，不要拷贝明文 PNG。"));

        if (bound != null && !bound.isEmpty()) {
            feedback(source, Component.literal("§7已把坐标绑定写入图片（加密在文件内）：§f("
                    + fmt(bound.getMinX()) + ", " + fmt(bound.getMinZ()) + ") → ("
                    + fmt(bound.getMaxX()) + ", " + fmt(bound.getMaxZ()) + ")§7 世界 §f" + bound.getWorld()));
        }

        return totalFail > 0 ? 1 : 0;
    }

    /** 整数去掉小数尾巴。 */
    private static String fmt(double v) {
        if (v == Math.floor(v) && !Double.isInfinite(v)) {
            return String.valueOf((long) v);
        }
        return String.valueOf(v);
    }

    public static int help(CommandSourceStack source) {
        feedback(source, Component.literal("§6[StarTrail] 图片加密指令帮助"));
        feedback(source, Component.literal("§7/startrail crypt          §f加密 map/legend/mm 目录所有图片为 .startrail（保留明文）"));
        feedback(source, Component.literal("§7/startrail crypt delete   §f加密并删除明文（推荐）"));
        feedback(source, Component.literal("§7/startrail crypt bound <minX> <minZ> <maxX> <maxZ> [delete]"));
        feedback(source, Component.literal("§8    ↑ 把地图覆盖范围一起加密进文件（编辑器导入时可自动读出）"));
        feedback(source, Component.literal("§7/startrail crypt help     §f显示本帮助"));
        feedback(source, Component.literal("§7扫描目录: .minecraft/startrail/{map,legend,mm}/"));
        return 0;
    }

    private static void feedback(CommandSourceStack source, Component message) {
        if (source != null) {
            source.sendSuccess(() -> message, false);
        }
    }

    private static File getModDir() {
        try {
            return new File(FMLPaths.GAMEDIR.get().toFile(), "startrail");
        } catch (Exception var1) {
            return null;
        }
    }
}
