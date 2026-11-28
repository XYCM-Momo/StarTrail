package com.asterovie.momo.startrail.client.network;

import com.asterovie.momo.startrail.client.StarTrailClient;
import com.asterovie.momo.startrail.client.StarTrailMod;
import com.asterovie.momo.startrail.client.config.ConfigManager;
import com.asterovie.momo.startrail.client.image.MapImage;
import com.asterovie.momo.startrail.client.image.MapImageManager;
import com.asterovie.momo.startrail.client.mythic.MythicMob;
import com.asterovie.momo.startrail.client.mythic.MythicMobStore;
import com.asterovie.momo.startrail.client.nav.NavPointMarkerStore;
import com.asterovie.momo.startrail.client.nav.NavigationManager;
import com.asterovie.momo.startrail.client.region.MapRegion;
import com.asterovie.momo.startrail.client.region.PolygonRegion;
import com.asterovie.momo.startrail.client.region.PolygonRegionStore;
import com.asterovie.momo.startrail.client.region.RegionDataStore;
import com.asterovie.momo.startrail.client.region.RegionType;
import com.asterovie.momo.startrail.client.warp.WarpPoint;
import com.asterovie.momo.startrail.client.warp.WarpPointStore;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * Receives the StarTrail Bukkit plugin messages.
 *
 * <p>The Fabric version used {@code ClientPlayNetworking.registerGlobalReceiver}. Forge's
 * equivalent is a {@link SimpleChannel}: registering it also makes Forge announce the
 * channel to the server with a {@code minecraft:register} payload
 * ({@code NetworkHooks#sendMCRegistryPackets}), which is what makes a Bukkit plugin able to
 * deliver {@code startrail:main} messages to this client.
 *
 * <p>Forge prefixes every SimpleChannel message with a one byte discriminator. The plugin
 * already prefixes its payload with a packet-type byte (1..9), so packet types 1..9 are
 * registered as message indices 1..9 and the discriminator byte is reused as the packet type.
 * The index is captured in the decoder, so the handler knows which packet arrived.
 */
public class NetworkHandler {
    public static final ResourceLocation CHANNEL = new ResourceLocation("startrail", "main");
    public static final byte PACKET_HANDSHAKE = 1;
    public static final byte PACKET_REGION_SYNC = 2;
    public static final byte PACKET_REGION_UPDATE = 3;
    public static final byte PACKET_CHUNK_COLORS = 4;
    public static final byte PACKET_MAP_IMAGE = 5;
    public static final byte PACKET_POLYGON_REGIONS = 6;
    public static final byte PACKET_WARPS = 7;
    public static final byte PACKET_WORLD_CHANGE = 8;
    public static final byte PACKET_MYTHIC_MOBS = 9;
    /** 服务端下发的「开始/停止导航」（op 用 /startrail nav <玩家> <x> <z> 触发）。 */
    public static final byte PACKET_NAV_COMMAND = 10;
    /** 服务端下发的「附近 Adyeshach NPC UUID 列表」，用于把 NPC 和真人玩家区分开。 */
    public static final byte PACKET_NPC_LIST = 11;

    private static final String PROTOCOL_VERSION = "1";

    public static final SimpleChannel CHANNEL_IMPL = NetworkRegistry.newSimpleChannel(
            CHANNEL,
            () -> PROTOCOL_VERSION,
            NetworkRegistry.acceptMissingOr(PROTOCOL_VERSION),
            NetworkRegistry.acceptMissingOr(PROTOCOL_VERSION));

    private static NetworkHandler active;
    private static boolean messagesRegistered;

    /**
     * 服务端协议版本，由握手包带上（握手包总是先于其它包发出）。
     *
     * <p>用途：协议 2 起多边形顶点改用 double 传输（支持小数坐标），
     * 之前是 int。按这个版本号决定多边形包的解析方式，
     * 避免「新客户端 + 旧服务端」时整包按错误宽度读取、后续数据全乱。
     * 默认 1 表示还没收到握手（按旧格式解析，最保守）。
     */
    private volatile int serverProtocolVersion = 1;

    private final RegionDataStore regionDataStore;
    private final PolygonRegionStore polygonRegionStore;
    private final WarpPointStore warpPointStore;

    public NetworkHandler(RegionDataStore regionDataStore, PolygonRegionStore polygonRegionStore, WarpPointStore warpPointStore) {
        this.regionDataStore = regionDataStore;
        this.polygonRegionStore = polygonRegionStore;
        this.warpPointStore = warpPointStore;
    }

    /** Raw payload sent by the Bukkit plugin; the type comes from the Forge discriminator byte. */
    public static final class StarTrailPayload {
        public final int type;
        public final byte[] data;

        public StarTrailPayload(int type, byte[] data) {
            this.type = type;
            this.data = data;
        }
    }

    public void register() {
        active = this;
        if (messagesRegistered) {
            return;
        }
        messagesRegistered = true;

        // 注意上界要跟着最大的包类型走，否则新包注册不上、客户端会直接丢弃
        for (int type = PACKET_HANDSHAKE; type <= PACKET_NPC_LIST; type++) {
            final int packetType = type;
            CHANNEL_IMPL.registerMessage(
                    packetType,
                    StarTrailPayload.class,
                    (msg, buf) -> buf.writeBytes(msg.data),
                    buf -> {
                        byte[] data = new byte[buf.readableBytes()];
                        buf.readBytes(data);
                        return new StarTrailPayload(packetType, data);
                    },
                    (msg, contextSupplier) -> {
                        NetworkEvent.Context context = contextSupplier.get();
                        context.enqueueWork(() -> {
                            NetworkHandler handler = active;
                            if (handler != null) {
                                handler.handlePacket(msg.type, msg.data);
                            }
                        });
                        context.setPacketHandled(true);
                    });
        }
        StarTrailMod.LOGGER.info("已注册网络包接收器，通道: {}", CHANNEL);
    }

    /** Runs on the client thread. */
    private void handlePacket(int packetType, byte[] data) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(data));
        if (buf.readableBytes() < 1) {
            StarTrailMod.LOGGER.warn("收到空数据包");
            return;
        }
        Minecraft client = Minecraft.getInstance();
        switch (packetType) {
            case PACKET_HANDSHAKE:
                this.handleHandshake(client, buf);
                break;
            case PACKET_REGION_SYNC:
                this.handleRegionSync(client, buf);
                break;
            case PACKET_REGION_UPDATE:
                this.handleRegionUpdate(client, buf);
                break;
            case PACKET_CHUNK_COLORS:
                StarTrailMod.LOGGER.debug("收到已废弃的 PACKET_CHUNK_COLORS，忽略");
                break;
            case PACKET_MAP_IMAGE:
                this.handleMapImage(client, buf);
                break;
            case PACKET_POLYGON_REGIONS:
                this.handlePolygonRegions(client, buf);
                break;
            case PACKET_WARPS:
                this.handleWarps(client, buf);
                break;
            case PACKET_WORLD_CHANGE:
                this.handleWorldChange(client, buf);
                break;
            case PACKET_MYTHIC_MOBS:
                this.handleMythicMobs(client, buf);
                break;
            case PACKET_NAV_COMMAND:
                this.handleNavCommand(client, buf);
                break;
            case PACKET_NPC_LIST:
                this.handleNpcList(client, buf);
                break;
            default:
                StarTrailMod.LOGGER.warn("未知数据包类型: 0x{}", Integer.toHexString(packetType & 255));
        }
    }

    private void handleHandshake(Minecraft client, FriendlyByteBuf buf) {
        int protocolVersion = buf.readInt();
        // 记下服务端协议版本：多边形包的顶点宽度取决于它（1=int，2+=double）
        this.serverProtocolVersion = protocolVersion;
        String serverId = buf.readUtf();
        double warpIconHideThreshold = buf.readDouble();
        String currentWorld = buf.readUtf();

        boolean showMobHeadFallback;
        try {
            showMobHeadFallback = buf.readBoolean();
        } catch (Exception var10) {
            StarTrailMod.LOGGER.warn("读取 showMobHeadFallback 失败（旧服务端？），用默认值 true");
            showMobHeadFallback = true;
        }

        boolean canTeleportFromMap;
        try {
            canTeleportFromMap = buf.readBoolean();
        } catch (Exception var11) {
            StarTrailMod.LOGGER.warn("读取 canTeleportFromMap 失败（旧服务端？），默认 false");
            canTeleportFromMap = false;
        }

        boolean fallback = showMobHeadFallback;
        boolean canTeleport = canTeleportFromMap;
        client.execute(() -> {
            StarTrailMod.LOGGER.info(
                    "收到服务端握手 - 协议版本: {}, 标识: {}, 传送点消失阈值: {}, 当前世界: {}, 怪物头颅fallback: {}, 大地图传送: {}",
                    new Object[]{protocolVersion, serverId, warpIconHideThreshold, currentWorld, fallback, canTeleport});
            ConfigManager.getInstance().getConfig().worldmap.warpIconHideThreshold = warpIconHideThreshold;
            ConfigManager.getInstance().setCurrentWorld(currentWorld);
            ConfigManager.getInstance().getConfig().general.showMobHeadFallback = fallback;
            StarTrailClient instance = StarTrailClient.getInstance();
            if (instance != null) {
                instance.setCanTeleportFromMap(canTeleport);
            }
        });
    }

    private void handleWorldChange(Minecraft client, FriendlyByteBuf buf) {
        String worldName = buf.readUtf();
        client.execute(() -> {
            StarTrailMod.LOGGER.info("世界切换: {}", worldName);
            ConfigManager.getInstance().setCurrentWorld(worldName);
        });
    }

    private void handleMythicMobs(Minecraft client, FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        List<MythicMob> all = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            String uuid = buf.readUtf();
            String type = buf.readUtf();
            String world = buf.readUtf();
            double x = buf.readDouble();
            double y = buf.readDouble();
            double z = buf.readDouble();
            all.add(new MythicMob(uuid, type, world, x, y, z));
        }

        client.execute(() -> {
            MythicMobStore store = StarTrailClient.getInstance() == null ? null : StarTrailClient.getInstance().getMythicMobStore();
            if (store != null) {
                store.replaceAll(all);
                if (!all.isEmpty()) {
                    StarTrailMod.LOGGER.info("[MythicMobs] 同步 {} 个怪物", all.size());
                }
            }
        });
    }

    private void handleRegionSync(Minecraft client, FriendlyByteBuf buf) {
        int regionCount = buf.readVarInt();
        this.regionDataStore.clear();

        for (int i = 0; i < regionCount; i++) {
            MapRegion region = this.readRegion(buf);
            this.regionDataStore.addOrUpdateRegion(region);
        }

        client.execute(() -> StarTrailMod.LOGGER.info("已同步 {} 个区域", regionCount));
    }

    private void handleRegionUpdate(Minecraft client, FriendlyByteBuf buf) {
        byte operation = buf.readByte();
        MapRegion region = this.readRegion(buf);
        client.execute(() -> {
            switch (operation) {
                case 0:
                    this.regionDataStore.addOrUpdateRegion(region);
                    StarTrailMod.LOGGER.info("区域已添加: {}", region.getName());
                    break;
                case 1:
                    this.regionDataStore.removeRegion(region.getId());
                    StarTrailMod.LOGGER.info("区域已移除: {}", region.getId());
                    break;
                case 2:
                    this.regionDataStore.addOrUpdateRegion(region);
                    StarTrailMod.LOGGER.info("区域已更新: {}", region.getName());
                    break;
                default:
                    StarTrailMod.LOGGER.warn("未知的区域更新操作: {}", operation);
            }
        });
    }

    private void handleMapImage(Minecraft client, FriendlyByteBuf buf) {
        int imageCount = buf.readVarInt();
        List<MapImage> images = new ArrayList<>(imageCount);

        for (int i = 0; i < imageCount; i++) {
            String id = buf.readUtf();
            String fileName = buf.readUtf();
            String world = buf.readUtf();
            int x1 = buf.readInt();
            int z1 = buf.readInt();
            int x2 = buf.readInt();
            int z2 = buf.readInt();
            StarTrailMod.LOGGER.info(
                    "[网络] 接收图片绑定 #{}: id={}, fileName={}, world={}, bounds=({},{})-({},{})",
                    new Object[]{i, id, fileName, world, x1, z1, x2, z2});
            images.add(new MapImage(id, fileName, world, x1, z1, x2, z2));
        }

        client.execute(() -> {
            MapImageManager mgr = StarTrailClient.getInstance() == null ? null : StarTrailClient.getInstance().getMapImageManager();
            if (mgr != null) {
                mgr.setImages(images);
                StarTrailMod.LOGGER.info("已同步 {} 个地图图片绑定", images.size());
                if (!images.isEmpty()) {
                    StarTrailMod.LOGGER.info("图片目录: {}", mgr.getImagesDir().getAbsolutePath());
                }
            } else {
                StarTrailMod.LOGGER.warn("MapImageManager 未初始化，无法处理图片绑定包");
            }
        });
    }

    private void handlePolygonRegions(Minecraft client, FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        List<PolygonRegion> all = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            String id = buf.readUtf();
            String name = buf.readUtf();
            String world = buf.readUtf();
            int vertexCount = buf.readVarInt();
            List<double[]> verts = new ArrayList<>(vertexCount);

            for (int j = 0; j < vertexCount; j++) {
                if (this.serverProtocolVersion >= 2) {
                    // 协议 2+：顶点是 double，区域坐标允许小数
                    double x = buf.readDouble();
                    double z = buf.readDouble();
                    verts.add(new double[]{x, z});
                } else {
                    // 旧服务端（协议 1）：顶点是 int，按 int 读才不会错位
                    int x = buf.readInt();
                    int z = buf.readInt();
                    verts.add(new double[]{x, z});
                }
            }

            int lineColor = buf.readInt();
            int fillColor = buf.readInt();
            boolean showLine = buf.readByte() != 0;
            boolean fillEnabled = buf.readByte() != 0;
            all.add(new PolygonRegion(id, name, world, verts, lineColor, fillColor, showLine, fillEnabled));
        }

        client.execute(() -> {
            this.polygonRegionStore.replaceAll(all);
            StarTrailMod.LOGGER.info("已同步 {} 个多边形区域", all.size());
        });
    }

    private void handleWarps(Minecraft client, FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        List<WarpPoint> all = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            String id = buf.readUtf();
            String name = buf.readUtf();
            String world = buf.readUtf();
            int x = buf.readInt();
            int y = buf.readInt();
            int z = buf.readInt();
            String iconKey = buf.readUtf();
            String descr = "";

            try {
                descr = buf.readUtf();
            } catch (Exception var15) {
                StarTrailMod.LOGGER.warn("[WarpRecv] 读 descr 失败（v1.6.x 服务端？），用空字符串: {}", var15.getMessage());
            }

            all.add(new WarpPoint(id, name, world, x, y, z, iconKey, descr));
        }

        client.execute(() -> {
            this.warpPointStore.replaceAll(all);
            StarTrailMod.LOGGER.info("[WarpRecv] 已同步 {} 个传送点", all.size());

            for (WarpPoint w : all) {
                StarTrailMod.LOGGER.info(
                        "[WarpRecv]   - id={} name='{}' world='{}' ({},{},{}) icon='{}' descr.len={}",
                        new Object[]{w.getId(), w.getName(), w.getWorld(), w.getX(), w.getY(), w.getZ(), w.getIconKey(),
                                w.getDescr() == null ? 0 : w.getDescr().length()});
            }
        });
    }

    /**
     * 服务端下发的导航指令（包类型 10）：/startrail nav <玩家> <x> <z> [名称]。
     *
     * <p>服务端只给目标坐标和名字，寻路与显示全部在客户端完成。
     * 名称字段是后加的，读失败时退回空串（兼容只发坐标的服务端版本）。
     */
    private void handleNavCommand(Minecraft client, FriendlyByteBuf buf) {
        boolean stop = buf.readBoolean();
        double x = buf.readDouble();
        double z = buf.readDouble();
        String label = "";
        // 以下是后加字段，老服务端不发：读不到就当作「未指定 Y」
        double y = Double.NaN;
        // 操作模式：0=停止 1=导航 2=只创建标记点 3=清空全部。
        // 老服务端不发这个字段，按 stop 推断（stop ? 0 : 1），行为与旧版一致。
        int mode = -1;
        try {
            if (buf.isReadable()) {
                label = buf.readUtf();
            }
            if (buf.isReadable()) {
                boolean hasY = buf.readBoolean();
                // 注意：服务端**无论 hasY 真假都会写一个 double 占位**（writeDouble(hasY ? y : 0.0)），
                // 所以这里必须无条件读掉这 8 字节，否则后续字段全部错位——
                // 曾经写成 `if (hasY) y = readDouble()`，导致 hasY=false 时 mode 读到了 y 的字节。
                if (buf.isReadable()) {
                    double rawY = buf.readDouble();
                    y = hasY ? rawY : Double.NaN;
                }
            }
            if (buf.isReadable()) {
                mode = buf.readByte();
            }
        } catch (Exception var9) {
            StarTrailMod.LOGGER.warn("[NavRecv] 读取导航点名称/Y/模式 失败，按默认值处理: {}", var9.getMessage());
        }

        // 老服务端没发 mode 时的兜底
        final int op = mode >= 0 ? mode : (stop ? 0 : 1);

        final String navLabel = label;
        final double navY = y;
        StarTrailMod.LOGGER.info("[NavRecv] 收到服务端导航指令: op={} stop={} ({}, {}, {}) label='{}'",
                new Object[]{op, stop, x, navY, z, navLabel});
        client.execute(() -> {
            StarTrailClient startrail = StarTrailClient.getInstance();
            NavigationManager nav = startrail != null ? startrail.getNavigationManager() : null;
            if (nav == null || client.player == null) {
                return;
            }

            // 清空全部：标记点 + 正在进行的导航
            if (op == 3) {
                NavPointMarkerStore markers = startrail.getNavPointMarkerStore();
                if (markers != null) {
                    markers.clear();
                }
                nav.stopNav();
                client.player.displayClientMessage(
                        Component.literal("\u00a7e[\u5bfc\u822a] \u670d\u52a1\u5668\u5df2\u6e05\u7a7a\u6240\u6709\u5bfc\u822a\u4e0e\u6807\u8bb0\u70b9"), false);
                return;
            }

            // 只创建标记点：不导航、不画路径、不判到达，可同时存在多个
            if (op == 2) {
                NavPointMarkerStore markers = startrail.getNavPointMarkerStore();
                if (markers == null) {
                    return;
                }

                String world = ConfigManager.getInstance().getCurrentWorld();
                markers.add(new NavPointMarkerStore.Marker(x, navY, z, navLabel, world));
                String shown = navLabel.isEmpty() ? ("(" + fmt(x) + ", " + fmt(z) + ")") : navLabel;
                client.player.displayClientMessage(
                        Component.literal("\u00a7a[\u5bfc\u822a] \u5df2\u6807\u8bb0\u70b9\uff1a\u00a7f" + shown
                                + "\u00a7a\uff08\u5171 " + markers.size() + " \u4e2a\uff09"), false);
                return;
            }

            if (stop || op == 0) {
                nav.stopNav();
                client.player.displayClientMessage(Component.literal("\u00a7e[\u5bfc\u822a] \u670d\u52a1\u5668\u5df2\u505c\u6b62\u4f60\u7684\u5bfc\u822a"), false);
                return;
            }

            // mode 4 = 只要路径、不要屏幕标点（navpath）；其余导航模式正常显示标点
            boolean wantMarker = op != 4;
            if (nav.startNav(x, navY, z, navLabel, wantMarker)) {
                String shown = navLabel.isEmpty() ? ("(" + fmt(x) + ", " + fmt(z) + ")") : navLabel;
                String hint = wantMarker ? "\u00a7a\uff0c\u8bf7\u8ddf\u968f\u7ea2\u77f3\u7c92\u5b50" : "\u00a7a\uff0c\u8bf7\u8ddf\u968f\u7ea2\u77f3\u7c92\u5b50\u8def\u5f84";
                client.player.displayClientMessage(
                        Component.literal("\u00a7a[\u5bfc\u822a] \u670d\u52a1\u5668\u5f00\u59cb\u5bfc\u822a\uff1a\u00a7f" + shown + hint), false);
            } else {
                client.player.displayClientMessage(
                        Component.literal("\u00a7c[\u5bfc\u822a] \u670d\u52a1\u5668\u4e0b\u53d1\u7684\u5bfc\u822a\u5931\u8d25\uff1a" + nav.getLastError()), false);
            }
        });
    }

    /** 坐标显示：整数去掉小数尾巴（58.0 -> 58）。 */
    private static String fmt(double v) {
        return v == Math.floor(v) && !Double.isInfinite(v) ? String.valueOf((long)v) : String.valueOf(v);
    }

    /**
     * 服务端下发的附近 Adyeshach NPC 列表（包类型 11）。
     *
     * <p>只用来区分「这是 NPC 而不是真人」：Adyeshach 的 NPC 是 PLAYER 类型实体，
     * 客户端地图原本会把它们当其他玩家画头像。收到后整表替换本地集合。
     */
    private void handleNpcList(Minecraft client, FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (int i = 0; i < count; i++) {
            try {
                ids.add(buf.readUtf());
            } catch (Exception e) {
                StarTrailMod.LOGGER.warn("[NpcRecv] 读取第 {} 个 NPC UUID 失败，跳过: {}", i, e.getMessage());
                break;
            }
        }

        StarTrailMod.LOGGER.debug("[NpcRecv] 收到 {} 个 NPC 标识", ids.size());
        client.execute(() -> {
            StarTrailClient startrail = StarTrailClient.getInstance();
            if (startrail != null && startrail.getNpcStore() != null) {
                startrail.getNpcStore().replaceAll(ids);
            }
        });
    }
    private MapRegion readRegion(FriendlyByteBuf buf) {
        String id = buf.readUtf();
        String name = buf.readUtf();
        String world = buf.readUtf();
        double minX;
        double minZ;
        double maxX;
        double maxZ;
        double minY;
        double maxY;
        if (this.serverProtocolVersion >= 2) {
            // 协议 2+：矩形区域的边界也用 double，支持小数坐标
            minX = buf.readDouble();
            minZ = buf.readDouble();
            maxX = buf.readDouble();
            maxZ = buf.readDouble();
            minY = buf.readDouble();
            maxY = buf.readDouble();
        } else {
            // 旧服务端（协议 1）：全部是整型
            minX = buf.readInt();
            minZ = buf.readInt();
            maxX = buf.readInt();
            maxZ = buf.readInt();
            minY = buf.readShort();
            maxY = buf.readShort();
        }
        RegionType type = RegionType.fromOrdinal(buf.readByte());
        int borderColor = buf.readInt();
        int fillColor = buf.readInt();
        float borderWidth = buf.readFloat();
        String description = buf.readUtf();
        return new MapRegion(id, name, world, minX, minZ, maxX, maxZ, minY, maxY, type, borderColor, fillColor, borderWidth, description);
    }
}
