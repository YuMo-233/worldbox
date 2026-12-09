package com.yumo233.worldbox.god;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 捏地形命令树的解析与结构。
 *
 * <p>只碰 {@link SandboxGodCommands.Tree}（纯 Brigadier，不引用 net.minecraft），
 * 单测源集里没有 Minecraft 也能跑；执行器全换成返回 0 的假货，只验证解析。</p>
 */
class SandboxGodCommandsTreeTest {

    private static final List<String> MODES = List.of("raise", "lower", "flatten");

    @Test
    void parsesAllSixEntrances() {
        CommandDispatcher<Object> dispatcher = dispatcher();
        for (String command : List.of(
                "sculpt raise 4 8",
                "sculpt lower 4 8",
                "sculpt flatten 4 8",
                "sculpt at 10 10 raise 4 8",
                "sculpt at 10 10 lower 4 8",
                "sculpt at 10 10 flatten 4 8")) {
            // execute 会在没解析完时抛 CommandSyntaxException，比 parse 更严格。
            assertDoesNotThrow(() -> dispatcher.execute(command, null), command);
        }
    }

    @Test
    void rejectsUnknownMode() {
        CommandDispatcher<Object> dispatcher = dispatcher();
        assertThrows(CommandSyntaxException.class,
                () -> dispatcher.execute("sculpt bogus 4 8", null));
        assertThrows(CommandSyntaxException.class,
                () -> dispatcher.execute("sculpt at 1 2 bogus 4 8", null));
    }

    @Test
    void modesAreSiblingsUnderSculpt() {
        CommandNode<Object> sculpt = dispatcher().getRoot().getChild("sculpt");
        assertNotNull(sculpt, "sculpt 根节点");
        assertTrue(childNames(sculpt).containsAll(List.of("undo", "at", "raise", "lower", "flatten")),
                "sculpt 的 children：" + childNames(sculpt));
        // 直接子节点：lower / flatten 不能再藏在 raise 底下。
        assertNotNull(sculpt.getChild("lower"), "sculpt 直接子节点 lower");
        assertNotNull(sculpt.getChild("flatten"), "sculpt 直接子节点 flatten");
    }

    @Test
    void modesAreSiblingsUnderAt() {
        CommandNode<Object> z = atZNode();
        assertNotNull(z, "at <x> <z> 的 z 节点");
        assertTrue(childNames(z).containsAll(MODES), "at <x> <z> 的 children：" + childNames(z));
    }

    @Test
    void raiseHasNoModeChildren() {
        // 这次 bug 的直接钉点：旧实现把 lower / flatten 挂成 raise 的子命令。
        CommandNode<Object> raise = dispatcher().getRoot().getChild("sculpt").getChild("raise");
        assertNotNull(raise);
        assertFalse(childNames(raise).contains("lower"), "raise 的 children 里不该有 lower：" + childNames(raise));
        assertFalse(childNames(raise).contains("flatten"), "raise 的 children 里不该有 flatten：" + childNames(raise));
    }

    @Test
    void atRaiseHasNoModeChildren() {
        CommandNode<Object> raise = atZNode().getChild("raise");
        assertNotNull(raise);
        assertFalse(childNames(raise).contains("lower"), "at 下 raise 的 children：" + childNames(raise));
        assertFalse(childNames(raise).contains("flatten"), "at 下 raise 的 children：" + childNames(raise));
    }

    private static CommandDispatcher<Object> dispatcher() {
        CommandDispatcher<Object> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SandboxGodCommands.Tree.build(
                context -> 0,
                mode -> context -> 0,
                mode -> context -> 0));
        return dispatcher;
    }

    private static CommandNode<Object> atZNode() {
        return dispatcher().getRoot().getChild("sculpt").getChild("at").getChild("x").getChild("z");
    }

    private static Set<String> childNames(CommandNode<Object> node) {
        return node.getChildren().stream().map(CommandNode::getName).collect(Collectors.toSet());
    }
}
