package net.gahvila.survival.Features;

import net.gahvila.survival.survival;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class HoneyFly implements Listener {

    private final survival plugin;
    private final Map<UUID, FlightSession> activeFlights = new HashMap<>();

    public HoneyFly(survival plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onConsume(PlayerItemConsumeEvent event) {
        if (event.getItem().getType() == Material.HONEY_BOTTLE) {
            Player player = event.getPlayer();
            if (activeFlights.containsKey(player.getUniqueId())) {
                activeFlights.get(player.getUniqueId()).resetTime();
            } else {
                startFlight(player);
            }
        }
    }

    private void startFlight(Player player) {
        FlightSession session = new FlightSession(player);
        activeFlights.put(player.getUniqueId(), session);
        session.start();
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        cancelFlight(event.getEntity());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        cancelFlight(event.getPlayer());
    }

    public void cancelFlight(Player player) {
        FlightSession session = activeFlights.remove(player.getUniqueId());
        if (session != null) {
            session.cancel();
            session.cleanup();
        }
    }

    public void cleanupAll() {
        for (FlightSession session : activeFlights.values()) {
            session.cancel();
            session.cleanup();
        }
        activeFlights.clear();
    }

    private class FlightSession extends BukkitRunnable {
        private final Player player;
        private int ticksRemaining;
        private final int totalTicks = 30 * 20;
        private final BossBar bossBar;
        private final float originalFlySpeed;

        public FlightSession(Player player) {
            this.player = player;
            this.ticksRemaining = totalTicks;
            this.bossBar = BossBar.bossBar(Component.text("Hunajalento", NamedTextColor.GOLD), 1.0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            this.originalFlySpeed = player.getFlySpeed();
        }

        public void start() {
            player.setAllowFlight(true);
            player.setFlying(true);
            player.setFlySpeed(0.04f);
            player.showBossBar(bossBar);
            this.runTaskTimer(plugin, 0L, 1L);
        }

        public void resetTime() {
            this.ticksRemaining = totalTicks;
        }

        @Override
        public void run() {
            if (!player.isOnline() || player.isDead()) {
                cancelFlight(player);
                return;
            }

            ticksRemaining--;

            if (ticksRemaining <= 0) {
                cancelFlight(player);
                return;
            }

            bossBar.progress((float) ticksRemaining / totalTicks);

            if (ticksRemaining % 80 == 0) {
                player.getWorld().playSound(player.getLocation(), Sound.ENTITY_BEE_LOOP, 1.0f, 1.0f);
            }
        }

        public void cleanup() {
            player.hideBossBar(bossBar);
            if (player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
                player.setAllowFlight(false);
                player.setFlying(false);
                player.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 80, 0, false, false, true));
            }
            player.setFlySpeed(originalFlySpeed);
        }
    }
}
