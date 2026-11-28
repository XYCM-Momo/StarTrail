package com.asterovie.momo.startrail.client.nav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 「创建点」指令产生的独立标记点集合。
 *
 * <p>与导航（{@link NavigationManager}）分开：
 * <ul>
 *   <li>导航：一个终点，会算路径、铺地面粒子、做到达判定，同一时刻只能有一个；</li>
 *   <li>标记点：只是把位置标在屏幕上（与导航用同一套绘制），不导航、不画路径、不判到达，
 *       <b>可以同时存在多个</b>。</li>
 * </ul>
 *
 * <p>清空指令会把这个集合与导航一并清掉。
 */
public final class NavPointMarkerStore {
   /**
    * 一个标记点。
    *
    * <p>{@code y} 用 {@link Double#NaN} 表示「未指定高度」——
    * 渲染时按客户端本地推断（与导航的 hasY 语义一致）。
    */
   public static final class Marker {
      private final double x;
      private final double z;
      private final double y;
      private final String label;
      private final String world;

      public Marker(double x, double y, double z, String label, String world) {
         this.x = x;
         this.y = y;
         this.z = z;
         this.label = label == null ? "" : label;
         this.world = world == null ? "" : world;
      }

      public double getX() {
         return this.x;
      }

      public double getZ() {
         return this.z;
      }

      /** 未指定高度时返回 {@link Double#NaN}。 */
      public double getY() {
         return this.y;
      }

      public boolean hasY() {
         return !Double.isNaN(this.y);
      }

      public String getLabel() {
         return this.label;
      }

      /** 创建该标记时玩家所在世界；空字符串表示「不限世界」。 */
      public String getWorld() {
         return this.world;
      }
   }

   private final List<Marker> markers = new ArrayList<>();

   /**
    * 到达判定阈值，与 {@link NavigationManager} 保持一致：
    * 水平 3 格内；垂直方向按是否指定 Y 分别取 3 / 6 格。
    */
   private static final double ARRIVE_HORIZONTAL = 3.0;
   private static final double ARRIVE_VERTICAL_EXPLICIT = 3.0;
   private static final double ARRIVE_VERTICAL_INFERRED = 6.0;
   /** 调试日志节流（毫秒），避免每 tick 刷屏。 */
   private static long lastDbgMs = 0L;
   /** 到达判定调试日志开关（默认关；排查问题时改 true）。 */
   private static final boolean DEBUG_ARRIVE = false;

   /** 添加一个标记点；同一位置（XZ 相同且标签相同）不重复添加。 */
   public synchronized void add(Marker marker) {
      if (marker == null) {
         return;
      }

      for (Marker m : this.markers) {
         if (Math.abs(m.getX() - marker.getX()) < 0.01
            && Math.abs(m.getZ() - marker.getZ()) < 0.01
            && m.getLabel().equals(marker.getLabel())) {
            return;
         }
      }

      this.markers.add(marker);
   }

   /** 清空全部标记点。 */
   public synchronized void clear() {
      this.markers.clear();
   }

   /**
    * 移除玩家已经到达的标记点，返回被移除的那些（用于提示）。
    *
    * @param px      玩家 X
    * @param py      玩家 Y
    * @param pz      玩家 Z
    * @param surfaceY 用于把「未指定 Y 的标记」换算成实际高度（通常传 NavigationManager.resolveSurfaceY）
    */
   public synchronized List<Marker> removeArrived(double px, double py, double pz, java.util.function.ToDoubleBiFunction<Double, Double> surfaceY) {
      if (this.markers.isEmpty()) {
         return Collections.emptyList();
      }

      List<Marker> removed = new ArrayList<>();
      java.util.Iterator<Marker> it = this.markers.iterator();
      while (it.hasNext()) {
         Marker m = it.next();

         double dx = px - m.getX();
         double dz = pz - m.getZ();
         double horizSq = dx * dx + dz * dz;
         double horiz = Math.sqrt(horizSq);

         double ty = m.hasY()
            ? m.getY()
            : (surfaceY != null ? surfaceY.applyAsDouble(m.getX(), m.getZ()) : py);
         double dy = Math.abs(py - ty);
         double verticalLimit = m.hasY() ? ARRIVE_VERTICAL_EXPLICIT : ARRIVE_VERTICAL_INFERRED;

         // 调试日志（默认关闭）：排查「走到却不消失」时把 DEBUG_ARRIVE 改成 true。
         // 之前定位这个问题就是靠它，改动时**保留**这段，别删。
         if (DEBUG_ARRIVE) {
            long nowMs = System.currentTimeMillis();
            if (nowMs - lastDbgMs >= 1000L) {
               lastDbgMs = nowMs;
               com.asterovie.momo.startrail.client.StarTrailMod.LOGGER.info(
                  "[NavPoint-dbg] marker='{}' ({},{},{}) hasY={} player=({},{},{}) horiz={} dy={} limit={}",
                  new Object[]{m.getLabel(), m.getX(), m.getY(), m.getZ(), m.hasY(),
                     px, py, pz, String.format("%.2f", horiz), String.format("%.2f", dy), verticalLimit});
            }
         }

         if (horizSq >= ARRIVE_HORIZONTAL * ARRIVE_HORIZONTAL) {
            continue;
         }

         if (dy <= verticalLimit) {
            it.remove();
            removed.add(m);
            continue;
         }

         // 兜底：水平已经很近（1.5 格内）时不再苛求高度差
         if (horizSq <= 1.5 * 1.5) {
            it.remove();
            removed.add(m);
         }
      }

      return removed;
   }

   public synchronized int size() {
      return this.markers.size();
   }

   public synchronized boolean isEmpty() {
      return this.markers.isEmpty();
   }

   /** 取快照，避免渲染时持有锁。 */
   public synchronized List<Marker> snapshot() {
      return Collections.unmodifiableList(new ArrayList<>(this.markers));
   }
}
