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
        return encryptBound(source, null, minX, minZ, maxX, maxZ, deleteOriginal);
    }

    /** 带文件名的版本：只加密指定的那一张图。 */
    public static int encryptBound(CommandSourceStack source, String fileName,
                                   double minX, double minZ, double maxX, double maxZ,
                                   boolean deleteOriginal) {
        ImageBoundMeta meta = new ImageBoundMeta(minX, minZ, maxX, maxZ, "world", "");
        return encrypt(source, deleteOriginal, meta, fileName);
    }

    /**
     * 加密图片，并可把坐标绑定写进文件。
     *
     * @param bound 坐标绑定信息（null 或空 = 不写，保持旧格式）
     */
    public static int encrypt(CommandSourceStack source, boolean deleteOriginal, ImageBoundMeta bound) {
        return encrypt(source, deleteOriginal, bound, null);
    }

    /**
     * 加密图片。
     *
     * @param fileName 指定要加密的文件名（可省略扩展名）。
     *                 **为 null 时扫描 map/legend/mm 下所有图片**；
     *                 指定后只处理这一个文件。
     */
    public static int encrypt(CommandSourceStack source, boolean deleteOriginal, ImageBoundMeta bound, String fileName) {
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

            // 指定了文件名：只在这个文件上动手，不扫描整个目录
            if (fileName != null && !fileName.isEmpty()) {
                File only = findPlainImage(dir, fileName);
                if (only == null) {
                    continue;
                }

                anyProcessed = true;
                try {
                    byte[] raw = Files.readAllBytes(only.toPath());
                    byte[] enc = ImageCrypto.encrypt(raw, only.getName(), bound);
                    String base = only.getName();
                    int dot = base.lastIndexOf('.');
                    if (dot > 0) {
                        base = base.substring(0, dot);
                    }

                    File out = new File(dir, base + ".startrail");
                    Files.write(out.toPath(), enc);
                    if (deleteOriginal) {
                        Files.deleteIfExists(only.toPath());
                    }

                    totalOk++;
                    feedback(source, Component.literal("§a  " + sub + "/" + only.getName() + " → " + out.getName()));
                } catch (Exception e) {
                    totalFail++;
                    feedback(source, Component.literal("§c  " + sub + "/" + only.getName() + " 失败：" + e.getMessage()));
                    StarTrailMod.LOGGER.error("加密失败: {}/{}", new Object[]{sub, only.getName(), e});
                }
                break;   // 只在找到的那个目录里处理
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
            if (fileName != null && !fileName.isEmpty()) {
                feedback(source, Component.literal("§c找不到明文图片：§f" + fileName));
                feedback(source, Component.literal("§7只查找已存在明文的 .png / .jpg / .jpeg"));
                feedback(source, Component.literal("§7若文件已加密成 .startrail，请用 §f/startrail crypt rebind " + fileName + " ..."));
            } else {
                feedback(source, Component.literal("§e没有找到任何 PNG/JPG 图片。"));
                feedback(source, Component.literal("§7扫描目录: " + root.getAbsolutePath() + "/{map,legend,mm}"));
            }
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

    /**
     * 给**已加密的** .startrail / .mmap 补写（或更新）坐标绑定，不需要明文 PNG。
     *
     * <p>用法：{@code /startrail crypt rebind <文件名> <minX> <minZ> <maxX> <maxZ>}
     *
     * <p>流程：解密 → 取出图片字节与已有元数据 → 用新坐标重新加密 → 写回原文件。
     * 文件名可以不带扩展名，会在 map / legend / mm 三个目录里自动查找。
     */
    public static int rebind(CommandSourceStack source, String fileName,
                             double minX, double minZ, double maxX, double maxZ) {
        File root = getModDir();
        if (root == null) {
            feedback(source, Component.literal("§c无法定位 startrail 配置目录"));
            return 1;
        }

        File target = findEncryptedFile(root, fileName);
        if (target == null) {
            feedback(source, Component.literal("§c找不到这个加密文件：§f" + fileName));
            feedback(source, Component.literal("§7会在 map / legend / mm 三个目录里找 .startrail 与 .mmap"));
            return 1;
        }

        try {
            byte[] raw = Files.readAllBytes(target.toPath());
            if (!ImageCrypto.isEncrypted(raw)) {
                feedback(source, Component.literal("§c这不是加密文件：§f" + target.getName()));
                return 1;
            }

            // 解密取图片字节（同时把旧元数据带出来，保留 world / key）
            ImageBoundMeta[] oldMeta = new ImageBoundMeta[1];
            byte[] image = ImageCrypto.decryptFull(raw, oldMeta);
            if (image == null) {
                feedback(source, Component.literal("§c解密失败，文件可能已损坏：§f" + target.getName()));
                return 1;
            }

            String world = (oldMeta[0] != null && !oldMeta[0].getWorld().isEmpty())
                    ? oldMeta[0].getWorld() : "world";
            String key = (oldMeta[0] != null) ? oldMeta[0].getKey() : "";

            ImageBoundMeta meta = new ImageBoundMeta(minX, minZ, maxX, maxZ, world, key);

            // 原始文件名：去掉 .startrail / .mmap 后缀
            String base = target.getName();
            int dot = base.lastIndexOf('.');
            String originalName = dot > 0 ? base.substring(0, dot) : base;

            byte[] enc = ImageCrypto.encrypt(image, originalName, meta);
            Files.write(target.toPath(), enc);

            feedback(source, Component.literal("§a[StarTrail] 已更新坐标绑定：§f" + target.getName()));
            feedback(source, Component.literal("§7范围：§f(" + fmt(minX) + ", " + fmt(minZ) + ") → ("
                    + fmt(maxX) + ", " + fmt(maxZ) + ")§7 世界 §f" + world));
            feedback(source, Component.literal("§7文件大小：" + raw.length + " → " + enc.length + " 字节"));
            return 0;
        } catch (Exception e) {
            feedback(source, Component.literal("§c处理失败：" + e.getMessage()));
            return 1;
        }
    }

    /** 在某个目录里按文件名（可省略扩展名）找**明文**图片。 */
    private static File findPlainImage(File dir, String fileName) {
        String name = fileName.trim();
        String lower = name.toLowerCase();
        boolean hasImgExt = lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg");
        String[] candidates = hasImgExt
                ? new String[]{name}
                : new String[]{name + ".png", name + ".jpg", name + ".jpeg"};

        for (String c : candidates) {
            File f = new File(dir, c);
            if (f.isFile()) {
                return f;
            }
        }
        return null;
    }

    /** 在 map / legend / mm 里按文件名（可省略扩展名）找加密文件。 */
    private static File findEncryptedFile(File root, String fileName) {
        if (fileName == null || fileName.isEmpty()) {
            return null;
        }

        String name = fileName.trim();
        String lower = name.toLowerCase();
        boolean hasExt = lower.endsWith(".startrail") || lower.endsWith(".mmap");
        String[] candidates = hasExt
                ? new String[]{name}
                : new String[]{name + ".startrail", name + ".mmap", name};

        for (String sub : new String[]{"map", "legend", "mm"}) {
            File dir = new File(root, sub);
            if (!dir.isDirectory()) {
                continue;
            }
            for (String c : candidates) {
                File f = new File(dir, c);
                if (f.isFile()) {
                    return f;
                }
            }
        }
        return null;
    }

    public static int help(CommandSourceStack source) {
        feedback(source, Component.literal("§6[StarTrail] 图片加密指令帮助"));
        feedback(source, Component.literal("§7/startrail crypt                  §f加密 map/legend/mm 下所有图片（保留明文）"));
        feedback(source, Component.literal("§7/startrail crypt delete           §f加密全部并删除明文"));
        feedback(source, Component.literal("§7/startrail crypt <文件名> [delete] §f只加密指定的那一张图"));
        feedback(source, Component.literal("§6-- 带坐标（坐标会加密进文件，编辑器可直接读出）--"));
        feedback(source, Component.literal("§7/startrail crypt bound <文件名> <minX> <minZ> <maxX> <maxZ> [delete]"));
        feedback(source, Component.literal("§8    ↑ 加密指定的明文图片，并把坐标写进去"));
        feedback(source, Component.literal("§7/startrail crypt rebind <文件名> <minX> <minZ> <maxX> <maxZ>"));
        feedback(source, Component.literal("§8    ↑ 给已加密的 .startrail 补写/更新坐标（不需要明文 PNG）"));
        feedback(source, Component.literal("§8    例：/startrail crypt rebind main -429 -231 431 1315"));
        feedback(source, Component.literal("§7文件名可省略扩展名；坐标: (minX,minZ)=左上西北  (maxX,maxZ)=右下东南"));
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
