package com.yumo233.worldbox.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@code /worldbox diplo respond} 的「以谁的名义答复」判定。
 *
 * <p>钉三件事：不带参数时就是调用者自己的国（老行为一位不改）；只有 op / 上帝能代别人答；指名的
 * 王国不存在时返回 -1 让命令层报错。判定本身抽在 {@link DiplomacyActor} 里，所以不需要起 MC。</p>
 */
class DiplomacyActorTest {

    @Test
    void withoutPolityArgumentAlwaysAnswersAsSelf() {
        assertEquals(7, DiplomacyActor.resolve(null, false, 7, false), "普通玩家不传参数 = 自己");
        assertEquals(7, DiplomacyActor.resolve(null, true, 7, false), "op 不传参数也是自己，不会乱猜一个国");
        assertEquals(7, DiplomacyActor.resolve(null, true, 7, true), "不传参数时别的国存不存在都不影响");
        assertEquals(0, DiplomacyActor.resolve(null, true, 0, true), "没有国的调用者还是 0（命令层据此报错）");
    }

    @Test
    void onlyOpOrGodMayAnswerAsAnotherPolity() {
        assertEquals(3, DiplomacyActor.resolve(3, true, 7, true), "op 指名王国 #3，就以 #3 的身份答");
        assertEquals(7, DiplomacyActor.resolve(3, false, 7, true), "普通玩家带了编号也只能按自己的国算");
    }

    @Test
    void unknownPolityIsReportedAsMissing() {
        assertEquals(-1, DiplomacyActor.resolve(9, true, 7, false), "指名的王国不存在要回 -1，不能悄悄换成自己");
    }
}
