package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 选中面板那行上手引导的一次性状态单测（Item 255）。
 *
 * <p>规则：本次进沙盘<b>还没选过</b>任何城市 / 军队、而且当前也没选中，才露这一行；
 * 只要选过一次，这辈子这次进沙盘都不再出现；重进沙盘由 {@link SandboxHud} 调 {@code reset()}
 * 清零，引导重新给一遍。</p>
 *
 * <p>纯内存布尔，不碰 DOM、不碰快照，直接测这个状态机。</p>
 */
class SelectionHintStateTest {

    @BeforeEach
    void resetState() {
        SelectionHintState.reset();
    }

    @Test
    @DisplayName("一次都没选过、当前也没选中：引导行该露")
    void showsBeforeAnySelection() {
        assertFalse(SelectionHintState.everSelected(), "还没选过东西");
        assertTrue(SelectionHintState.shouldShow(false), "空着的时候要把引导给出来");
    }

    @Test
    @DisplayName("一次都没选过、但当前选中着东西：引导行不露")
    void notShownWhileSomethingIsSelected() {
        assertFalse(SelectionHintState.shouldShow(true), "选中着东西时不需要再教怎么点");
        assertFalse(SelectionHintState.everSelected(), "还没真选过，标记位不该被这次调用置上");
    }

    @Test
    @DisplayName("选中过一次之后：哪怕后来又清空了，引导行也不回来")
    void goneForGoodAfterFirstSelection() {
        SelectionHintState.markSelected();
        assertTrue(SelectionHintState.everSelected(), "标记位已置上");
        assertFalse(SelectionHintState.shouldShow(false), "选过之后空着也不再给引导");
        assertFalse(SelectionHintState.shouldShow(true), "选着的时候当然不给");
    }

    @Test
    @DisplayName("重进沙盘 reset 之后：引导重新给一遍")
    void resetRearmsTheHint() {
        SelectionHintState.markSelected();
        assertFalse(SelectionHintState.shouldShow(false), "选过之后不给");
        SelectionHintState.reset();
        assertFalse(SelectionHintState.everSelected(), "reset 把标记位清了");
        assertTrue(SelectionHintState.shouldShow(false), "新进沙盘第一屏还是要给引导");
    }

    @Test
    @DisplayName("每次进沙盘只引导一次：不是每次空着都引导")
    void onlyOneShoutOutPerSandboxSession() {
        SelectionHintState.markSelected();
        SelectionHintState.markSelected();
        SelectionHintState.markSelected();
        assertFalse(SelectionHintState.shouldShow(false), "重复标记不会把引导再弄回来");
    }
}
