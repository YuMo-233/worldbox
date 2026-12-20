package com.yumo233.worldbox.client.pixel;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * ShaderInstance 只给 JSON {@code "uniforms"} 里声明过的名字建 Uniform 对象；
 * GLSL 里写了、JSON 里漏了的 uniform，{@code safeGetUniform} 会静默返回 DUMMY_UNIFORM（不报警告），
 * 值永远是 GL 默认 0。item167 的世界锁死画布就这么静默失效过一整轮云端验收。
 */
class ShaderUniformDeclarationTest {

    private static final Path CORE = Path.of("src/main/resources/assets/worldbox/shaders/core");
    private static final Path PROGRAM = Path.of("src/main/resources/assets/worldbox/shaders/program");

    private static final Pattern GLSL_UNIFORM =
            Pattern.compile("^uniform\\s+\\w+\\s+(\\w+)", Pattern.MULTILINE);
    private static final Pattern JSON_NAME =
            Pattern.compile("\"name\"\\s*:\\s*\"(\\w+)\"");

    /** 顶点格式 / 引擎每帧自动上传的内建，不需要也不该进 JSON。 */
    private static final Set<String> BUILTIN = Set.of(
            "Position", "Color", "UV0", "Normal",
            "ModelViewMat", "ProjMat", "ModelMat", "TextureMat", "IViewRotMat", "ModelOffset",
            "FogStart", "FogEnd", "FogColor", "FogShape",
            "ColorModulator", "LineWidth", "ScreenSize", "GlintAlpha", "GameTime",
            "Light0_Direction", "Light1_Direction");

    /** 后期程序（shaders/program）同一条规则：sandbox_pixel 的 GLSL 用到的 uniform 必须全部在 JSON 里声明。 */
    @Test
    void everyProgramGlslUniformIsDeclaredInJson() throws IOException {
        assertTrue(Files.isDirectory(PROGRAM), "找不到后期程序目录：" + PROGRAM.toAbsolutePath());
        List<String> problems = new ArrayList<>();
        try (Stream<Path> files = Files.list(PROGRAM)) {
            for (Path json : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                String base = json.getFileName().toString().replace(".json", "");
                Set<String> declared = new LinkedHashSet<>();
                Matcher m = JSON_NAME.matcher(Files.readString(json, StandardCharsets.UTF_8));
                while (m.find()) {
                    declared.add(m.group(1));
                }
                for (String ext : new String[] {".vsh", ".fsh"}) {
                    Path glsl = PROGRAM.resolve(base + ext);
                    if (!Files.isRegularFile(glsl)) {
                        continue;
                    }
                    Matcher g = GLSL_UNIFORM.matcher(Files.readString(glsl, StandardCharsets.UTF_8));
                    while (g.find()) {
                        String name = g.group(1);
                        if (!BUILTIN.contains(name) && !declared.contains(name)) {
                            problems.add(glsl.getFileName() + " 的 " + name
                                    + " 没在 " + json.getFileName() + " 里声明（会静默拿 GL 默认值 0）");
                        }
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    @Test
    void everyGlslUniformIsDeclaredInJson() throws IOException {
        assertTrue(Files.isDirectory(CORE), "找不到着色器目录：" + CORE.toAbsolutePath());
        List<String> problems = new ArrayList<>();
        try (Stream<Path> files = Files.list(CORE)) {
            for (Path json : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                String base = json.getFileName().toString().replace(".json", "");
                Set<String> declared = new LinkedHashSet<>();
                Matcher m = JSON_NAME.matcher(Files.readString(json, StandardCharsets.UTF_8));
                while (m.find()) {
                    declared.add(m.group(1));
                }
                for (String ext : new String[] {".vsh", ".fsh"}) {
                    Path glsl = CORE.resolve(base + ext);
                    if (!Files.isRegularFile(glsl)) {
                        continue;
                    }
                    Matcher g = GLSL_UNIFORM.matcher(Files.readString(glsl, StandardCharsets.UTF_8));
                    while (g.find()) {
                        String name = g.group(1);
                        if (!BUILTIN.contains(name) && !declared.contains(name)) {
                            problems.add(glsl.getFileName() + " 的 " + name
                                    + " 没在 " + json.getFileName() + " 里声明（会静默拿 GL 默认值 0）");
                        }
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }
}
