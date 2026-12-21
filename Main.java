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
    final Set<UUID> iced = new HashSet<>();
    final Set<UUID> vanished = new HashSet<>();
    final Map<UUID, Long> reportTime = new HashMap<>();

    @Override public void onEnable() {
        saveDefaultConfig();
        for (String name : new String[]{"report", "vanish", "sc", "suspects", "confess", "freeze"}) {
            Bukkit.getCommandMap().register("myac", new Command(name) {
                @Override public boolean execute(CommandSender s, String label, String[] a) {
                    extra(s, getName(), a);
                    return true;
                }
            });
        }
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

    void extra(CommandSender s, String cmd, String[] a) {
        if (!cmd.equals("report") && !cmd.equals("confess") && !s.isOp()) {
            s.sendMessage("§cНет прав");
            return;
        }
        if (cmd.equals("suspects")) {
            s.sendMessage("§eПодозреваемые:");
            for (Player p : Bukkit.getOnlinePlayers())
                if (!checks.info(p).equals("чисто")) s.sendMessage("§f" + p.getName() + " §7" + checks.info(p));
            return;
        }
        if (cmd.equals("sc")) {
            if (a.length == 0) { s.sendMessage("§c/sc текст"); return; }
            for (Player p : Bukkit.getOnlinePlayers())
                if (p.isOp()) p.sendMessage("§b[STAFF] " + s.getName() + ": §f" + String.join(" ", a));
            return;
        }
        if (!(s instanceof Player)) return;
        Player me = (Player) s;
        if (cmd.equals("vanish")) {
            boolean on = !vanished.remove(me.getUniqueId());
            if (on) vanished.add(me.getUniqueId());
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (on && !p.isOp()) p.hidePlayer(this, me);
                else p.showPlayer(this, me);
            }
            s.sendMessage(on ? "§aТы невидим" : "§eТы снова виден");
        } else if (cmd.equals("confess")) {
            if (checked.remove(me.getUniqueId()) == null) { s.sendMessage("§cТы не на проверке"); return; }
            Date until = new Date(System.currentTimeMillis() + 7L * 24 * 60 * 60 * 1000);
            Bukkit.getBanList(BanList.Type.NAME).addBan(me.getName(), "Признался в читах", until, "MyAC");
            staff(me.getName() + " признался, бан на 7 дней");
            me.kickPlayer("Бан на 7 дней: признание в читах");
        } else if (a.length == 0) {
            s.sendMessage(cmd.equals("report") ? "§c/report ник причина" : "§c/freeze ник");
        } else {
            Player t = Bukkit.getPlayerExact(a[0]);
            if (t == null || t == me) { s.sendMessage("§cИгрок не найден"); return; }
            if (cmd.equals("freeze")) {
                boolean on = !iced.remove(t.getUniqueId());
                if (on) iced.add(t.getUniqueId());
                t.sendMessage(on ? "§cТебя заморозили" : "§aТебя разморозили");
                staff(s.getName() + (on ? " заморозил " : " разморозил ") + t.getName());
            } else {
                if (a.length < 2) { s.sendMessage("§c/report ник причина"); return; }
                long now = System.currentTimeMillis();
                if (now - reportTime.getOrDefault(me.getUniqueId(), 0L) < 60000) {
                    s.sendMessage("§cПодожди минуту");
                    return;
                }
                reportTime.put(me.getUniqueId(), now);
                alert(t, "Жалоба от " + me.getName() + " на " + t.getName() + ": "
                        + String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
                s.sendMessage("§aЖалоба отправлена");
            }
        }
    }

    @EventHandler public void join(PlayerJoinEvent e) {
        if (e.getPlayer().isOp()) return;
        for (UUID id : vanished) {
            Player v = Bukkit.getPlayer(id);
            if (v != null) e.getPlayer().hidePlayer(this, v);
        }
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
    boolean frozen(Player p) { return checked.containsKey(p.getUniqueId()) || iced.contains(p.getUniqueId()); }

    @EventHandler public void move(PlayerMoveEvent e) {
        if (!frozen(e.getPlayer())) return;
        Location f = e.getFrom(), t = e.getTo();
        if (f.getX() != t.getX() || f.getZ() != t.getZ() || t.getY() > f.getY()) e.setCancelled(true);
    }
    @EventHandler public void command(PlayerCommandPreprocessEvent e) {
        String m = e.getMessage().toLowerCase();
        if (frozen(e.getPlayer()) && !m.startsWith("/msg ") && !m.startsWith("/r ") && !m.equals("/confess")) e.setCancelled(true);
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
        iced.remove(p.getUniqueId());
        vanished.remove(p.getUniqueId());
        if (checked.remove(p.getUniqueId()) != null) {
            staff(p.getName() + " вышел во время проверки!");
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                    getConfig().getString("leave-command").replace("%player%", p.getName()));
        }
    }
}
