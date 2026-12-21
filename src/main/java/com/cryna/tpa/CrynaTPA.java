package dev.cryna.crynatpa;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.command.*;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class CrynaTPA extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private final MiniMessage mini = MiniMessage.miniMessage();
    private final Map<UUID, List<Request>> incoming = new ConcurrentHashMap<>();
    private final Map<UUID, Request> outgoing = new ConcurrentHashMap<>();
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, TeleportTask> teleports = new ConcurrentHashMap<>();
    private final Set<UUID> toggledOff = ConcurrentHashMap.newKeySet();
    private FileConfiguration messages;

    private enum RequestType { TPA, HERE }
    private record Request(UUID sender, UUID target, RequestType type, long createdAt) {}

    @Override public void onEnable() {
        saveDefaultConfig();
        saveResource("messages.yml", false);
        loadMessages();
        for (String name : List.of("tpa", "tpahere", "tpaccept", "tpdeny", "tpacancel", "tpatoggle", "tpalist")) {
            PluginCommand command = getCommand(name);
            if (command != null) { command.setExecutor(this); command.setTabCompleter(this); }
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("CrynaTPA enabled.");
    }

    @Override public void onDisable() {
        for (TeleportTask task : new ArrayList<>(teleports.values())) task.cancel(false);
        teleports.clear(); incoming.clear(); outgoing.clear(); cooldowns.clear();
    }

    private void loadMessages() {
        messages = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "messages.yml"));
    }

    private String raw(String key) {
        return messages.getString(key, "<red>Missing message: " + key);
    }

    private void msg(CommandSender recipient, String key, Map<String, String> placeholders) {
        String text = raw(key);
        for (var entry : placeholders.entrySet())
            text = text.replace("<" + entry.getKey() + ">", entry.getValue());
        String prefix = messages.getString("prefix", "");
        recipient.sendMessage(mini.deserialize(prefix + text));
    }

    private void msg(CommandSender recipient, String key) { msg(recipient, key, Map.of()); }
    private Map<String, String> ph(String key, String value) { return Map.of(key, value); }

    private void sound(Player player, String path) {
        if (!getConfig().getBoolean("sounds.enabled", true)) return;
        String configured = getConfig().getString("sounds." + path, "");
        if (configured == null || configured.isBlank()) return;
        try { player.playSound(player.getLocation(), Sound.valueOf(configured.toUpperCase(Locale.ROOT)), 1f, 1f); }
        catch (IllegalArgumentException ex) { getLogger().warning("Invalid sound in config: " + configured); }
    }

    private boolean allowedWorld(Player player, World destination) {
        if (player.hasPermission("crynatpa.admin")) return true;
        if (getConfig().getBoolean("teleport.same-world-only") && !player.getWorld().equals(destination)) {
            msg(player, "same-world"); return false;
        }
        if (getConfig().getStringList("teleport.blocked-worlds").contains(destination.getName())) {
            msg(player, "world-blocked"); return false;
        }
        return true;
    }

    private boolean canSend(Player sender, Player target) {
        if (!sender.hasPermission("crynatpa.use")) { msg(sender, "no-permission"); return false; }
        if (sender.equals(target) && !getConfig().getBoolean("requests.allow-self", false)) {
            msg(sender, "self-request"); return false;
        }
        if (toggledOff.contains(target.getUniqueId())) {
            msg(sender, "requests-disabled", ph("player", target.getName())); return false;
        }
        if (!sender.hasPermission("crynatpa.admin") && getConfig().getBoolean("teleport.same-world-only")
                && !sender.getWorld().equals(target.getWorld())) {
            msg(sender, "same-world"); return false;
        }
        long now = System.currentTimeMillis();
        long until = cooldowns.getOrDefault(sender.getUniqueId(), 0L);
        if (!sender.hasPermission("crynatpa.bypass.cooldown") && !sender.hasPermission("crynatpa.admin") && until > now) {
            msg(sender, "cooldown", ph("time", String.valueOf(Math.max(1, (until - now + 999) / 1000)))); return false;
        }
        int max = Math.max(1, getConfig().getInt("requests.max-pending-per-player", 5));
        if (incoming.getOrDefault(target.getUniqueId(), List.of()).size() >= max) {
            msg(sender, "request-limit"); return false;
        }
        return true;
    }

    private void sendRequest(Player sender, Player target, RequestType type) {
        if (!canSend(sender, target)) return;
        Request previous = outgoing.remove(sender.getUniqueId());
        if (previous != null) removeRequest(previous);
        Request request = new Request(sender.getUniqueId(), target.getUniqueId(), type, System.currentTimeMillis());
        incoming.computeIfAbsent(target.getUniqueId(), k -> new ArrayList<>()).add(request);
        outgoing.put(sender.getUniqueId(), request);
        long cooldown = Math.max(0, getConfig().getLong("requests.cooldown-seconds", 30));
        cooldowns.put(sender.getUniqueId(), System.currentTimeMillis() + cooldown * 1000L);
        if (type == RequestType.TPA) {
            msg(sender, "request-sent", ph("player", target.getName()));
            msg(target, "request-received", ph("player", sender.getName()));
        } else {
            msg(sender, "request-here-sent", ph("player", target.getName()));
            msg(target, "request-here-received", ph("player", sender.getName()));
        }
        sound(target, "request");
        long expiry = Math.max(1, getConfig().getLong("requests.expiration-seconds", 60));
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (outgoing.get(sender.getUniqueId()) == request) {
                removeRequest(request);
                Player onlineSender = Bukkit.getPlayer(request.sender());
                Player onlineTarget = Bukkit.getPlayer(request.target());
                if (onlineSender != null) msg(onlineSender, "request-expired-sender", ph("player", target.getName()));
                if (onlineTarget != null) msg(onlineTarget, "request-expired-target", ph("player", sender.getName()));
            }
        }, expiry * 20L);
    }

    private void removeRequest(Request request) {
        List<Request> list = incoming.get(request.target());
        if (list != null) {
            list.remove(request);
            if (list.isEmpty()) incoming.remove(request.target());
        }
        outgoing.remove(request.sender(), request);
    }

    private Request findRequest(Player target, String senderName) {
        List<Request> list = incoming.getOrDefault(target.getUniqueId(), List.of());
        for (int i = list.size() - 1; i >= 0; i--) {
            Request r = list.get(i);
            Player sender = Bukkit.getPlayer(r.sender());
            if (sender != null && (senderName == null || sender.getName().equalsIgnoreCase(senderName))) return r;
        }
        return null;
    }

    private void accept(Player target, String senderName) {
        Request request = findRequest(target, senderName);
        if (request == null) { msg(target, "request-not-found"); return; }
        Player sender = Bukkit.getPlayer(request.sender());
        if (sender == null) { removeRequest(request); msg(target, "request-not-found"); return; }
        removeRequest(request);
        msg(target, "accepted-target");
        msg(sender, "accepted-sender", ph("player", target.getName()));
        sound(sender, "accepted"); sound(target, "accepted");
        Player traveller = request.type() == RequestType.TPA ? sender : target;
        Player destination = request.type() == RequestType.TPA ? target : sender;
        if (!allowedWorld(traveller, destination.getWorld())) return;
        beginTeleport(traveller, destination);
    }

    private void deny(Player target, String senderName) {
        Request request = findRequest(target, senderName);
        if (request == null) { msg(target, "request-not-found"); return; }
        Player sender = Bukkit.getPlayer(request.sender());
        removeRequest(request);
        msg(target, "request-denied-target", ph("player", sender == null ? "Unknown" : sender.getName()));
        if (sender != null) msg(sender, "request-denied-sender", ph("player", target.getName()));
        sound(target, "denied");
    }

    private Location safeLocation(Location base) {
        if (!getConfig().getBoolean("teleport.check-safe-location", true)) return base.clone();
        int radius = Math.max(0, getConfig().getInt("teleport.safe-location-search-radius", 3));
        World world = base.getWorld();
        int bx = base.getBlockX(), bz = base.getBlockZ();
        for (int dy = 0; dy <= radius + 2; dy++) {
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                int y = base.getBlockY() + dy;
                if (y < world.getMinHeight() || y + 1 >= world.getMaxHeight()) continue;
                if (world.getBlockAt(bx + dx, y - 1, bz + dz).getType().isSolid()
                        && world.getBlockAt(bx + dx, y, bz + dz).isPassable()
                        && world.getBlockAt(bx + dx, y + 1, bz + dz).isPassable()) {
                    return new Location(world, bx + dx + 0.5, y, bz + dz + 0.5, base.getYaw(), base.getPitch());
                }
            }
        }
        return null;
    }

    private void beginTeleport(Player player, Player destination) {
        TeleportTask old = teleports.remove(player.getUniqueId());
        if (old != null) old.cancel(false);
        int delay = Math.max(0, getConfig().getInt("teleport.delay-seconds", 5));
        Location start = player.getLocation().clone();
        Location target = destination.getLocation().clone();
        TeleportTask task = new TeleportTask(player, start, target, delay);
        teleports.put(player.getUniqueId(), task);
        msg(player, "teleport-start", ph("time", String.valueOf(delay)));
        task.runTaskTimer(this, 0L, 20L);
    }

    private final class TeleportTask extends org.bukkit.scheduler.BukkitRunnable {
        private final Player player;
        private final Location start, destination;
        private final int total;
        private int remaining;
        private org.bukkit.boss.BossBar bar;

        TeleportTask(Player player, Location start, Location destination, int delay) {
            this.player = player; this.start = start; this.destination = destination; this.total = delay; this.remaining = delay;
            if (getConfig().getBoolean("display.bossbar-countdown", false)) {
                try {
                    BarColor color = BarColor.valueOf(getConfig().getString("display.bossbar-color", "BLUE").toUpperCase(Locale.ROOT));
                    BarStyle style = BarStyle.valueOf(getConfig().getString("display.bossbar-style", "SOLID").toUpperCase(Locale.ROOT));
                    bar = Bukkit.createBossBar("Teleporting...", color, style);
                    bar.addPlayer(player);
                } catch (IllegalArgumentException ignored) { getLogger().warning("Invalid BossBar color/style."); }
            }
        }

        @Override public void run() {
            if (!player.isOnline()) { cancel(true); return; }
            if (remaining <= 0) {
                Location safe = safeLocation(destination);
                if (safe == null) { msg(player, "unsafe-location"); cancel(true); return; }
                player.teleportAsync(safe).thenAccept(success -> Bukkit.getScheduler().runTask(CrynaTPA.this, () -> {
                    if (success && player.isOnline()) { msg(player, "teleport-success"); sound(player, "teleport"); }
                    cancel(true);
                }));
                cancelTaskOnly();
                return;
            }
            if (getConfig().getBoolean("display.actionbar-countdown", true))
                player.sendActionBar(mini.deserialize(raw("teleport-start").replace("<time>", String.valueOf(remaining))));
            if (bar != null) {
                bar.setTitle("Teleporting in " + remaining + " seconds");
                bar.setProgress(total == 0 ? 0 : Math.max(0, Math.min(1, (double) remaining / total)));
            }
            remaining--;
        }

        void cancel(boolean remove) {
            cancelTaskOnly();
            if (remove) teleports.remove(player.getUniqueId(), this);
            if (bar != null) { bar.removeAll(); bar = null; }
        }
        private void cancelTaskOnly() { try { super.cancel(); } catch (IllegalStateException ignored) {} }
    }

    @EventHandler public void onMove(PlayerMoveEvent event) {
        if (!getConfig().getBoolean("teleport.cancel-on-move", true)) return;
        if (event.getTo() == null) return;
        if (event.getFrom().getBlockX() == event.getTo().getBlockX()
                && event.getFrom().getBlockY() == event.getTo().getBlockY()
                && event.getFrom().getBlockZ() == event.getTo().getBlockZ()) return;
        TeleportTask task = teleports.remove(event.getPlayer().getUniqueId());
        if (task != null) { task.cancel(false); msg(event.getPlayer(), "teleport-cancel-move"); }
    }

    @EventHandler public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || !getConfig().getBoolean("teleport.cancel-on-damage", true)) return;
        TeleportTask task = teleports.remove(player.getUniqueId());
        if (task != null) { task.cancel(false); msg(player, "teleport-cancel-damage"); }
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("tpa") && args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("crynatpa.admin")) { msg(sender, "no-permission"); return true; }
            reloadConfig(); loadMessages(); msg(sender, "reload"); return true;
        }
        if (!(sender instanceof Player player)) { msg(sender, "player-only"); return true; }
        String permission = switch (name) {
            case "tpa" -> "crynatpa.tpa"; case "tpahere" -> "crynatpa.tpahere";
            case "tpaccept" -> "crynatpa.accept"; case "tpdeny" -> "crynatpa.deny";
            case "tpatoggle" -> "crynatpa.toggle"; case "tpalist" -> "crynatpa.accept";
            default -> "crynatpa.tpa";
        };
        if (!player.hasPermission(permission)) { msg(player, "no-permission"); return true; }
        switch (name) {
            case "tpa", "tpahere" -> {
                if (args.length != 1) { msg(player, name.equals("tpa") ? "usage-tpa" : "usage-player", ph("command", "/" + name)); return true; }
                Player target = Bukkit.getPlayerExact(args[0]);
                if (target == null) { msg(player, "player-not-found", ph("player", args[0])); return true; }
                sendRequest(player, target, name.equals("tpa") ? RequestType.TPA : RequestType.HERE);
            }
            case "tpaccept" -> accept(player, args.length > 0 ? args[0] : null);
            case "tpdeny" -> deny(player, args.length > 0 ? args[0] : null);
            case "tpacancel" -> {
                Request request = outgoing.get(player.getUniqueId());
                if (request == null) msg(player, "request-not-found");
                else { removeRequest(request); msg(player, "request-cancelled"); }
            }
            case "tpatoggle" -> {
                if (!toggledOff.add(player.getUniqueId())) toggledOff.remove(player.getUniqueId());
                msg(player, toggledOff.contains(player.getUniqueId()) ? "toggle-disabled" : "toggle-enabled");
            }
            case "tpalist" -> {
                List<Request> list = incoming.getOrDefault(player.getUniqueId(), List.of());
                if (list.isEmpty()) msg(player, "list-empty");
                else {
                    msg(player, "list-header");
                    for (Request request : new ArrayList<>(list)) {
                        Player from = Bukkit.getPlayer(request.sender());
                        if (from != null) msg(player, "list-entry", Map.of("player", from.getName(), "type", request.type().name().toLowerCase(Locale.ROOT)));
                    }
                }
            }
        }
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && List.of("tpa", "tpahere", "tpaccept", "tpdeny").contains(command.getName().toLowerCase(Locale.ROOT))) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) names.add(p.getName());
            if (command.getName().equalsIgnoreCase("tpa") && "reload".startsWith(prefix) && sender.hasPermission("crynatpa.admin")) names.add("reload");
            return names;
        }
        return Collections.emptyList();
    }
}
