package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class TrialPolicyWordsTest {
    @Test void rewritesOneWholeSpokenOrderWithTheOriginalCityReference() {
        assertEquals("把北关的城策改成守城", TrialPolicyWords.forModel("北关的人先留在家里"));
        assertEquals("把这座城的城策改成守城", TrialPolicyWords.forModel("让这座城的守军平时就留在城里"));
        assertEquals("把这座城的城策改成守城", TrialPolicyWords.forModel("嗯，现在就让这座城留守吧。"));
        assertEquals("嗯", TrialPolicyWords.forModel("嗯"));
        assertEquals("把这座城的城策改成守城", TrialPolicyWords.forModel("军师，请让这座城留守吧。"));
        assertEquals("把Dev 城的城策改成守城", TrialPolicyWords.forModel("Dev 城的居民先留在家里！"));
        assertEquals("把北关的城策改成扩张", TrialPolicyWords.forModel("让北关自己往外开拓"));
        assertEquals("把这座城的城策改成扩张", TrialPolicyWords.forModel("这座城恢复自主扩张"));
        assertEquals("把北关的城策改成扩张", TrialPolicyWords.forModel("北关放手让居民自己开拓"));
    }

    @Test void passesOtherMessagesThroughExactlyAsEntered() {
        for (String words : List.of(" 让这座城留守吗？ ", "能不能让北关的人先留在家里",
                "留守", "自己往外开拓", "先留在家里", "让居民先留在家里", "让大家先留在家里", "恢复自主扩张",
                "不要让北关的人先留在家里", "北关的人别留在家里", "全国恢复自主扩张",
                "暂时暂停全国开拓", "全部城市的人留在家里", "北关和南关的人先留在家里",
                "明天让北关的人留在家里", "北关等兵够了后再留守", "让这座城最低留守30人",
                "北关留三十人留守", "北关留守，南关恢复自主扩张", "先让北关留守再让南关开拓",
                "让北关派人往外开拓新城", "如果让北关自己往外开拓", "北关想自己往外开拓",
                "军师，把这座城改成守城")) {
            assertEquals(words, TrialPolicyWords.forModel(words), words);
        }
    }
}
