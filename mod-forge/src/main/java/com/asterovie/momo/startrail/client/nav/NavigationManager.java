package com.asterovie.momo.startrail.client.nav;

import com.asterovie.momo.startrail.client.config.ConfigManager;
import com.asterovie.momo.startrail.client.waypoint.Waypoint;
import com.asterovie.momo.startrail.client.waypoint.WaypointStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.Heightmap;
import org.joml.Vector3f;

/**
 * 客户端导航：目标点 + 点位图 + 最短路径。
 *
 * <p>路径生成（全程客户端）：玩家 → 前方最近的入口点位 →（点位图 Dijkstra 最短路径）→
 * 离目标最近的点位 → 目标点。**玩家已经走过的点位不再接入路径**（自动换成前方未走过的
 * 节点进网络），只有整条点位网络都在玩家身后时才直接直线连目标（终点冲刺）。
 * 路径用原版红石粒子（DUST 红色）在游戏内显示，同时提供给大地图/小地图绘制折线。
 */
public class NavigationManager {
   private final WaypointStore waypointStore;
   private boolean active = false;
   private String navWorld = null;
   private double targetX;
   private double targetZ;
   /** 目标地表高度：启动时按目标坐标查高度图得出（参照 /startrail tp 的 Y 自判断）。 */
   private double targetY = 64.0;
   /** 当前导航世界的点位（启动时加载缓存，供每 5 tick 重算路径）。 */
   private List<Waypoint> wps = new ArrayList<>();
   private String lastError = "";
   /** 目标名称（服务端下发的导航点名字；本地指令导航时为空，标点只显示坐标与距离）。 */
   private String targetLabel = "";
   /**
    * 目标 Y 是否由外部指定（服务端 /startrail nav 带了 Y）。
    * true = 直接用 targetY，不再按地表推断——楼内/洞穴点位需要它。
    */
   private boolean targetYExplicit = false;
   /**
    * 本次导航是否显示屏幕标点。
    *
    * <p>``navpath`` 只要地面路径、不要屏幕标点，就把它设为 false；
    * 与 ``config.nav.showMarker``（全局开关）是「与」的关系——全局关了照样不显示。
    */
   private boolean showMarkerForThisNav = true;
   /** 导航开始时的视角平滑转向器（只影响朝向，不影响寻路）。 */
   private final NavViewTurner viewTurner = new NavViewTurner();
   private final List<double[]> path = new ArrayList<>();
   private static final int PARTICLE_PER_TICK = 100;
   private static final int PARTICLE_INTERVAL_TICKS = 4;
   /** 路径实时刷新间隔（tick）。 */
   private static final int PATH_REFRESH_TICKS = 5;
   /** 到达判定：水平半径（格）。与原逻辑一致（3 格）。 */
   private static final double ARRIVE_HORIZONTAL = 3.0;
   /** 到达判定：显式指定 Y 时的垂直容差（格）。楼内点位要精确，站在楼下不算到达。 */
   private static final double ARRIVE_VERTICAL_EXPLICIT = 3.0;
   /** 到达判定：未指定 Y 时的垂直容差（格）。Y 是推断的地表高度，放宽避免永远结束不了。 */
   private static final double ARRIVE_VERTICAL_INFERRED = 6.0;

   public NavigationManager(WaypointStore waypointStore) {
      this.waypointStore = waypointStore;
   }

   public boolean isActive() {
      return this.active;
   }

   public String getNavWorld() {
      return this.navWorld;
   }

   public double getTargetX() {
      return this.targetX;
   }

   public double getTargetZ() {
      return this.targetZ;
   }
   public double getTargetY() {
      return this.targetY;
   }

   /** 玩家到目标的直线距离（米）；未导航或不在游戏中时返回 0。 */
   public double getDistanceToTarget() {
      Minecraft client = Minecraft.getInstance();
      if (!this.active || client.player == null) {
         return 0.0;
      }

      double dx = client.player.getX() - this.targetX;
      double dy = client.player.getY() - this.targetY;
      double dz = client.player.getZ() - this.targetZ;
      return Math.sqrt(dx * dx + dy * dy + dz * dz);
   }

   public List<double[]> getPath() {
      return this.path;
   }

   /** 目标名称；没有则为空字符串（标点据此决定是否显示名字）。 */
   /** 视角转向器；由客户端逐帧渲染驱动（见 StarTrailClient.onRenderGui）。 */
   public NavViewTurner getViewTurner() {
      return this.viewTurner;
   }

   /** 本次导航是否应该显示屏幕标点（见 ``showMarkerForThisNav``）。 */
   public boolean isShowMarkerForThisNav() {
      return this.showMarkerForThisNav;
   }

   public String getTargetLabel() {
      return this.targetLabel;
   }

   public String getLastError() {
      return this.lastError;
   }

   /** 发起导航；失败返回 false，原因见 {@link #getLastError()}。 */
   public boolean startNav(double targetX, double targetZ) {
      return this.startNav(targetX, targetZ, null);
   }

   /**
    * 发起导航并带上目标名称（不指定 Y，按地表高度推断）。
    *
    * @param label 导航点名称（服务端 /startrail nav 下发；本地指令传 null 即可）。
    *              只用于屏幕标点与聊天提示，不参与寻路。
    */
   public boolean startNav(double targetX, double targetZ, String label) {
      return this.startNav(targetX, Double.NaN, targetZ, label);
   }

   /**
    * 发起导航，可精确指定目标 Y。
    *
    * @param targetY 目标 Y；传 {@link Double#NaN} 表示不指定，由客户端按该列地表高度推断。
    *                指定了就严格用它——建筑物内部、地下室、洞穴里的点位必须靠它，
    *                否则会按「该列最高方块」（屋顶）计算，终点跑到楼上。
    */
   public boolean startNav(double targetX, double targetY, double targetZ, String label) {
      return this.startNav(targetX, targetY, targetZ, label, true);
   }

   /**
    * 发起导航。
    *
    * @param showMarker 是否显示屏幕标点（地面粒子路径不受它影响）。
    *                   ``navpath`` 传 false —— 只要路径、不要标点。
    */
   public boolean startNav(double targetX, double targetY, double targetZ, String label, boolean showMarker) {
      this.showMarkerForThisNav = showMarker;
      boolean explicitY = !Double.isNaN(targetY);
      Minecraft client = Minecraft.getInstance();
      if (client.player == null || client.level == null) {
         this.lastError = "\u5f53\u524d\u4e0d\u5728\u6e38\u620f\u4e2d";
         return false;
      }

      this.waypointStore.reload();
      String world = ConfigManager.getInstance().getCurrentWorld();
      if (world == null) {
         this.lastError = "\u5c1a\u672a\u8fde\u63a5\u670d\u52a1\u5668";
         return false;
      }

      List<Waypoint> wps = this.waypointStore.getForWorld(world);
      if (wps.isEmpty()) {
         this.lastError = "\u5f53\u524d\u4e16\u754c\u6ca1\u6709\u70b9\u4f4d\uff08\u7f3a\u5c11 .minecraft/startrail/waypoints/ \u914d\u7f6e\uff09";
         return false;
      }

      this.wps = wps;
      this.targetX = targetX;
      this.targetZ = targetZ;
      this.targetLabel = label == null ? "" : label;
      this.targetYExplicit = explicitY;
      // 指定了 Y 就用指定的；没指定才按地表推断（参照 /startrail tp 的 Y 自判断）
      this.targetY = explicitY ? targetY : this.findSurfaceY(targetX, targetZ);
      this.active = true;
      this.navWorld = world;

      if (!this.rebuildPath(client.player.getX(), client.player.getY(), client.player.getZ())) {
         this.active = false;
         this.navWorld = null;
         this.wps = new ArrayList<>();
         this.targetLabel = "";
         this.targetYExplicit = false;
         this.lastError = "\u70b9\u4f4d\u4e4b\u95f4\u6ca1\u6709\u8fde\u901a\u8def\u5f84\uff08\u8bf7\u5148\u7528 /startrail waypoint link \u8fde\u901a\uff09";
         return false;
      }

      // 导航真正生效后，把视角平滑转向目标（只改朝向，不动位置、不影响寻路）
      this.viewTurner.start(client.player, this.targetX, this.targetY, this.targetZ);

      this.lastError = "";
      return true;
   }

   /**
    * 按当前玩家位置重算路径（玩家 → 前方入口点位 →（Dijkstra）→ 目标点）。
    * 核心原则：**玩家已经走过的点位（在玩家身后）不再接入路径**，入口自动选前方
    * 未走过的节点；只有整条点位网络都在身后时才直接直线连目标。
    * 返回 false 表示无连通路径（此时保留旧路径不动）。
    */
   private boolean rebuildPath(double px, double py, double pz) {
      if (!this.active) {
         return false;
      }

      // 目标区块随接近加载后，自动把目标高度校正为真实地表（远处目标渐进修正）。
      // 但外部明确指定了 Y 时不能覆盖：楼内/洞穴点位一旦被改成屋顶高度，终点就跑到楼上去了。
      if (!this.targetYExplicit) {
         this.targetY = this.findSurfaceY(this.targetX, this.targetZ);
      }

      Waypoint targetWp = nearest(this.wps, this.targetX, this.targetZ);

      // 终点侧：离目标最近的节点也已在玩家身后 = 玩家已经走过整条点位网络
      //（比如目标在点位网络尽头之外、玩家已走到最后一段），此时没有节点可跟，
      // 直接直线连目标（真正的终点冲刺，不会中途乱拉直线）。
      if (targetWp == null || isBehind(targetWp, px, pz)) {
         this.path.clear();
         this.path.add(new double[]{px, py, pz});
         this.path.add(new double[]{this.targetX, this.targetY, this.targetZ});
         return true;
      }

      // 反向 Dijkstra（从 targetWp 出发）：得到每个节点沿网络到目标的最短距离
      DijkstraResult res = dijkstra(this.wps, targetWp);

      // 入口节点：前方还没走过的节点里，选「离玩家最近」的那个当入口（沿网络走到目标）。
      // 注意不要用「直线距离+网络距离」评分选入口——目标侧节点网络距离为 0，评分几乎
      // 总是最小，路径就会退化成「玩家→离目标最近的节点→目标」，绕过中间的路线网络
      // （直线链上各节点评分恰好相等，平局被 targetWp 抢走，更会稳定触发）。
      Waypoint entry = null;
      double bestD = Double.MAX_VALUE;
      for (Waypoint wp : this.wps) {
         if (isBehind(wp, px, pz)) {
            continue; // 走过的节点不再接入路径
         }
         if (!res.dist.containsKey(wp.getId())) {
            continue; // 到目标不可达的节点不参与
         }
         double d = wp.dist2D(px, pz);
         if (d < bestD) {
            bestD = d;
            entry = wp;
         }
      }

      if (entry == null) {
         // 前方没有任何可达节点（理论上只在玩家已越过全部节点时发生）：直线连目标
         this.path.clear();
         this.path.add(new double[]{px, py, pz});
         this.path.add(new double[]{this.targetX, this.targetY, this.targetZ});
         return true;
      }

      List<Waypoint> route = reconstruct(this.wps, res.prev, entry, targetWp);
      if (route.isEmpty()) {
         return false;
      }

      this.path.clear();
      this.path.add(new double[]{px, py, pz});
      for (Waypoint wp : route) {
         this.path.add(new double[]{wp.getX(), wp.getY(), wp.getZ()});
      }

      this.path.add(new double[]{this.targetX, this.targetY, this.targetZ});
      return true;
   }

   /** 节点是否在玩家身后（相对玩家→目标方向，夹角 > 90° 即视为已走过）。 */
   private boolean isBehind(Waypoint wp, double px, double pz) {
      double toTargetX = this.targetX - px;
      double toTargetZ = this.targetZ - pz;
      double toWpX = wp.getX() - px;
      double toWpZ = wp.getZ() - pz;
      return toTargetX * toWpX + toTargetZ * toWpZ < 0.0;
   }

   /**
    * 目标坐标的地表高度（参照服务端 /startrail tp 的 Y 自判断）：
    * 目标区块已加载时取 MOTION_BLOCKING 最高方块 Y（即方块顶部所在高度，粒子再 +0.2 悬空可见）；
    * 未加载/未知时退回玩家当前高度（客户端不能同步加载远距离区块）。
    */
   /** 按地表推断某个 XZ 的高度（标记点未指定 Y 时复用）。 */
   public double resolveSurfaceY(double tx, double tz) {
      return this.findSurfaceY(tx, tz);
   }

   private double findSurfaceY(double tx, double tz) {
      Minecraft client = Minecraft.getInstance();
      if (client.player == null || client.level == null) {
         return 64.0;
      }

      int cx = (int)Math.floor(tx);
      int cz = (int)Math.floor(tz);
      if (client.level.hasChunk(cx >> 4, cz >> 4)) {
         int y = client.level.getHeight(Heightmap.Types.MOTION_BLOCKING, cx, cz);
         if (y > client.level.getMinBuildHeight()) {
            return (double)y;
         }
      }

      return client.player.getY();
   }

   public void stopNav() {
      this.active = false;
      this.navWorld = null;
      this.path.clear();
      this.wps = new ArrayList<>();
      this.targetLabel = "";
      this.targetYExplicit = false;
      // 导航结束了就别再动玩家视角
      this.viewTurner.cancel();
   }

   /** 客户端 tick：路径每 5 tick 重算（跟随玩家移动）；生成粒子；到达目的地自动停止。 */
   public void tick() {
      if (!this.active) {
         return;
      }

      Minecraft client = Minecraft.getInstance();
      if (client.player == null || client.level == null) {
         this.stopNav();
         return;
      }

      String world = ConfigManager.getInstance().getCurrentWorld();
      if (world == null || !world.equals(this.navWorld)) {
         return; // 在其它世界保持挂起，回到导航世界继续
      }

      // 实时刷新：玩家到最近点位的线段随移动更新
      if (client.player.tickCount % PATH_REFRESH_TICKS == 0) {
         this.rebuildPath(client.player.getX(), client.player.getY(), client.player.getZ());
      }


      // 到达判定：水平与垂直都要够近（见 isArrived，屏幕标点也用同一个判据）
      if (client.player != null && this.isArrived(client.player)) {
         this.stopNav();
         client.player.displayClientMessage(Component.literal("\u00a7a[\u5bfc\u822a] \u5df2\u5230\u8fbe\u76ee\u7684\u5730"), false);
         return;
      }

      if (client.player.tickCount % PARTICLE_INTERVAL_TICKS == 0) {
         this.spawnParticles(client);
      }
   }

   /**
    * 判定玩家是否已经到达导航目标：**水平与垂直都必须够近**。
    *
    * <p>只比 X/Z 的话，站在楼内点位的正下方（水平距离 0）会被误判为已到达，
    * 人却还在楼下。垂直容差分两档：
    * <ul>
    *   <li>服务端显式指定了 Y → 3 格（要精确，楼下不算到达）；</li>
    *   <li>未指定 Y（Y 是按地表推断的）→ 6 格，避免斜坡/台阶/洞口附近的推断偏差
    *       导致「人到了却永远结束不了」。</li>
    * </ul>
    * 屏幕标点复用同一个判据，保证「标点消失」与「导航结束」是同一个时刻。
    */
   public boolean isArrived(Player player) {
      if (!this.active || player == null) {
         return false;
      }

      double dx = player.getX() - this.targetX;
      double dz = player.getZ() - this.targetZ;
      double dy = player.getY() - this.targetY;
      if (dx * dx + dz * dz >= ARRIVE_HORIZONTAL * ARRIVE_HORIZONTAL) {
         return false;
      }

      double verticalLimit = this.targetYExplicit ? ARRIVE_VERTICAL_EXPLICIT : ARRIVE_VERTICAL_INFERRED;
      return Math.abs(dy) <= verticalLimit;
   }

   private void spawnParticles(Minecraft client) {
      if (this.path.size() < 2) {
         return;
      }

      double total = pathLength();
      if (total <= 0.0) {
         return;
      }

      int phase = (client.player.tickCount / PARTICLE_INTERVAL_TICKS) % 2;
      DustParticleOptions dust = new DustParticleOptions(new Vector3f(1.0F, 0.1F, 0.1F), 1.0F);

      for (int i = 0; i < PARTICLE_PER_TICK; i++) {
         double f = ((double)i + 0.5 + (double)phase) / (double)PARTICLE_PER_TICK;
         if (f > 1.0) {
            f -= 1.0;
         }

         double[] p = this.pointAt(f);
         client.level.addAlwaysVisibleParticle(dust, p[0], p[1] + 0.2, p[2], 0.0, 0.0, 0.0);
      }
   }

   private double pathLength() {
      double total = 0.0;
      for (int i = 0; i < this.path.size() - 1; i++) {
         double[] a = this.path.get(i);
         double[] b = this.path.get(i + 1);
         double dx = b[0] - a[0];
         double dy = b[1] - a[1];
         double dz = b[2] - a[2];
         total += Math.sqrt(dx * dx + dy * dy + dz * dz);
      }

      return total;
   }

   /** 在折线上按比例取点（线性插值）。 */
   private double[] pointAt(double fraction) {
      int n = this.path.size();
      double total = 0.0;
      double[] segLen = new double[n - 1];
      for (int i = 0; i < n - 1; i++) {
         double[] a = this.path.get(i);
         double[] b = this.path.get(i + 1);
         double dx = b[0] - a[0];
         double dy = b[1] - a[1];
         double dz = b[2] - a[2];
         segLen[i] = Math.sqrt(dx * dx + dy * dy + dz * dz);
         total += segLen[i];
      }

      double target = fraction * total;
      double acc = 0.0;
      for (int i = 0; i < n - 1; i++) {
         if (acc + segLen[i] >= target || i == n - 2) {
            double t = segLen[i] <= 1.0E-6 ? 0.0 : (target - acc) / segLen[i];
            double[] a = this.path.get(i);
            double[] b = this.path.get(i + 1);
            return new double[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t};
         }

         acc += segLen[i];
      }

      double[] last = this.path.get(n - 1);
      return new double[]{last[0], last[1], last[2]};
   }

   private static Waypoint nearest(List<Waypoint> wps, double x, double z) {
      Waypoint best = null;
      double bestD = Double.MAX_VALUE;
      for (Waypoint wp : wps) {
         double d = wp.dist2D(x, z);
         if (d < bestD) {
            bestD = d;
            best = wp;
         }
      }

      return best;
   }

   /** Dijkstra 结果：dist = 各节点到源点的最短距离，prev = 回溯链（指向更靠近源点的一侧）。 */
   private static class DijkstraResult {
      final Map<String, Double> dist = new HashMap<>();
      final Map<String, String> prev = new HashMap<>();
   }

   /** 从 source 出发跑一遍 Dijkstra（3D 距离为权重，双向边；同层≈2D，跨层按高度计权），供路径回溯复用。 */
   private static DijkstraResult dijkstra(List<Waypoint> wps, Waypoint source) {
      DijkstraResult r = new DijkstraResult();
      Map<String, Waypoint> byId = new HashMap<>();
      for (Waypoint wp : wps) {
         byId.put(wp.getId(), wp);
      }

      Set<String> done = new HashSet<>();
      PriorityQueue<Waypoint> pq = new PriorityQueue<>(
         Comparator.comparingDouble(w -> r.dist.getOrDefault(w.getId(), Double.MAX_VALUE))
      );
      r.dist.put(source.getId(), 0.0);
      pq.add(source);

      while (!pq.isEmpty()) {
         Waypoint cur = pq.poll();
         if (!done.add(cur.getId())) {
            continue;
         }

         for (String linkId : cur.getLinks()) {
            Waypoint next = byId.get(linkId);
            if (next == null || done.contains(linkId)) {
               continue;
            }

            double dx = next.getX() - cur.getX();
            double dy = next.getY() - cur.getY();
            double dz = next.getZ() - cur.getZ();
            // 3D 边权：层内两点 Y 几乎相等 → 与 2D 距离一致；跨层连线（楼梯/电梯）按真实高度计权
            double w = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double nd = r.dist.getOrDefault(cur.getId(), Double.MAX_VALUE) + w;
            if (nd < r.dist.getOrDefault(linkId, Double.MAX_VALUE)) {
               r.dist.put(linkId, nd);
               r.prev.put(linkId, cur.getId());
               pq.add(next);
            }
         }
      }

      return r;
   }

   /** 用 Dijkstra（从 target 出发）的 prev 链还原 entry → target 的路径；不可达返回空列表。 */
   private static List<Waypoint> reconstruct(List<Waypoint> wps, Map<String, String> prev, Waypoint entry, Waypoint target) {
      Map<String, Waypoint> byId = new HashMap<>();
      for (Waypoint wp : wps) {
         byId.put(wp.getId(), wp);
      }

      List<Waypoint> route = new ArrayList<>();
      String curId = entry.getId();
      Set<String> guard = new HashSet<>();
      while (curId != null) {
         Waypoint wp = byId.get(curId);
         if (wp == null || !guard.add(curId)) {
            break;
         }

         route.add(wp);
         if (curId.equals(target.getId())) {
            break;
         }

         curId = prev.get(curId);
      }

      if (route.isEmpty() || !route.get(route.size() - 1).getId().equals(target.getId())) {
         return new ArrayList<>(); // 不可达
      }

      return route;
   }
}
