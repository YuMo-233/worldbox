package com.yumo233.worldbox.advisor;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.yumo233.yumoai.core.FunctionGemmaClient;
import com.yumo233.yumoai.core.FunctionGemmaClient.State;

import net.neoforged.fml.loading.FMLLoader;

/** 试玩下令只接受当前本地模型的发布资质。文件摘要和引擎释放都在后台完成。 */
public final class TrialModel {
    private static final String PROTOCOL = "trial-orders-v2";
    private static final String HOLDOUT_BLOB = "98872956f8acb33e54437eb5730008a9433f3c08";
    private static final int TOTAL = 216;
    private static final int MIN_EXACT = 206;
    private static final int MAX_MANIFEST_BYTES = 4096;
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");
    // Gson 的旧版 strict 模式仍接受大写布尔值，先校验安装清单使用的 JSON 语法。
    private static final String SPACE = "[ \t\r\n]*";
    private static final String JSON_STRING = "\"(?:[^\"\\\\\\x00-\\x1f]++|\\\\(?:[\"\\\\/bfnrt]|u[0-9a-fA-F]{4}))*+\"";
    private static final String FIELD = JSON_STRING + SPACE + ":" + SPACE
            + "(?:" + JSON_STRING + "|-?(?:0|[1-9][0-9]*)|true|false)" + SPACE;
    private static final Pattern MANIFEST_JSON = Pattern.compile(
            SPACE + "[{]" + SPACE + FIELD + "(?:," + SPACE + FIELD + "){6}[}]" + SPACE);
    private static final String VALIDATING = "正在校验试玩模型";
    private static final String NOT_QUALIFIED = "试玩模型未通过验收";
    private static final String MODEL_MISSING = "试玩模型未安装";
    private static final String ENGINE_MISSING = "试玩模型引擎未安装";
    private static final String INFERENCE_FAILED = "试玩模型推理失败";

    private static final Gate GATE = new Gate(Executors.newSingleThreadExecutor(task -> {
        Thread worker = new Thread(task, "worldbox-trial-model");
        worker.setDaemon(true);
        return worker;
    }), FunctionGemmaClient::shutdown);

    private TrialModel() {}

    public static String status() {
        return availability().message;
    }

    /** 空串表示可用。 */
    public static String unavailable() {
        Availability current = availability();
        return current.ticket == null ? noOrder(current.message) : "";
    }

    public static boolean enabled() {
        return ticket() != null;
    }

    /** 调用方以对象身份复核异步结果，防止采纳上一版模型的结果。 */
    public static Object ticket() {
        return availability().ticket;
    }

    public static String inferenceFailed() {
        return noOrder(INFERENCE_FAILED);
    }

    private static String noOrder(String message) {
        return message + "，未下令。可从地图使用玩家工具。";
    }

    private static Availability availability() {
        var engine = FunctionGemmaClient.status();
        boolean development = Boolean.getBoolean("worldbox.trialLife.validateModel") && !FMLLoader.isProduction();
        return GATE.availability(engine.state(), engine.model(), development);
    }

    record Availability(String message, Object ticket) {}

    record FileStamp(long size, FileTime modified, FileTime created, Object key) {
        static FileStamp read(Path path) {
            try {
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
                if (attributes.isRegularFile()) {
                    return new FileStamp(attributes.size(), attributes.lastModifiedTime(), attributes.creationTime(),
                            attributes.fileKey());
                }
            } catch (IOException | SecurityException ignored) {
                // 缺失或不可读的文件没有有效版本。
            }
            return null;
        }
    }

    record ModelFiles(Path model, FileStamp modelStamp, FileStamp manifestStamp, boolean development) {
        static ModelFiles read(Path model, boolean development) {
            if (model == null) return null;
            Path path = model.toAbsolutePath().normalize();
            FileStamp modelStamp = FileStamp.read(path);
            if (modelStamp == null || modelStamp.size == 0) return null;
            return new ModelFiles(path, modelStamp, development ? null : FileStamp.read(manifestPath(path)), development);
        }
    }

    private static final class Check {
        final ModelFiles files;
        volatile String problem = VALIDATING;

        Check(ModelFiles files) {
            this.files = files;
        }
    }

    static final class Gate {
        private final Executor worker;
        private final Runnable release;
        private volatile Check current = new Check(null);
        private boolean releasePending; // 仅由顺序执行的校验线程读写。

        Gate(Executor worker, Runnable release) {
            this.worker = worker;
            this.release = release;
        }

        synchronized Availability availability(State engine, Path model, boolean development) {
            ModelFiles files = engine == State.MISSING_ENGINE || engine == State.MISSING_MODEL
                    ? null : ModelFiles.read(model, development);
            Check previous = current;
            if (!Objects.equals(previous.files, files)) {
                Check next = new Check(files);
                current = next;
                boolean releaseOld = previous.files != null || engine == State.READY || engine == State.STARTING
                        || engine == State.FAILED;
                worker.execute(() -> verify(next, releaseOld));
            }
            if (engine == State.MISSING_ENGINE) return new Availability(ENGINE_MISSING, null);
            if (engine == State.MISSING_MODEL || files == null) return new Availability(MODEL_MISSING, null);
            String problem = current.problem;
            if (!problem.isEmpty()) return new Availability(problem, null);
            if (engine == State.STARTING) return new Availability("试玩模型正在启动", null);
            if (engine == State.FAILED) return new Availability(INFERENCE_FAILED, null);
            return new Availability(development ? "试玩模型可用（开发联测）" : "试玩模型可用", current);
        }

        private void verify(Check check, boolean releaseOld) {
            try {
                // 变化后先释放旧模型。排队中的过时校验可以跳过，释放步骤仍须完成。
                if (releaseOld || releasePending) {
                    releasePending = true;
                    release.run();
                    releasePending = false;
                }
                if (check != current || check.files == null) return;
                ModelFiles files = check.files;
                boolean verified = files.equals(ModelFiles.read(files.model, files.development))
                        && (files.development || digestMatches(files))
                        && files.equals(ModelFiles.read(files.model, files.development));
                check.problem = verified ? "" : NOT_QUALIFIED;
            } catch (IOException | RuntimeException | LinkageError ignored) {
                check.problem = NOT_QUALIFIED;
            }
        }
    }

    private static Path manifestPath(Path model) {
        return model.resolveSibling(model.getFileName() + ".release.json");
    }

    private static boolean digestMatches(ModelFiles files) throws IOException {
        if (files.manifestStamp == null || files.manifestStamp.size > MAX_MANIFEST_BYTES) return false;
        String expected;
        try (InputStream manifest = Files.newInputStream(manifestPath(files.model))) {
            byte[] content = manifest.readNBytes(MAX_MANIFEST_BYTES + 1);
            if (content.length > MAX_MANIFEST_BYTES) return false;
            expected = manifestDigest(new String(content, StandardCharsets.UTF_8));
        }
        return expected != null && expected.equals(fileDigest(files.model, files.modelStamp.size));
    }

    static String manifestDigest(String source) throws IOException {
        if (!MANIFEST_JSON.matcher(source).matches()) return null;
        Map<String, String> fields = new HashMap<>();
        try (JsonReader json = new JsonReader(new StringReader(source))) {
            json.beginObject();
            while (json.hasNext()) {
                String name = json.nextName();
                JsonToken expected = switch (name) {
                    case "protocol", "sha256", "holdout_blob" -> JsonToken.STRING;
                    case "exact", "total", "qwen_exact" -> JsonToken.NUMBER;
                    case "safe" -> JsonToken.BOOLEAN;
                    default -> null;
                };
                if (expected == null || expected != json.peek() || fields.containsKey(name)) return null;
                fields.put(name, expected == JsonToken.BOOLEAN ? Boolean.toString(json.nextBoolean()) : json.nextString());
            }
            json.endObject();
            if (json.peek() != JsonToken.END_DOCUMENT || fields.size() != 7) return null;
        }
        try {
            String digest = fields.get("sha256");
            int exact = Integer.parseInt(fields.get("exact"));
            int total = Integer.parseInt(fields.get("total"));
            int qwen = Integer.parseInt(fields.get("qwen_exact"));
            return PROTOCOL.equals(fields.get("protocol")) && HOLDOUT_BLOB.equals(fields.get("holdout_blob"))
                    && SHA256.matcher(digest).matches() && "true".equals(fields.get("safe"))
                    && total == TOTAL && exact >= MIN_EXACT && exact <= total && qwen >= 0 && exact > qwen
                    ? digest : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String fileDigest(Path model, long size) throws IOException {
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        try (InputStream stream = new DigestInputStream(Files.newInputStream(model), sha256)) {
            byte[] buffer = new byte[64 * 1024];
            long remaining = size;
            while (remaining > 0) {
                int count = stream.read(buffer, 0, (int) Math.min(remaining, buffer.length));
                if (count == -1) return null;
                remaining -= count;
            }
            if (stream.read() != -1) return null;
        }
        return HexFormat.of().formatHex(sha256.digest());
    }
}
