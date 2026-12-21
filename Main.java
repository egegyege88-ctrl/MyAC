package me.ac;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

public class Main extends JavaPlugin implements Listener {
    final Map<UUID, Location> checked = new HashMap<>();
    final Map<UUID, Location> specLoc = new HashMap<>();
    final Map<UUID, GameMode> specMode = new HashMap<>();
    final Set<UUID> muted = new HashSet<>();
    Checks checks;

    @Override public void onEnable() {
        saveDefaultConfig();
        checks = new Checks(this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(checks, this);
        // очки нарушений понемногу уменьшаются
        getServer().getScheduler().runTaskTimer(this, checks::decay, 200, 200);
    }

    @Override public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) stopSpec(p);
    }

    void staff(String msg) {
        for (Player p : Bukkit.getOnlinePlayers())
            if (p.isOp() && !muted.contains(p.getUniqueId()))
                p.sendMessage("§c[AC] §f" + msg);
        getLogger().info(ChatColor.stripColor(msg));
    }

    // уведомление о подозрительном игроке, по клику открывается слежка
    void alert(Player suspect, String msg) {
        TextComponent text = new TextComponent(TextComponent.fromLegacyText("§c[AC] §f" + msg + " §a[следить]"));
        text.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/spec " + suspect.getName()));
        for (Player p : Bukkit.getOnlinePlayers())
            if (p.isOp() && p != suspect && !muted.contains(p.getUniqueId()))
                p.spigot().sendMessage(text);
        getLogger().info(ChatColor.stripColor(msg));
    }

    void stopSpec(Player p) {
        Location back = specLoc.remove(p.getUniqueId());
        if (back == null) return;
        p.teleport(back);
        p.setGameMode(specMode.remove(p.getUniqueId()));
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        String cmd = c.getName();
        if (cmd.equals("alerts") || cmd.equals("setprova")) {
            if (!(s instanceof Player)) return true;
            Player p = (Player) s;
            if (cmd.equals("setprova")) {
                getConfig().set("prova", p.getLocation());
                saveConfig();
                s.sendMessage("§aТочка проверки сохранена");
            } else {
                if (!muted.remove(p.getUniqueId())) muted.add(p.getUniqueId());
                s.sendMessage("§eУведомления: " + (muted.contains(p.getUniqueId()) ? "выкл" : "вкл"));
            }
            return true;
        }
        if (cmd.equals("spec") && a.length == 0 && s instanceof Player) {
            stopSpec((Player) s);
            return true;
        }
        if (a.length == 0) return false;
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null) { s.sendMessage("§cИгрок не в сети"); return true; }

        switch (cmd) {
            case "spec": {
                if (!(s instanceof Player) || s == t) return true;
                Player p = (Player) s;
                specLoc.putIfAbsent(p.getUniqueId(), p.getLocation());
                specMode.putIfAbsent(p.getUniqueId(), p.getGameMode());
                p.setGameMode(GameMode.SPECTATOR);
                p.teleport(t);
                s.sendMessage("§aСлежка за " + t.getName() + ". Выйти: /spec");
                break;
            }
            case "check": {
                if (a.length < 2) return false;
                if (s == t || checked.containsKey(t.getUniqueId())) return true;
                Location prova = (Location) getConfig().get("prova");
                if (prova == null) { s.sendMessage("§cСначала /setprova"); return true; }
                String reason = String.join(" ", Arrays.copyOfRange(a, 1, a.length));
                checked.put(t.getUniqueId(), t.getLocation());
                t.teleport(prova);
                if (s instanceof Player) {
                    stopSpec((Player) s);
                    ((Player) s).teleport(prova);
                }
                t.sendTitle("§cПРОВЕРКА", "§eНе выходи с сервера!", 10, 100, 10);
                t.sendMessage("§cТебя вызвали на проверку. Причина: §f" + reason);
                staff(s.getName() + " вызвал " + t.getName() + ": " + reason);
                break;
            }
            case "uncheck": {
                Location back = checked.remove(t.getUniqueId());
                if (back == null) { s.sendMessage("§cОн не на проверке"); return true; }
                t.teleport(back);
                t.sendMessage("§aПроверка окончена");
                staff(t.getName() + " прошёл проверку");
                break;
            }
            case "cheater": {
                checked.remove(t.getUniqueId());
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                        getConfig().getString("ban-command").replace("%player%", t.getName()));
                break;
            }
            case "vl": s.sendMessage("§e" + t.getName() + ": " + checks.info(t)); break;
        }
        return true;
    }

    // ---- заморозка на проверке ----
    boolean frozen(Player p) { return checked.containsKey(p.getUniqueId()); }

    @EventHandler public void move(PlayerMoveEvent e) {
        if (!frozen(e.getPlayer())) return;
        Location f = e.getFrom(), t = e.getTo();
        if (f.getX() != t.getX() || f.getZ() != t.getZ() || t.getY() > f.getY()) e.setCancelled(true);
    }
    @EventHandler public void command(PlayerCommandPreprocessEvent e) {
        String m = e.getMessage().toLowerCase();
        if (frozen(e.getPlayer()) && !m.startsWith("/msg ") && !m.startsWith("/r ")) e.setCancelled(true);
    }
    @EventHandler public void breakB(BlockBreakEvent e) { if (frozen(e.getPlayer())) e.setCancelled(true); }
    @EventHandler public void place(BlockPlaceEvent e) { if (frozen(e.getPlayer())) e.setCancelled(true); }
    @EventHandler public void drop(PlayerDropItemEvent e) { if (frozen(e.getPlayer())) e.setCancelled(true); }
    @EventHandler public void use(PlayerInteractEvent e) { if (frozen(e.getPlayer())) e.setCancelled(true); }
    @EventHandler public void damage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player && frozen((Player) e.getEntity())) e.setCancelled(true);
    }
    @EventHandler public void quit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        stopSpec(p);
        checks.remove(p);
        if (checked.remove(p.getUniqueId()) != null) {
            staff(p.getName() + " вышел во время проверки!");
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                    getConfig().getString("leave-command").replace("%player%", p.getName()));
        }
    }
}
