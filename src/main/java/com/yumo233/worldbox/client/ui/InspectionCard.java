package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;

import com.yumo233.worldbox.client.render.TreeSiteStore;
import com.yumo233.worldbox.client.setup.PlacementConfirm;
import com.yumo233.worldbox.client.setup.SetupClientState;
import com.yumo233.worldbox.net.CivicInspectionNetwork.DeathReading;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SurfaceOre;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** 选中地块、个体和营地选址的只读详情。 */
record InspectionCard(String title, List<Row> rows, boolean individual) {
    static final int MAX_ROWS = 6;
    record Row(String label, String value) {}

    private static LandInspection.Reading last;
    private static SurfaceOre lastOre;
    private static InspectionCard cached;
    private static String language;

    static void reset() {
        last = null;
        lastOre = null;
        cached = null;
    }

    static InspectionCard hover(Minecraft mc) {
        double x = GodAim.mouseGuiX(mc), y = GodAim.mouseGuiY(mc);
        if (SetupClientState.selecting() && PlacementConfirm.previewing()) {
            return at(PlacementConfirm.x(), PlacementConfirm.z());
        }
        if (mc.screen != null || SandboxInputHandler.godMapCovered(mc, x, y)) {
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

    static InspectionCard at(int x, int z) {
        var reading = LandInspection.sample(x, z);
        var site = TreeSiteStore.oreAt(x, z);
        var ore = site == null ? null : site.ore();
        String lang = HudText.language();
        if (reading.equals(last) && ore == lastOre && lang.equals(language)) return cached;
        last = reading;
        lastOre = ore;
        language = lang;
        cached = land(reading, ore);
        return cached;
    }

    static InspectionCard land(LandInspection.Reading reading) {
        return land(reading, null);
    }

    static InspectionCard land(LandInspection.Reading reading, SurfaceOre ore) {
        String terrain = ore == null ? text(reading.terrain().name().toLowerCase(Locale.ROOT))
                : Component.translatable("block.minecraft." + ore.name().toLowerCase(Locale.ROOT) + "_ore").getString();
        var rows = new ArrayList<Row>();
        if (ore == null && reading.terrain() == LandInspection.Terrain.WATER) {
            rows.add(new Row(terrain, text("nocamp")));
            addStock(rows, "tree", reading.trees());
        } else {
            int trees = reading.trees().orElse(0);
            rows.add(new Row(terrain, trees > 0 ? text("tree") + " " + trees : ""));
        }
        addStock(rows, "coal", reading.coal());
        addStock(rows, "iron", reading.iron());
        addStock(rows, "diamond", reading.diamond());
        // 采样结果中的水域没有可用于落营的地利。
        reading.siteResources().ifPresent(site -> {
            int woods = site.woodlandPercent();
            int rock = site.mineralPercent();
            if (woods > 0 && rock > 0) {
                rows.add(new Row(text("land"), woods + "% / " + rock + "%"));
            } else if (woods > 0) {
                rows.add(new Row(text("woodland"), woods + "%"));
            } else if (rock > 0) {
                rows.add(new Row(text("mineral"), rock + "%"));
            }
            if (site.waterDistance() >= 0) {
                String water = text("blocks", site.waterDistance());
                int bonus = (int) Math.round((site.foodMultiplier() - 1) * 100);
                if (bonus > 0) water += " · " + text("food_bonus") + " +" + bonus + "%";
                rows.add(new Row(text("food"), water));
            }
        });
        return new InspectionCard(reading.x() + ", " + reading.z(), List.copyOf(rows), false);
    }

    static InspectionCard individual(IndividualSelection.Details d, SimSnapshot snapshot) {
        return individual(d, snapshot, null, false);
    }

    static InspectionCard individual(IndividualSelection.Details d, SimSnapshot snapshot,
                                     DeathReading death, boolean died) {
        var rows = new ArrayList<Row>();
        String name = display(d.name());
        String species = display(d.species());
        add(rows, "name", name);
        if (!name.equals(species)) add(rows, "species", species);
        var city = d.cityId() > 0 && snapshot != null ? snapshot.city(d.cityId()) : null;
        if (city != null) add(rows, "city", city.name());
        add(rows, "job", display(d.occupation()));
        if (death != null) {
            rows.add(new Row(CivicInspectionText.label("死因", "Death cause"), CivicInspectionText.cause(death.cause())));
            if (!death.killer().isBlank()) {
                rows.add(new Row(CivicInspectionText.label("伤害来源", "Attacker"), death.killer()));
            }
        } else if (died) {
            rows.add(new Row(text("status"), CivicInspectionText.label("已死亡，死因未确认", "Died, cause unknown")));
        } else if (d.available()) {
            add(rows, "action", display(d.behavior()));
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

    private static String display(Component value) {
        return value == null ? "" : value.getString();
    }

    private static void add(List<Row> rows, String label, String value) {
        if (value != null && !value.isBlank()) rows.add(new Row(text(label), value));
    }

    private static void addStock(List<Row> rows, String label, OptionalInt count) {
        int amount = count.orElse(0);
        if (amount > 0) rows.add(new Row(text(label), Integer.toString(amount)));
    }

    private static String text(String id, Object... args) {
        return HudText.tr("worldbox.inspect." + id, args);
    }
}
