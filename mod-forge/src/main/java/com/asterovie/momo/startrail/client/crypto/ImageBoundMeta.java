package com.asterovie.momo.startrail.client.crypto;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 地图图片的坐标绑定信息（随图片**一起加密**存进 .startrail / .mmap）。
 *
 * <p>有了它，图片自带「覆盖哪片世界坐标」的信息，编辑器打开图片就能直接还原绑定范围，
 * 不用再去翻 {@code images.yml} 或手动填。
 *
 * <p>序列化格式是一段 UTF-8 文本，每行 {@code key=value}；只包含非空字段：
 * <pre>
 * minX=-429
 * minZ=-231
 * maxX=431
 * maxZ=1315
 * world=world
 * key=main_map
 * </pre>
 *
 * <p>坐标用 double 存（区域/传送点全链路都是 double，小数不能丢）。
 */
public final class ImageBoundMeta {
   private Double minX;
   private Double minZ;
   private Double maxX;
   private Double maxZ;
   private String world;
   private String key;

   public ImageBoundMeta() {
   }

   public ImageBoundMeta(double minX, double minZ, double maxX, double maxZ, String world, String key) {
      this.minX = minX;
      this.minZ = minZ;
      this.maxX = maxX;
      this.maxZ = maxZ;
      this.world = world;
      this.key = key;
   }

   /** 是否至少包含一组完整的坐标。 */
   public boolean isEmpty() {
      return this.minX == null || this.minZ == null || this.maxX == null || this.maxZ == null;
   }

   public boolean hasBounds() {
      return !this.isEmpty();
   }

   public double getMinX() {
      return this.minX == null ? 0.0 : this.minX;
   }

   public double getMinZ() {
      return this.minZ == null ? 0.0 : this.minZ;
   }

   public double getMaxX() {
      return this.maxX == null ? 0.0 : this.maxX;
   }

   public double getMaxZ() {
      return this.maxZ == null ? 0.0 : this.maxZ;
   }

   public String getWorld() {
      return this.world == null ? "" : this.world;
   }

   public String getKey() {
      return this.key == null ? "" : this.key;
   }

   public void setWorld(String world) {
      this.world = world;
   }

   public void setKey(String key) {
      this.key = key;
   }

   /** 序列化成 UTF-8 字节。 */
   public byte[] toBytes() {
      StringBuilder sb = new StringBuilder();
      if (this.minX != null) sb.append("minX=").append(fmt(this.minX)).append('\n');
      if (this.minZ != null) sb.append("minZ=").append(fmt(this.minZ)).append('\n');
      if (this.maxX != null) sb.append("maxX=").append(fmt(this.maxX)).append('\n');
      if (this.maxZ != null) sb.append("maxZ=").append(fmt(this.maxZ)).append('\n');
      if (this.world != null && !this.world.isEmpty()) sb.append("world=").append(this.world).append('\n');
      if (this.key != null && !this.key.isEmpty()) sb.append("key=").append(this.key).append('\n');
      return sb.toString().getBytes(StandardCharsets.UTF_8);
   }

   /** 解析 UTF-8 字节；无法识别时返回 null。 */
   public static ImageBoundMeta fromBytes(byte[] data) {
      if (data == null || data.length == 0) {
         return null;
      }

      ImageBoundMeta meta = new ImageBoundMeta();
      Map<String, String> map = new HashMap<>();
      String text = new String(data, StandardCharsets.UTF_8);
      for (String line : text.split("\n")) {
         String s = line.trim();
         if (s.isEmpty()) {
            continue;
         }

         int eq = s.indexOf('=');
         if (eq > 0) {
            map.put(s.substring(0, eq).trim(), s.substring(eq + 1).trim());
         }
      }

      meta.minX = parse(map.get("minX"));
      meta.minZ = parse(map.get("minZ"));
      meta.maxX = parse(map.get("maxX"));
      meta.maxZ = parse(map.get("maxZ"));
      meta.world = map.get("world");
      meta.key = map.get("key");
      return meta.isEmpty() ? null : meta;
   }

   private static Double parse(String s) {
      if (s == null || s.isEmpty()) {
         return null;
      }

      try {
         return Double.parseDouble(s);
      } catch (NumberFormatException e) {
         return null;
      }
   }

   /** 整数去掉小数尾巴（-429.0 -> -429），小数保留原样。 */
   private static String fmt(double v) {
      if (v == Math.floor(v) && !Double.isInfinite(v) && Math.abs(v) < 1.0E15) {
         return String.valueOf((long)v);
      }

      return String.valueOf(v);
   }

   @Override
   public String toString() {
      return "ImageBoundMeta{(" + this.getMinX() + ", " + this.getMinZ() + ") - ("
         + this.getMaxX() + ", " + this.getMaxZ() + ") world=" + this.getWorld() + " key=" + this.getKey() + "}";
   }
}
