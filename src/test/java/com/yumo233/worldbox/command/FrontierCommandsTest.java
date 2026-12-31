package com.yumo233.worldbox.command;

import java.util.List;
import java.util.Objects;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.internal.SandboxSim.FrontierSite;
import com.yumo233.worldbox.sim.internal.SandboxSim.FrontierWait;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrontierCommandsTest {
    @Test void promptShowsTimeAndBuildsUsablePrivateChatActions() {
        Component message = FrontierCommands.promptMessage(7, new FrontierWait(42, 3, 19_501,
                List.of(new FrontierSite(-10, 25), new FrontierSite(17, -32))));
        assertTrue(message.getString().contains("原定地点已被抢先占用"));
        assertTrue(message.getString().contains("剩余 20 秒"));
        assertTrue(message.getString().contains("超时将返回母城"));
        assertTrue(message.getString().contains("[-10, 25]"));
        assertTrue(message.getString().contains("[17, -32]"));
        assertTrue(message.getString().contains("自己输入 X Z 坐标"));
        assertTrue(message.getString().contains("撤回开拓队"));
        List<ClickEvent> actions = clicks(message);
        assertEquals(List.of(
                new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/worldbox frontier redirect 7 42 -10 25"),
                new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/worldbox frontier redirect 7 42 17 -32"),
                new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/worldbox frontier redirect 7 42 "),
                new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/worldbox frontier recall 7 42")), actions);

        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.register(Commands.literal("worldbox").then(FrontierCommands.node()));
        assertNotNull(dispatcher.parse("worldbox frontier", (CommandSourceStack) null).getContext().getCommand());
        for (ClickEvent action : actions) {
            String input = action.getValue().substring(1);
            if (action.getAction() == ClickEvent.Action.SUGGEST_COMMAND) input += "3 -19";
            var parse = dispatcher.parse(input, (CommandSourceStack) null);
            assertFalse(parse.getReader().canRead());
            var context = parse.getContext().build(input);
            assertNotNull(context.getCommand());
            assertEquals(7, IntegerArgumentType.getInteger(context, "round"));
            assertEquals(42, IntegerArgumentType.getInteger(context, "armyId"));
        }
    }

    @Test void promptWithoutAlternativesStillOffersManualCoordinatesAndRecall() {
        Component message = FrontierCommands.promptMessage(7, new FrontierWait(42, 3, 1, List.of()));
        assertTrue(message.getString().contains("剩余 1 秒"));
        assertFalse(message.getString().contains("改往备选地点"));
        assertEquals(List.of(ClickEvent.Action.SUGGEST_COMMAND, ClickEvent.Action.RUN_COMMAND),
                clicks(message).stream().map(ClickEvent::getAction).toList());
    }

    @Test void orderMustTargetAnExpeditionOfThisRoundAndKingdom() {
        var expedition = new Army(42, 3, 5, 0, 0, 20, 0);
        expedition.settling = true;
        assertTrue(FrontierCommands.matchesExpedition(7, 7, 3, expedition));
        assertFalse(FrontierCommands.matchesExpedition(7, 6, 3, expedition));
        assertFalse(FrontierCommands.matchesExpedition(7, 7, 2, expedition));
        assertFalse(FrontierCommands.matchesExpedition(7, 7, 3, null));
        expedition.settling = false;
        assertFalse(FrontierCommands.matchesExpedition(7, 7, 3, expedition));
    }

    private static List<ClickEvent> clicks(Component message) {
        return message.getSiblings().stream().map(part -> part.getStyle().getClickEvent())
                .filter(Objects::nonNull).toList();
    }
}
