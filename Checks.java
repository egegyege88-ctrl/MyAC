package me.ac;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.*;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import java.util.*;

public class Checks implements Listener {
    static class Data {
        final Map<String, Integer> vl = new HashMap<>();
        final Deque<Long> clicks = new ArrayDeque<>(), places = new ArrayDeque<>(), breaks = new ArrayDeque<>();
        long exemptUntil = System.currentTimeMillis() + 3000, lastHit;
        UUID lastTarget;
        int air, rising, speed, noFall;
        long lastAlert;
    }
    private final Main plugin;
    private final Map<UUID, Data> data = new HashMap<>();

    Checks(Main plugin) { this.plugin = plugin; }

    Data get(Player p) { return data.computeIfAbsent(p.getUniqueId(), k -> new Data()); }
    void remove(Player p) { data.remove(p.getUniqueId()); }
    String info(Player p) { return get(p).vl.isEmpty() ? "чисто" : get(p).vl.toString(); }
    void decay() {
        for (Data d : data.values()) {
            d.vl.replaceAll((k, v) -> v - 1);
            d.vl.values().removeIf(v -> v <= 0);
        }
    }

    private boolean skip(Player p) {
        return p.hasPermission("myac.bypass") || p.getGameMode() == GameMode.CREATIVE
                || p.getGameMode() == GameMode.SPECTATOR || plugin.frozen(p);
    }

    private void flag(Player p, String check, String detail) {
        int v = get(p).vl.merge(check, 1, Integer::sum);
        Data d = get(p);
        long now = System.currentTimeMillis();
        // пишем со второго нарушения, не чаще раза в 3 секунды на игрока
        if (v >= 2 && now - d.lastAlert > 3000) {
            d.lastAlert = now;
            boolean moving = check.equals("Fly") || check.equals("Speed") || check.equals("NoFall");
            plugin.alert(p, p.getName() + (moving ? " странно двигается" : " ведёт себя странно")
                    + " §7(" + check + " x" + v + ", " + detail + ")");
        }
        int total = get(p).vl.values().stream().mapToInt(Integer::intValue).sum();
        if (total >= plugin.getConfig().getInt("kick-at") && "kick".equals(plugin.getConfig().getString("punish"))) {
            get(p).vl.clear();
            Bukkit.getScheduler().runTask(plugin, () -> p.kickPlayer("§cПодозрение на читы: " + check));
        }
    }

    private int rate(Deque<Long> q) {
        long now = System.currentTimeMillis();
        q.add(now);
        while (now - q.peek() > 1000) q.poll();
        return q.size();
    }

    private int level(Player p, String name) {
        PotionEffectType type = PotionEffectType.getByName(name);
        if (type == null) return 0;
        PotionEffect e = p.getPotionEffect(type);
        return e == null ? 0 : e.getAmplifier() + 1;
    }

    // блоки, рядом с которыми физика необычная
    private boolean special(Location l) {
        for (int x = -1; x <= 1; x++)
            for (int y = -1; y <= 2; y++)
                for (int z = -1; z <= 1; z++) {
                    String n = l.clone().add(x * 0.4, y, z * 0.4).getBlock().getType().name();
                    for (String s : new String[]{"WATER", "LAVA", "LADDER", "VINE", "WEB", "SLIME", "HONEY",
                            "SCAFFOLD", "BUBBLE", "ICE", "_BED", "SNOW", "SEAGRASS", "KELP", "BERRY"})
                        if (n.contains(s)) return true;
                }
        return false;
    }

    private boolean nearGround(Location l) {
        for (double x = -0.35; x <= 0.35; x += 0.35)
            for (double z = -0.35; z <= 0.35; z += 0.35)
                for (double y : new double[]{-0.1, -0.6, -1.1}) {
                    Block b = l.clone().add(x, y, z).getBlock();
                    if (!b.isEmpty()) return true;
                }
        return l.getWorld().getNearbyEntities(l, 1, 1.5, 1).stream()
                .anyMatch(en -> en instanceof Boat || en.getType().name().equals("SHULKER"));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        Data d = get(p);
        if (skip(p) || p.getAllowFlight() || p.isInsideVehicle() || p.isGliding() || p.isRiptiding()
                || System.currentTimeMillis() < d.exemptUntil || level(p, "LEVITATION") > 0
                || special(e.getTo())) {
            d.air = d.rising = d.speed = d.noFall = 0;
            return;
        }
        double dy = e.getTo().getY() - e.getFrom().getY();
        double dx = e.getTo().getX() - e.getFrom().getX(), dz = e.getTo().getZ() - e.getFrom().getZ();
        double dist = Math.hypot(dx, dz);
        boolean ground = nearGround(e.getTo());

        if (ground) d.air = d.rising = 0;
        else {
            d.air++;
            if (dy > 0) d.rising++;
            if (d.rising > 8 + level(p, "JUMP") * 4) { flag(p, "Fly", "взлёт"); d.rising = 0; }
            if (d.air > 20 && dy > -0.05 && level(p, "SLOW_FALLING") == 0) { flag(p, "Fly", "зависание"); d.air = 10; }
        }

        double max = 0.75 * (1 + 0.2 * level(p, "SPEED")) * Math.max(1, p.getWalkSpeed() / 0.2);
        d.speed = dist > max ? d.speed + 1 : Math.max(0, d.speed - 1);
        if (d.speed > 4) { flag(p, "Speed", String.format("%.2f", dist)); d.speed = 0; }

        // клиент говорит "я на земле", а под ним пусто
        @SuppressWarnings("deprecation") boolean claims = p.isOnGround();
        d.noFall = claims && !ground && dy < -0.5 ? d.noFall + 1 : 0;
        if (d.noFall > 2) { flag(p, "NoFall", "ложная земля"); d.noFall = 0; }
    }

    @EventHandler(ignoreCancelled = true)
    public void hit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player)
                || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        Player p = (Player) e.getDamager();
        if (skip(p)) return;
        Data d = get(p);
        Vector eye = p.getEyeLocation().toVector();
        org.bukkit.util.BoundingBox box = e.getEntity().getBoundingBox();
        Vector near = new Vector(clamp(eye.getX(), box.getMinX(), box.getMaxX()),
                clamp(eye.getY(), box.getMinY(), box.getMaxY()),
                clamp(eye.getZ(), box.getMinZ(), box.getMaxZ()));
        double reach = eye.distance(near);
        if (reach > plugin.getConfig().getDouble("max-reach")) {
            flag(p, "Reach", String.format("%.2f", reach));
            e.setCancelled(true);
        }
        Vector to = box.getCenter().subtract(eye);
        if (reach > 1.2 && p.getEyeLocation().getDirection().angle(to) > Math.toRadians(75)) {
            flag(p, "KillAura", "удар не глядя");
            e.setCancelled(true);
        }
        long now = System.currentTimeMillis();
        if (d.lastTarget != null && !d.lastTarget.equals(e.getEntity().getUniqueId()) && now - d.lastHit < 60)
            flag(p, "KillAura", "несколько целей");
        d.lastTarget = e.getEntity().getUniqueId();
        d.lastHit = now;
    }

    private double clamp(double v, double min, double max) { return Math.max(min, Math.min(max, v)); }

    @EventHandler public void click(PlayerInteractEvent e) {
        if (e.getAction() != Action.LEFT_CLICK_AIR || skip(e.getPlayer())) return;
        int cps = rate(get(e.getPlayer()).clicks);
        if (cps > plugin.getConfig().getInt("max-cps")) flag(e.getPlayer(), "AutoClicker", cps + " CPS");
    }

    @EventHandler(ignoreCancelled = true)
    public void place(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        if (skip(p)) return;
        if (rate(get(p).places) > 12) flag(p, "FastPlace", "много блоков");
        Block b = e.getBlockPlaced();
        if (b.getY() < p.getLocation().getBlockY() && p.getLocation().getPitch() < 25
                && !p.isSneaking() && e.getBlockAgainst().getY() == b.getY())
            flag(p, "Scaffold", "не смотрит вниз");
    }

    @EventHandler(ignoreCancelled = true)
    public void breaking(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (skip(p) || e.getBlock().getType().getHardness() < 0.5f) return;
        if (rate(get(p).breaks) > 15) flag(p, "Nuker", "много блоков");
    }

    private void exempt(Player p, long ms) {
        Data d = get(p);
        d.exemptUntil = Math.max(d.exemptUntil, System.currentTimeMillis() + ms);
    }
    @EventHandler public void velocity(PlayerVelocityEvent e) { exempt(e.getPlayer(), 2000); }
    @EventHandler public void teleport(PlayerTeleportEvent e) { exempt(e.getPlayer(), 2000); }
    @EventHandler public void respawn(PlayerRespawnEvent e) { exempt(e.getPlayer(), 3000); }
    @EventHandler public void gamemode(PlayerGameModeChangeEvent e) { exempt(e.getPlayer(), 3000); }
}
