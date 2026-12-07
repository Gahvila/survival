package net.gahvila.survival.SkullFinder;

import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.arguments.GreedyStringArgument;
import net.gahvila.survival.SkullFinder.SkullFinderManager.HintResult;
import net.gahvila.survival.SkullFinder.SkullFinderManager.RemoveResult;
import net.gahvila.survival.SkullFinder.SkullFinderManager.SetResult;
import net.gahvila.survival.SkullFinder.SkullFinderManager.SkullLocation;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Registers the /skullfinder player info and admin management commands.
 */
public class SkullFinderCommand {

    private static final String ADMIN_PERMISSION = "survival.skullfinder.admin";

    private final SkullFinderManager manager;

    public SkullFinderCommand(SkullFinderManager manager) {
        this.manager = manager;
    }

    public void registerCommands() {
        new CommandAPICommand("skullfinder")
                .executesPlayer((player, args) -> {
                    sendPlayerInfo(player);
                })
                .withSubcommand(new CommandAPICommand("info")
                        .executesPlayer((player, args) -> {
                            sendPlayerInfo(player);
                        }))
                .withSubcommand(new CommandAPICommand("set")
                        .withPermission(ADMIN_PERMISSION)
                        .withOptionalArguments(new GreedyStringArgument("hint"))
                        .executesPlayer((player, args) -> {
                            String hintArg = (String) args.get("hint");
                            SetResult result = manager.setLocationLookingAt(player, hintArg);
                            switch (result.status()) {
                                case ADDED -> {
                                    String hintSuffix = result.hint().isEmpty()
                                            ? ""
                                            : " vihjeellä <#85FF00>\"" + escape(result.hint()) + "\"</#85FF00>";
                                    Component msg = toMM(
                                            "<white>Kallon sijainti lisätty kohtaan <#85FF00>" + result.location().format()
                                                    + "</#85FF00>" + hintSuffix
                                                    + " <gray>(yhteensä: <#85FF00>" + manager.getLocationCount() + "</#85FF00>)</gray>.</white> "
                                    ).append(buildEditHintButton(result.hint()));
                                    player.sendMessage(msg);
                                }
                                case ALREADY_EXISTS -> player.sendMessage(toMM(
                                        "<white>Kohdassa <#85FF00>" + result.location().format() + "</#85FF00> on jo kallon sijainti.</white>"
                                ));
                                case NO_BLOCK_IN_SIGHT -> player.sendMessage(toMM(
                                        "<red>Katso jotakin palikkaa tarpeeksi läheltä asettaaksesi kallon sijainnin.</red>"
                                ));
                            }
                        }))
                .withSubcommand(new CommandAPICommand("remove")
                        .withPermission(ADMIN_PERMISSION)
                        .executesPlayer((player, args) -> {
                            RemoveResult result = manager.removeLocationLookingAt(player);
                            switch (result.status()) {
                                case REMOVED -> player.sendMessage(toMM(
                                        "<white>Kallon sijainti poistettu kohdasta <#85FF00>" + result.location().format()
                                                + "</#85FF00> <gray>(yhteensä: <#85FF00>" + manager.getLocationCount() + "</#85FF00>)</gray>.</white>"
                                ));
                                case NOT_FOUND -> player.sendMessage(toMM(
                                        "<red>Katsomassasi kohdassa ei ole kallon sijaintia.</red>"
                                ));
                            }
                        }))
                .withSubcommand(new CommandAPICommand("hint")
                        .withPermission(ADMIN_PERMISSION)
                        .withOptionalArguments(new GreedyStringArgument("hint"))
                        .executesPlayer((player, args) -> {
                            handleHintCommand(player, (String) args.get("hint"));
                        }))
                .withSubcommand(new CommandAPICommand("edithint")
                        .withPermission(ADMIN_PERMISSION)
                        .withOptionalArguments(new GreedyStringArgument("hint"))
                        .executesPlayer((player, args) -> {
                            handleHintCommand(player, (String) args.get("hint"));
                        }))
                .withSubcommand(new CommandAPICommand("visualizer")
                        .withPermission(ADMIN_PERMISSION)
                        .executesPlayer((player, args) -> {
                            boolean enabled = manager.toggleVisualizer(player);
                            if (enabled) {
                                player.sendMessage(toMM(
                                        "<white>Kallojen visualisointi <#85FF00>käytössä</#85FF00> <gray>(<#85FF00>"
                                                + manager.getLocationCount() + "</#85FF00> sijaintia)</gray>.</white>"
                                ));
                            } else {
                                player.sendMessage(toMM("<white>Kallojen visualisointi <red>pois käytöstä</red>.</white>"));
                            }
                        }))
                .withSubcommand(new CommandAPICommand("reroll")
                        .withPermission(ADMIN_PERMISSION)
                        .executesPlayer((player, args) -> {
                            if (manager.rollNewDailySkull(true)) {
                                SkullLocation active = manager.getActiveSkullLocation();
                                player.sendMessage(toMM(
                                        "<white>Arvottiin uusi päivän kallo kohtaan <#85FF00>" + active.format() + "</#85FF00>.</white>"
                                ));
                            } else {
                                player.sendMessage(toMM("<red>Uutta kalloa ei voitu arpoa: yhtäkään sijaintia ei ole asetettu.</red>"));
                            }
                        }))
                .register();
    }

    private void handleHintCommand(Player player, String hintArg) {
        HintResult result = manager.handleHintLookingAt(player, hintArg);
        switch (result.status()) {
            case VIEWED -> {
                if (result.hint().isEmpty()) {
                    Component msg = toMM(
                            "<white>Kallolla kohdassa <#85FF00>" + result.location().format()
                                    + "</#85FF00> ei ole vihjettä.</white> "
                    ).append(buildEditHintButton(""));
                    player.sendMessage(msg);
                } else {
                    String suggestCmd = buildEditCommand(result.hint());
                    Component clickableHint = toMM("<#85FF00>\"" + escape(result.hint()) + "\"</#85FF00>")
                            .clickEvent(ClickEvent.suggestCommand(suggestCmd))
                            .hoverEvent(HoverEvent.showText(toMM("<white>Klikkaa muokataksesi vihjettä chatissa.</white>")));
                    Component line1 = toMM(
                            "<white>Vihje kallolle kohdassa <#85FF00>" + result.location().format()
                                    + "</#85FF00>:</white> "
                    ).append(clickableHint);
                    Component line2 = buildEditHintButton(result.hint())
                            .append(Component.space())
                            .append(buildCopyHintButton(result.hint()));
                    player.sendMessage(line1);
                    player.sendMessage(line2);
                }
            }
            case UPDATED -> {
                if (result.hint().isEmpty()) {
                    player.sendMessage(toMM(
                            "<white>Tyhjennettiin vihje kallolta kohdassa <#85FF00>" + result.location().format() + "</#85FF00>.</white>"
                    ));
                } else {
                    Component msg = toMM(
                            "<white>Asetettiin vihje kallolle kohdassa <#85FF00>" + result.location().format()
                                    + "</#85FF00>: <#85FF00>\"" + escape(result.hint()) + "\"</#85FF00>.</white> "
                    ).append(buildEditHintButton(result.hint()));
                    player.sendMessage(msg);
                }
            }
            case NOT_FOUND -> player.sendMessage(toMM(
                    "<red>Katsomassasi kohdassa ei ole kallon sijaintia.</red>"
            ));
        }
    }

    private String buildEditCommand(String currentHint) {
        return currentHint == null || currentHint.isEmpty()
                ? "/skullfinder edithint "
                : "/skullfinder edithint " + currentHint;
    }

    private Component buildEditHintButton(String currentHint) {
        return toMM("<dark_gray>[<#85FF00>Muokkaa</#85FF00>]</dark_gray>")
                .clickEvent(ClickEvent.suggestCommand(buildEditCommand(currentHint)))
                .hoverEvent(HoverEvent.showText(toMM("<white>Klikkaa asettaaksesi muokkauskomennon chattiin.</white>")));
    }

    private Component buildCopyHintButton(String currentHint) {
        return toMM("<dark_gray>[<white>Kopioi</white>]</dark_gray>")
                .clickEvent(ClickEvent.copyToClipboard(currentHint))
                .hoverEvent(HoverEvent.showText(toMM("<white>Klikkaa kopioidaksesi vihjeen leikepöydälle.</white>")));
    }

    private void sendPlayerInfo(Player player) {
        if (manager.getActiveSkullLocation() == null) {
            player.sendMessage(toMM("<white>Päivän kalloa ei ole tällä hetkellä asetettu.</white>"));
        } else {
            if (manager.hasFoundToday(player.getUniqueId())) {
                player.sendMessage(toMM("<#85FF00>✔</#85FF00> <white>Olet löytänyt päivän kallon!</white>"));
            } else {
                player.sendMessage(toMM("<white>Et ole vielä löytänyt päivän kalloa.</white>"));
            }
            String hint = manager.getActiveSkullHint();
            if (hint.isEmpty()) {
                player.sendMessage(toMM("<white>Päivän vihje:</white> <gray>Ei vihjettä</gray>"));
            } else {
                player.sendMessage(toMM("<white>Päivän vihje:</white> <#85FF00>" + escape(hint) + "</#85FF00>"));
            }
        }
        player.sendMessage(toMM("<white>Palkintopisteesi:</white> <#85FF00>" + manager.getRewardPoints(player.getUniqueId()) + "</#85FF00>"));
    }

    private String escape(String text) {
        return MiniMessage.miniMessage().escapeTags(text);
    }
}
