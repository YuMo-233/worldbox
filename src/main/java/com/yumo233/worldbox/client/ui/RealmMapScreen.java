package com.yumo233.worldbox.client.ui;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.NativeImage;
import com.yumo233.worldbox.advisor.AdvisorClient;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.GameSetupKeys;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.command.YumoAiKeys;
import com.yumo233.yumoai.ui.YumoAiUi;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** 地面玩家也能查看和选中全局目标。只发个人选中状态，开拓和调兵仍由参谋确认。 */
public final class RealmMapScreen extends Screen {
    // 晨光羊皮令牌，沿用原生选区的文字和底色。
    private static final int PAPER = AreaSelectOverlay.BG_RAISED, INK = AreaSelectOverlay.TEXT_PRIMARY;
    private static final int SURFACE = 0xFFF7F1E3, MUTED = 0xFF574B39, ACTION = 0xFF2F5D50;
    private static final int ACCENT = 0xFF8A3E14, DANGER = 0xFFA02020, INFO = 0xFF2C5C8A;
    private static final int SHADE = 0xB02B2419;

    private RealmMap view;
    private RealmMap.Layout layout;
    private SandboxHeightmap terrain;
    private ResourceLocation image;
    private int resolution;
    private int phase;
    private int cursorX, cursorZ, cityId;

    public RealmMapScreen() {
        super(Component.translatable("worldbox.map.title"));
    }

    @Override protected void init() {
        layout = RealmMap.fit(width, height);
        SimSnapshot world = SimClientState.snapshot();
        if (view != null || world == null) return;
        phase = world.phase();
        view = new RealmMap(world.size());
        var selected = SimClientState.selectedKind() == SimSnapshot.SELECT_CITY
                ? world.city(SimClientState.selectedId()) : null;
        var site = SimClientState.markedSite();
        if (selected != null) focus(selected);
        else if (site != null) move(site.x(), site.z());
        else {
            var self = world.polity(AdvisorClient.selfPolityId());
            var capital = self == null ? null : world.city(self.capitalCityId());
            if (capital != null) focus(capital);
            else move(world.size() / 2, world.size() / 2);
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    private boolean valid(SimSnapshot world) {
        return ViewPhase.inSandbox(minecraft) && view != null && world != null && world.size() == view.size()
                && world.phase() == phase && phase != SimSnapshot.PHASE_PLACING;
    }

    @Override public void tick() {
        if (!valid(SimClientState.snapshot())) onClose();
    }

    @Override public void removed() {
        releaseImage();
        super.removed();
    }

    private void releaseImage() {
        if (image != null) minecraft.getTextureManager().release(image);
        image = null;
    }

    private void updateTerrain(SandboxHeightmap map) {
        if (terrain == map && image != null) return;
        releaseImage();
        terrain = map;
        resolution = Math.min(768, view.span());
        NativeImage pixels = new NativeImage(resolution, resolution, false);
        for (int v = 0; v < resolution; v++) {
            int z = view.z() + view.cell(v + 0.5, resolution);
            for (int u = 0; u < resolution; u++) {
                int x = view.x() + view.cell(u + 0.5, resolution);
                pixels.setPixelRGBA(u, v, RealmMap.terrain(map, x, z));
            }
        }
        image = minecraft.getTextureManager().register("worldbox_realm", new DynamicTexture(pixels));
    }

    private int px(int x) { return layout.left() + view.pixel(x - view.x(), layout.side()); }
    private int pz(int z) { return layout.top() + view.pixel(z - view.z(), layout.side()); }

    private void changeView(RealmMap next) {
        if (!next.equals(view)) {
            view = next;
            releaseImage();
        }
    }

    private void move(int x, int z) {
        cityId = 0;
        cursorX = Math.clamp(x, 0, view.size() - 1);
        cursorZ = Math.clamp(z, 0, view.size() - 1);
        changeView(view.reveal(cursorX, cursorZ));
    }

    private void focus(CityInfo city) {
        move(city.x(), city.z());
        cityId = city.id();
    }

    private void choose(SimSnapshot world) {
        if (cityId > 0 && world.city(cityId) != null) {
            SandboxInputHandler.select(SimSnapshot.SELECT_CITY, cityId);
        } else {
            SandboxInputHandler.select(SimSnapshot.SELECT_NONE, 0);
            SimClientState.markSite(RealmMap.site(terrain, cursorX, cursorZ));
        }
    }

    private boolean ready(SimSnapshot world) {
        return valid(world) && terrain != null && terrain == FarTerrainClient.heightmap();
    }

    private void ask(SimSnapshot world) {
        if (!ready(world)) return;
        choose(world);
        YumoAiUi.openChat();
    }

    private boolean button(double x, double y) {
        return x >= layout.column() && x < layout.column() + layout.panel()
                && y >= layout.footer() - 28 && y < layout.footer();
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        SimSnapshot world = SimClientState.snapshot();
        if (button == 1) {
            onClose();
            return true;
        }
        if (button != 0 || !ready(world)) return false;
        if (button(x, y)) {
            if (x >= layout.column() + layout.panel() - 48) onClose();
            else if (x < layout.column() + layout.panel() - 52) ask(world);
            return true;
        }
        if (!layout.contains(x, y)) return false;
        move(view.x() + view.cell(x - layout.left(), layout.side()),
                view.z() + view.cell(y - layout.top(), layout.side()));
        double best = Double.POSITIVE_INFINITY;
        if (!hasShiftDown()) {
            for (var city : world.cities()) {
                if (!view.visible(city.x(), city.z())) continue;
                double dx = Math.abs(px(city.x()) - x), dz = Math.abs(pz(city.z()) - y);
                if (dx <= 12 && dz <= 12 && dx * dx + dz * dz < best) {
                    best = dx * dx + dz * dz;
                    focus(city);
                }
            }
        }
        choose(world);
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (view == null || dy == 0 || !layout.contains(x, y)) return false;
        changeView(view.zoom(x - layout.left(), y - layout.top(), layout.side(), dy > 0));
        return true;
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (GameSetupKeys.openMap.matches(key, scan)) {
            onClose();
            return true;
        }
        SimSnapshot world = SimClientState.snapshot();
        if (!ready(world)) return super.keyPressed(key, scan, modifiers);
        if (YumoAiKeys.OPEN_CHAT.matches(key, scan) || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            ask(world);
            return true;
        }
        int step = hasShiftDown() ? 8 : 1;
        switch (key) {
            case GLFW.GLFW_KEY_TAB -> {
                var towns = world.cities();
                if (towns.isEmpty()) return true;
                var selected = world.city(cityId);
                int index = selected == null ? -1 : towns.indexOf(selected);
                focus(towns.get(index < 0 ? 0 : Math.floorMod(index + (hasShiftDown() ? -1 : 1), towns.size())));
            }
            case GLFW.GLFW_KEY_LEFT -> move(cursorX - step, cursorZ);
            case GLFW.GLFW_KEY_RIGHT -> move(cursorX + step, cursorZ);
            case GLFW.GLFW_KEY_UP -> move(cursorX, cursorZ - step);
            case GLFW.GLFW_KEY_DOWN -> move(cursorX, cursorZ + step);
            case GLFW.GLFW_KEY_EQUAL, GLFW.GLFW_KEY_MINUS -> {
                changeView(view.reveal(cursorX, cursorZ));
                changeView(view.zoom(px(cursorX) - layout.left(), pz(cursorZ) - layout.top(),
                        layout.side(), key == GLFW.GLFW_KEY_EQUAL));
            }
            default -> { return super.keyPressed(key, scan, modifiers); }
        }
        return true;
    }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, SHADE);
        var world = SimClientState.snapshot();
        var map = FarTerrainClient.heightmap();
        if (!valid(world) || map == null || map.size() != world.size()) {
            g.drawCenteredString(font, tr("loading"), width / 2, height / 2, PAPER);
            return;
        }
        updateTerrain(map);
        int x = layout.left(), y = layout.top(), side = layout.side();
        int left = layout.column(), right = left + layout.panel();
        int top = layout.header(), bottom = layout.footer();
        g.fill(x - 8, top - 8, right + 8, bottom + 8, SURFACE);
        g.renderOutline(x - 9, top - 9, right - x + 18, bottom - top + 18, MUTED);
        g.renderOutline(x - 1, y - 1, side + 2, side + 2, INK);
        g.blit(image, x, y, side, side, 0, 0, resolution, resolution, resolution, resolution);
        g.enableScissor(x, y, x + side, y + side);
        int self = AdvisorClient.selfPolityId();
        for (var army : world.armies()) {
            if (!view.visible(army.x(), army.z())) continue;
            int u = px(army.x()), v = pz(army.z());
            g.fill(u - 3, v - 3, u + 4, v + 4, PAPER);
            g.fill(u - 2, v - 2, u + 3, v + 3, world.polityColor(army.polityId()));
        }
        for (var city : world.cities()) {
            if (!view.visible(city.x(), city.z())) continue;
            int u = px(city.x()), v = pz(city.z());
            int color = world.polityColor(city.polityId());
            g.fill(u - 7, v - 4, u + 8, v + 6, INK);
            g.fill(u - 6, v - 3, u + 7, v + 5, PAPER);
            g.fill(u - 5, v - 2, u + 6, v + 4, color);
            for (int i = -6; i <= 3; i += 5) g.fill(u + i, v - 6, u + i + 3, v - 2, INK);
            g.fill(u - 1, v + 1, u + 2, v + 5, PAPER);
            if (self == city.polityId()) {
                g.fill(u - 6, v - 13, u - 5, v - 5, INK);
                g.fill(u - 5, v - 13, u + 4, v - 8, PAPER);
                g.fill(u - 5, v - 12, u + 3, v - 9, color);
            }
        }
        if (view.visible(cursorX, cursorZ)) {
            int u = px(cursorX), v = pz(cursorZ);
            int r = cityId == 0 ? 6 : 11;
            g.renderOutline(u - r - 1, v - r - 1, 2 * r + 3, 2 * r + 3, INK);
            g.renderOutline(u - r, v - r, 2 * r + 1, 2 * r + 1, PAPER);
            g.renderOutline(u - r + 1, v - r + 1, 2 * r - 1, 2 * r - 1, PAPER);
            if (cityId == 0) g.fill(u - 1, v - 1, u + 2, v + 2, INK);
        }
        g.disableScissor();
        boolean hovering = layout.contains(mouseX, mouseY);
        if (hovering) {
            g.renderOutline(mouseX - 3, mouseY - 3, 7, 7, INK);
            g.renderOutline(mouseX - 2, mouseY - 2, 5, 5, PAPER);
        }
        drawDetails(g, world, self, mouseX, mouseY);
    }

    private void drawDetails(GuiGraphics g, SimSnapshot world, int self, int mouseX, int mouseY) {
        int left = layout.column(), right = left + layout.panel(), w = layout.panel() - 12;
        int top = layout.header(), bottom = layout.footer();
        int gap = (bottom - top - 216) / 5;
        int h = top + 42 + gap;
        int x = left + 6;
        label(g, tr("title"), x, top + 2, w, 2, ACCENT);
        label(g, tr("day", world.day(), world.polities().size()), x, top + 24, w, 1.5f, MUTED);
        g.fill(left, h, right, h + 102 + gap, PAPER);
        CityInfo city = world.city(cityId);
        String example;
        if (city != null) {
            var owner = world.polity(city.polityId());
            boolean own = city.polityId() == self;
            String realm = owner == null ? "" : owner.name();
            String location = tr("city", city.id()) + "  " + coords();
            boolean compact = font.width(location) * 1.5f > w;
            label(g, compact ? coords() : location, x, h + 5, w, 1.5f, MUTED);
            String name = compact ? "#" + city.id() + "  " + city.name() : city.name();
            label(g, name, x, h + 24, w, 1.75f, INK);
            int ownerWidth = w;
            if (own) {
                String policy = tr("policy." + CityPolicy.fromIdOrDefault(city.policy()).id());
                int badge = (int) Math.ceil(font.width(policy) * 1.5f) + 10;
                int badgeX = x + w - badge;
                g.fill(badgeX, h + 41, x + w, h + 59, ACTION);
                label(g, policy, badgeX + 5, h + 44, badge - 10, 1.5f, PAPER);
                ownerWidth -= badge + 5;
            }
            label(g, own ? tr("own", realm) : realm, x, h + 44, ownerWidth, 1.5f, own ? ACTION : ACCENT);
            label(g, tr("reserve", city.troops()), x, h + 63 + gap / 2, w, 1.75f, INK);
            label(g, tr("pop", city.population()), x, h + 83 + gap, w, 1.5f, INK);
            example = tr("example", tr(own ? "muster" : "target"));
        } else {
            var site = RealmMap.site(terrain, cursorX, cursorZ);
            label(g, tr(site.water() ? "water" : "site"), x, h + 5, w, 1.5f, MUTED);
            label(g, coords(), x, h + 24, w, 1.75f, INK);
            String gain = site.foodGain() > 0 ? tr("coast", site.foodGain()) : tr("dry");
            label(g, site.water() ? tr("blocked") : gain, x, h + 44, w, 1.5f, site.water() ? DANGER : INFO);
            if (!site.water()) {
                int wood = site.resources().woodlandPercent(), ore = site.resources().mineralPercent();
                String values = tr("resource", wood, ore);
                if (font.width(values) * 1.5f > w) values = tr("short_resource", wood, ore);
                label(g, values, x, h + 63 + gap / 2, w, 1.5f, INK);
            }
            double distance = world.cities().stream().filter(c -> c.polityId() == self)
                    .mapToDouble(c -> Math.hypot(c.x() - cursorX, c.z() - cursorZ)).min().orElse(-1);
            if (distance >= 0) label(g, tr("distance", Math.round(distance)), x, h + 83 + gap, w, 1.5f, MUTED);
            example = site.water() ? tr("unknown") : tr("example", tr("colony"));
        }
        if (gap >= 9) {
            label(g, tr("army", world.armies().size()), x, h + 105 + gap, w, 1.5f, MUTED);
            if (gap >= 20) label(g, tr("precise"), x, bottom - 68 - gap, w, 1.5f, MUTED);
        }
        label(g, example, x, bottom - 66, w, 1.5f, ACTION);
        label(g, tr("zoom"), x, bottom - 48, w, 1.5f, MUTED);
        boolean over = button(mouseX, mouseY);
        boolean back = over && mouseX >= right - 48;
        g.fill(left, bottom - 28, right - 52, bottom, over && !back ? ACCENT : ACTION);
        label(g, tr("ask", YumoAiKeys.OPEN_CHAT.getTranslatedKeyMessage().getString()),
                left + 7, bottom - 20, right - left - 64, 1.5f, PAPER);
        g.fill(right - 48, bottom - 28, right, bottom, back ? INK : MUTED);
        label(g, tr("back"), right - 39, bottom - 20, 36, 1.5f, PAPER);
    }

    private String coords() { return "(" + cursorX + ", " + cursorZ + ")"; }

    private static String tr(String key, Object... args) {
        return Component.translatable("worldbox.map." + key, args).getString();
    }

    private void label(GuiGraphics g, String text, int x, int y, int width, float scale, int color) {
        int pixels = (int) (width / scale);
        if (font.width(text) > pixels) text = font.plainSubstrByWidth(text, pixels - font.width("…")) + "…";
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        g.drawString(font, text, 0, 0, color, false);
        g.pose().popPose();
    }
}
