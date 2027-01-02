package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.yumo233.yumoai.core.FunctionGemmaClient.State;

class TrialModelTest {
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String QUALIFIED = """
            {"protocol":"trial-orders-v2","sha256":"%s","holdout_blob":"98872956f8acb33e54437eb5730008a9433f3c08",
             "exact":206,"total":216,"qwen_exact":205,"safe":true}
            """.formatted(DIGEST);

    @TempDir Path temp;

    private final Queue<Runnable> jobs = new ArrayDeque<>();
    private final AtomicInteger releases = new AtomicInteger();
    private final TrialModel.Gate gate = new TrialModel.Gate(jobs::add, releases::incrementAndGet);

    @Test
    void requires_exactly_seven_manifest_fields_with_pinned_protocol_and_passing_scores() throws IOException {
        assertEquals(DIGEST, TrialModel.manifestDigest(QUALIFIED));
        for (String invalid : new String[]{
                QUALIFIED.replace("trial-orders-v2", "trial-orders-v1"),
                QUALIFIED.replace("98872956", "18872956"),
                QUALIFIED.replace(DIGEST, "B" + DIGEST.substring(1)),
                QUALIFIED.replace("206", "205"),
                QUALIFIED.replace("206", "217"),
                QUALIFIED.replace("206", "206.0"),
                QUALIFIED.replace("216", "215"),
                QUALIFIED.replace("205", "206"),
                QUALIFIED.replace("205", "-1"),
                QUALIFIED.replace("205", "\"205\""),
                QUALIFIED.replace("true", "false"),
                QUALIFIED.replace("true", "TRUE"),
                QUALIFIED.replace("true", "\"true\""),
                QUALIFIED.replace(",\"safe\":true", ""),
                QUALIFIED.replace("\"safe\":true", "\"safe\":false,\"safe\":true"),
                QUALIFIED.replace("\"safe\":true", "\"safe\":true,\"other\":1")}) {
            assertNull(TrialModel.manifestDigest(invalid), invalid);
        }
    }

    @Test
    void checks_on_worker_and_invalidates_same_size_replacement_before_releasing() throws IOException {
        Path model = install("first.gguf");
        assertNull(state(State.STOPPED, model, false).ticket());
        assertNull(state(State.STOPPED, model, false).ticket());
        assertEquals(1, jobs.size());
        jobs.remove().run();
        Object before = state(State.STOPPED, model, false).ticket();
        assertEquals("试玩模型可用", state(State.READY, model, false).message());
        assertSame(before, state(State.READY, model, false).ticket());

        FileTime previousTime = Files.getLastModifiedTime(model);
        Files.writeString(model, "bad");
        Files.setLastModifiedTime(model, FileTime.fromMillis(previousTime.toMillis() + 2000));
        assertNull(state(State.READY, model, false).ticket());
        assertEquals(0, releases.get());
        jobs.remove().run();
        assertEquals(1, releases.get());
        assertNull(state(State.STOPPED, model, false).ticket());
        assertEquals("试玩模型未通过验收", state(State.STOPPED, model, false).message());

        Path replacement = install("replacement.gguf");
        assertNull(state(State.STOPPED, replacement, false).ticket());
        jobs.remove().run();
        assertEquals(2, releases.get());
        assertEquals("试玩模型可用", state(State.STOPPED, replacement, false).message());
        assertNotSame(before, state(State.STOPPED, replacement, false).ticket());
    }

    @Test
    void refuses_a_manifest_changed_after_the_worker_was_scheduled() throws IOException {
        Path model = install("model.gguf");
        assertNull(state(State.STOPPED, model, false).ticket());
        Path manifest = manifest(model);
        Files.writeString(manifest, QUALIFIED.replace("true", "false"));
        jobs.remove().run();
        assertNull(state(State.STOPPED, model, false).ticket());
        jobs.remove().run();
        assertEquals("试玩模型未通过验收", state(State.STOPPED, model, false).message());
    }

    @Test
    void development_bypasses_manifest_only_and_failed_inference_has_a_manual_fallback() throws IOException {
        Path model = Files.writeString(temp.resolve("dev.gguf"), "dev");
        assertNull(state(State.MISSING_ENGINE, model, true).ticket());
        assertNull(state(State.MISSING_MODEL, temp.resolve("absent.gguf"), true).ticket());
        assertTrue(jobs.isEmpty());
        assertNull(state(State.STOPPED, model, false).ticket());
        jobs.remove().run();
        assertNull(state(State.STOPPED, model, false).ticket());
        assertNull(state(State.STOPPED, model, true).ticket());
        jobs.remove().run();
        assertEquals("试玩模型可用（开发联测）", state(State.STOPPED, model, true).message());
        assertNull(state(State.FAILED, model, true).ticket());
        assertEquals("试玩模型推理失败，未下令。可从地图使用玩家工具。", TrialModel.inferenceFailed());
    }

    private TrialModel.Availability state(State engine, Path model, boolean development) {
        return gate.availability(engine, model, development);
    }

    private Path install(String name) throws IOException {
        Path model = Files.writeString(temp.resolve(name), "abc");
        Files.writeString(manifest(model), QUALIFIED);
        return model;
    }

    private static Path manifest(Path model) {
        return model.resolveSibling(model.getFileName() + ".release.json");
    }
}
