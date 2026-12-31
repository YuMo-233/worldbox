package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;

import com.yumo233.worldbox.client.setup.PlacementConfirm;
import com.yumo233.worldbox.client.setup.SetupClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** 悬停只读地面，既不发送点选命令，也不改变参谋的目标。 */
record InspectionCard(String title, List<Row> rows, boolean individual) {
    static final int MAX_ROWS = 6;
    record Row(String label, String value) {}

    private static LandInspection.Reading last;
    private static InspectionCard cached;
    private static String language;

    static void reset() {
        last = null;
        cached = null;
    }

    static InspectionCard hover(Minecraft mc, boolean dragging) {
        double x = GodAim.mouseGuiX(mc), y = GodAim.mouseGuiY(mc);
        if (SetupClientState.selecting() && PlacementConfirm.previewing()) {
            return at(PlacementConfirm.x(), PlacementConfirm.z());
        }
        if (dragging || mc.screen != null || SandboxInputHandler.godMapCovered(mc, x, y)) {
            if (cached != null) return cached;
        } else if (SetupClientState.hasHover()) {
            return at(SetupClientState.hoverX(), SetupClientState.hoverZ());
        } else {
            int[] hit = InspectionPicking.ground(mc, SandboxInputHandler.camera(mc), SimClientState.snapshot(), x, y);
            if (hit != null) return at(hit[0], hit[1]);
            reset();
            return new InspectionCard(text("resource"), List.of(new Row(text("location"), text("outside"))), false);
        }
        return new InspectionCard(text("resource"), List.of(new Row(text("location"), text("point"))), false);
    }

    private static InspectionCard at(int x, int z) {
        var reading = LandInspection.sample(x, z);
        String lang = HudText.language();
        if (reading.equals(last) && lang.equals(language)) return cached;
        last = reading;
        language = lang;
        cached = land(reading);
        return cached;
    }

    static InspectionCard land(LandInspection.Reading reading) {
        String terrain = text(reading.terrain().name().toLowerCase(Locale.ROOT));
        var rows = new ArrayList<Row>();
        if (reading.terrain() == LandInspection.Terrain.WATER) {
            rows.add(new Row(terrain, text("nocamp")));
        } else {
            rows.add(new Row(terrain, text("tree") + " " + count(reading.trees())));
        }
        boolean unknown = reading.coal().isEmpty() && reading.iron().isEmpty() && reading.diamond().isEmpty();
        rows.add(new Row(text("ores"), unknown ? text("unknown")
                : count(reading.coal()) + "/" + count(reading.iron()) + "/" + count(reading.diamond())));
        reading.siteResources().ifPresent(site -> {
            rows.add(new Row(text("land"), site.woodlandPercent() + "% / " + site.mineralPercent() + "%"));
            String water = site.waterDistance() < 0 ? text("none") : text("blocks", site.waterDistance());
            rows.add(new Row(text("food"), water + " / +" + Math.round(100 * (site.foodMultiplier() - 1)) + "%"));
        });
        return new InspectionCard(reading.x() + ", " + reading.z(), List.copyOf(rows), false);
    }

    static InspectionCard individual(IndividualSelection.Details d, SimSnapshot snapshot) {
        var rows = new ArrayList<Row>();
        add(rows, "name", d.name());
        if (!java.util.Objects.equals(d.name(), d.species())) add(rows, "species", d.species());
        var city = d.cityId() > 0 ? snapshot.city(d.cityId()) : null;
        if (city != null) rows.add(new Row(text("city"), city.name()));
        add(rows, "job", d.occupation());
        if (d.available()) {
            add(rows, "action", d.behavior());
            if (d.health() != null && d.maxHealth() != null) {
                rows.add(new Row(text("health"), hp(d.health()) + " / " + hp(d.maxHealth())));
            }
        } else {
            rows.add(new Row(text("status"), text("lost")));
        }
        return new InspectionCard(text("individual"), List.copyOf(rows), true);
    }

    private static String hp(float value) {
        return value == (int) value ? Integer.toString((int) value) : String.format(Locale.ROOT, "%.1f", value);
    }

    private static void add(List<Row> rows, String label, Component value) {
        if (value != null && !value.getString().isBlank()) rows.add(new Row(text(label), value.getString()));
    }

    private static String count(OptionalInt count) {
        return count.isPresent() ? Integer.toString(count.getAsInt()) : text("unknown");
    }

    private static String text(String id, Object... args) {
        return HudText.tr("worldbox.inspect." + id, args);
    }
}
