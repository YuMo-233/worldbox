package com.yumo233.worldbox.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item 324：调试旋钮收进 {@code /worldbox debug} 前缀之后，<b>命令仍然敲得动</b>。
 *
 * <p>{@link DebugCommands} 是纯 Brigadier（不引用 net.minecraft），这里用假执行器建树，
 * 既钉「{@code debug pixel shade 0.5 1.0} 之类仍能解析并分发到对的叶子」，
 * 也钉「根下不再有 pixel / sprite」——收进去不等于删掉，但也不该在根上再留一份。</p>
 */
class DebugCommandsTreeTest {

    @Test
    void everyDebugLeafStillParsesAndDispatches() {
        List<DebugCommands.Leaf> fired = new ArrayList<>();
        CommandDispatcher<Object> dispatcher = dispatcher(fired);
        for (String command : List.of(
                "debug pixel on",
                "debug pixel off",
                "debug pixel debug 3",
                "debug pixel shade 0.5 1.0",
                "debug sprite on",
                "debug sprite off",
                "debug sprite info",
                "debug sprite debug 2",
                "debug sprite lift 1.5",
                "debug sprite minpx 2.0",
                "debug sprite nodepth on",
                "debug sprite nodepth off")) {
            assertDoesNotThrow(() -> dispatcher.execute(command, null), command);
        }
        assertEquals(List.of(
                DebugCommands.Leaf.PIXEL_ON,
                DebugCommands.Leaf.PIXEL_OFF,
                DebugCommands.Leaf.PIXEL_DEBUG,
                DebugCommands.Leaf.PIXEL_SHADE,
                DebugCommands.Leaf.SPRITE_ON,
                DebugCommands.Leaf.SPRITE_OFF,
                DebugCommands.Leaf.SPRITE_INFO,
                DebugCommands.Leaf.SPRITE_DEBUG,
                DebugCommands.Leaf.SPRITE_LIFT,
                DebugCommands.Leaf.SPRITE_MINPX,
                DebugCommands.Leaf.SPRITE_NODEPTH_ON,
                DebugCommands.Leaf.SPRITE_NODEPTH_OFF), fired);
    }

    @Test
    void argumentsAreRangeChecked() {
        CommandDispatcher<Object> dispatcher = dispatcher(new ArrayList<>());
        // 原有的取值范围不能因为换了前缀就放宽。
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("debug pixel debug 5", null));
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("debug sprite debug 4", null));
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("debug pixel shade 0.5", null));
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("debug sprite nodepth", null));
    }

    @Test
    void knobsLiveUnderDebugOnly() {
        CommandDispatcher<Object> dispatcher = dispatcher(new ArrayList<>());
        CommandNode<Object> debug = dispatcher.getRoot().getChild("debug");
        assertNotNull(debug, "debug 根节点");
        Set<String> children = debug.getChildren().stream()
                .map(CommandNode::getName).collect(Collectors.toSet());
        assertTrue(children.containsAll(List.of("pixel", "sprite")), "debug 下该有 pixel / sprite：" + children);
        // 收进 debug 后根上不该再有同名节点（不然补全里还是两份）。
        assertNull(dispatcher.getRoot().getChild("pixel"), "根上不该还有 pixel");
        assertNull(dispatcher.getRoot().getChild("sprite"), "根上不该还有 sprite");
    }

    private static CommandDispatcher<Object> dispatcher(List<DebugCommands.Leaf> fired) {
        CommandDispatcher<Object> dispatcher = new CommandDispatcher<>();
        dispatcher.register(DebugCommands.build((source, leaf, context) -> {
            fired.add(leaf);
            return 0;
        }));
        return dispatcher;
    }
}
