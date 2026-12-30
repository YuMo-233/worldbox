package dev.descent;

import com.google.gson.Gson;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.glfw.GLFWNativeX11;
import org.lwjgl.system.Platform;

@Mod("descent758")
public final class Probe {
    private static final Gson JSON = new Gson();
    private static final Path DIR = Path.of("descent758");
    private static final Path COMMAND = DIR.resolve("request");
    private static final ConcurrentLinkedQueue<Sample> SAMPLES = new ConcurrentLinkedQueue<>();
    private static final List<Map<String, Object>> INPUT = new ArrayList<>();
    private static volatile boolean installed, measuring;
    private static Thread renderThread;
    private static String revision, tag = "off";
    private static long sequence, prior, eyeNs, hidden;
    private static double eyeY;
    private static boolean pictures, endpoint;
    private static Map<String, int[]> sites;
    private static Map<String, Object> current;

    public Probe() throws IOException {
        try (var stamp = Probe.class.getResourceAsStream("/descent758.version")) {
            revision = new String(stamp.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
        NeoForge.EVENT_BUS.register(this);
        installed = true;
    }

    // 只保存时间和类名、方法、行号。无参数、路径、用户信息或其它线程。
    private record Sample(long ns, List<String> stack) {}

    private static void startSampler(long window) throws IOException {
        renderThread = Thread.currentThread();
        long nativeWindow = Platform.get() == Platform.WINDOWS
                ? GLFWNativeWin32.glfwGetWin32Window(window) : GLFWNativeX11.glfwGetX11Window(window);
        Files.writeString(DIR.resolve("window"), Long.toString(nativeWindow));
        Thread.ofPlatform().daemon().name("758-render-sampler").start(() -> {
            while (renderThread.isAlive()) {
                try {
                    Thread.sleep(measuring ? 4 : 20);
                } catch (InterruptedException stop) {
                    return;
                }
                if (!measuring) continue;
                long start = System.nanoTime();
                var stack = renderThread.getStackTrace();
                if (!measuring || stack.length == 0) continue;
                var methods = new ArrayList<String>();
                for (StackTraceElement f : stack) {
                    methods.add(f.getClassName() + "." + f.getMethodName() + ":" + f.getLineNumber());
                }
                SAMPLES.add(new Sample(start, methods));
            }
        });
    }

    public static void receive(long window, double dy) {
        long now = System.nanoTime();
        if (!measuring || Minecraft.getInstance().getWindow().getWindow() != window) return;
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("received", now);
        event.put("delta", dy);
        INPUT.add(event);
    }

    public static void step(double direction, boolean done) {
        long now = System.nanoTime();
        if (!measuring) return;
        if (INPUT.isEmpty()) INPUT.add(new LinkedHashMap<>()); // 缺接收戳，门禁拒绝
        var event = INPUT.getLast();
        event.put(done ? "end" : "begin", now);
        event.put(done ? "to" : "from", Minecraft.getInstance().player.getEyeY());
        event.put("direction", direction);
    }

    public static void eye(Camera camera) {
        if (measuring && camera == Minecraft.getInstance().gameRenderer.getMainCamera()) {
            eyeNs = System.nanoTime();
            eyeY = camera.getPosition().y;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void before(RenderLevelStageEvent event) {
        if ((!measuring && !tag.endsWith("-idle"))
                || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (!SandboxDimension.isSandbox(mc.level) || mc.player == null) return;
        var map = FarTerrainClient.heightmap();
        if (map == null || !FarTerrainClient.hasMesh()) return;
        if (sites == null) sites = Ground.sites(map);
        current = new LinkedHashMap<>();
        var pos = event.getCamera().getPosition();
        var view = ViewState.get();
        current.put("world", mc.level.dimension().location().toString());
        current.put("language", mc.getLanguageManager().getSelected());
        var server = mc.getSingleplayerServer();
        if (server == null) return;
        current.put("seed", server.getWorldData().worldGenOptions().seed());
        current.put("terrainSeed", SandboxChunkGenerator.effectiveSeed(server.getLevel(SandboxDimension.KEY)));
        current.put("day", mc.level.getDayTime() % 24000);
        current.put("clear", !mc.level.isRaining());
        current.put("clean", mc.screen == null && mc.player.isSpectator());
        current.put("camera", new double[]{pos.x, pos.y, pos.z});
        current.put("eye", eyeNs);
        current.put("setupY", eyeY);
        current.put("playerY", mc.player.getEyeY());
        current.put("yaw", mc.player.getYRot());
        current.put("pitch", mc.player.getXRot());
        current.put("height", mc.getWindow().getGuiScaledHeight() * mc.getWindow().getGuiScale());
        current.put("half", FarTerrainClient.viewHalfHeight(mc));
        current.put("phase", view.phase().name());
        current.put("range", List.of(view.nearBelow(), view.overviewAbove(), view.fadeMillis()));
        current.put("weight", view.orthoWeight());
        current.put("transition", view.transitioning() || ViewTransition.active());
        current.put("lod", FarTerrainClient.currentLod());
        current.put("projection", FarTerrainClient.currentProjectionMode().name());
        current.put("sea", map.seaLevel());
        current.put("boardSize", map.size());
        current.put("sites", sites);
        current.put("size", new int[]{mc.getMainRenderTarget().width, mc.getMainRenderTarget().height});
        current.put("hidden", ViewState.hiddenLayerCalls.get() - hidden);
        if (!measuring) return;
        int[] site = sites.get(tag.split("[.]")[1]);
        if (site == null) return;
        int y = Ground.sample(mc, map, site[0], site[1], current);
        current.put("stage", System.nanoTime());
        if (pictures && Pixels.project(event, current, site[0], y, site[1])) {
            Pixels.capture(current, "pre", false);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void after(RenderLevelStageEvent event) {
        if (!measuring || current == null) return;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            if (current.containsKey("pre")) Pixels.capture(current, "far", false);
            current.put("composed", System.nanoTime());
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            if (current.containsKey("pre")) Pixels.capture(current, "final", false);
            current.put("levelEnd", System.nanoTime());
        }
    }

    public static void beforeSwap() {
        if (!installed || current == null) return;
        if (current.containsKey("pre")) Pixels.capture(current, "back", endpoint);
        current.put("swapBegin", System.nanoTime());
    }

    public static void swapped() {
        long now = System.nanoTime();
        if (!installed) return;
        sequence++;
        try {
            if (!tag.equals("off")) {
                if (current == null) current = new LinkedHashMap<>();
                current.put("revision", revision);
                current.put("tag", tag);
                current.put("frame", sequence);
                current.put("prior", prior);
                current.put("swap", now);
                current.put("input", INPUT);
                if (measuring) {
                    var samples = new ArrayList<Sample>();
                    while (SAMPLES.peek() != null && SAMPLES.peek().ns() <= now) {
                        var sample = SAMPLES.remove();
                        if (sample.ns() > prior) samples.add(sample);
                    }
                    current.put("samples", samples);
                }
                Files.writeString(DIR.resolve("frames.jsonl"), JSON.toJson(current) + System.lineSeparator(),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            String next = Files.isRegularFile(COMMAND) ? Files.readString(COMMAND).trim() : "off";
            if (!next.equals("off") && renderThread == null) {
                startSampler(Minecraft.getInstance().getWindow().getWindow());
            }
            if (next.equals("off") || next.equals("reset")) sites = null;
            measuring = next.startsWith("film.") || next.startsWith("time.");
            pictures = next.startsWith("film.");
            endpoint = pictures && !next.equals(tag) && (next.endsWith(".start") || next.endsWith(".end"));
            tag = next;
            if (!measuring) SAMPLES.clear();
            INPUT.clear();
            eyeNs = 0;
            prior = now;
            current = null;
            if (!tag.equals("off")) hidden = ViewState.hiddenLayerCalls.get();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
