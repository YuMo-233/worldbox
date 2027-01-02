package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.net.RealmQuestionClient;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.RealmQuestion;
import net.minecraft.client.Minecraft;

/** 奏报和场景请示共用行动文案与定位口径。 */
final class RealmQuestionView {
    enum Action {
        ACCEPT("确认"), REJECT("取消"), LOCATE("定位");

        final String label;

        Action(String label) {
            this.label = label;
        }

        String labelFor(RealmQuestion question) {
            if (this != ACCEPT) return label;
            return switch (question.kind()) {
                case DECLARE_WAR -> "确认宣战";
                case BETRAYAL -> "毁约开战";
            };
        }
    }

    private RealmQuestionView() {}

    static String title(RealmQuestion question) {
        return switch (question.kind()) {
            case DECLARE_WAR -> "向" + question.targetName() + "宣战";
            case BETRAYAL -> "与" + question.targetName() + "毁约并开战";
        };
    }

    static String expiry(RealmQuestion question) {
        return "第 " + question.expiresDay() + " 天到期";
    }

    static String receipt(RealmQuestion.Receipt receipt) {
        return receipt == null ? "" : receipt.message();
    }

    static SimSnapshot.CityInfo targetCity(SimSnapshot snapshot, RealmQuestion question) {
        if (snapshot == null) return null;
        var city = snapshot.city(question.targetCityId());
        if (city != null && city.polityId() == question.targetPolityId()) return city;
        var polity = snapshot.polity(question.targetPolityId());
        if (polity == null) return null;
        var capital = snapshot.city(polity.capitalCityId());
        return capital != null && capital.polityId() == polity.id() ? capital : null;
    }

    static void act(Minecraft minecraft, RealmQuestion question, Action action) {
        if (!ViewPhase.inSandbox(minecraft) || minecraft.player == null
                || !RealmQuestionClient.questions().contains(question)) return;
        switch (action) {
            case ACCEPT -> RealmQuestionClient.respond(question, true);
            case REJECT -> RealmQuestionClient.respond(question, false);
            case LOCATE -> {
                var city = targetCity(SimClientState.snapshot(), question);
                if (city == null) return;
                if (minecraft.screen != null) minecraft.screen.onClose();
                SandboxInputHandler.select(SimSnapshot.SELECT_CITY, city.id());
                SandboxInputHandler.focusCity(city);
            }
        }
    }
}
