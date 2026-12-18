#version 150

// Item 372 P4 全屏后期：暗角 + 轻微对比度/暖沙色调 + 亮部泛光 + 交战冲击白色暗角。
// 单 pass 完成（泛光在 shader 里做 9 抽亮部提取 + 模糊），不需要额外 target/aux。
uniform sampler2D DiffuseSampler;

uniform vec2 InSize;
uniform vec2 OutSize;
uniform float Shock;
uniform float AtmosHaze;      // Item 384 Phase B：距离雾（默认 0）
uniform float AtmosTimeTint;  // 晨昏色调（默认 0）
uniform float PostTonemap;    // 高光软压缩（默认 0）
uniform float PostDof;        // 移轴景深（默认 0）
uniform float AtmosTime;      // 世界昼夜时间（tick）
uniform float Probe;         // Item 428 探针：>0.5 时整屏染洋红，用来实测后处理有没有画到屏上

in vec2 texCoord;

out vec4 fragColor;

float luma(vec3 c) {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

// Item 384 Phase B 晨昏色调：按世界时间（tick，24000 一循环）做昼 / 暮 / 夜三段循环插值。
// 0.25 = 正午（白）、0.5 = 黄昏（暖橙）、0.75 = 午夜（冷蓝）。其余段线性过渡。
vec3 timeTintVector(float t) {
    float u = fract(t / 24000.0);
    float u2 = fract(u - 0.25);
    vec3 day = vec3(1.0, 1.0, 1.0);
    vec3 dusk = vec3(1.10, 0.95, 0.80);
    vec3 night = vec3(0.74, 0.82, 1.10);
    if (u2 < 0.25) {
        return mix(day, dusk, u2 / 0.25);
    } else if (u2 < 0.5) {
        return mix(dusk, night, (u2 - 0.25) / 0.25);
    }
    return mix(night, day, (u2 - 0.5) / 0.5);
}

// Item 384 Phase B tonemap：只对高光段做软压缩 x/(x+k)，k≈0.6。低 / 中调原样，保住硬边。
vec3 tonemapSoft(vec3 c) {
    float lum = max(c.r, max(c.g, c.b));
    float w = smoothstep(0.6, 1.0, lum);
    vec3 compressed = c / (c + 0.6);
    return mix(c, compressed, w);
}

void main() {
    vec2 uv = texCoord;
    vec3 base = texture(DiffuseSampler, uv).rgb;

    // 移轴景深（DoF）：屏幕中心带清晰、上下边缘 4 抽模糊，半径 ≤ 1.5px。只对 base 做空间模糊
    // （bloom 之前），出焦带糊、中心带锐。仅 PostDof>0（质量档 MID+ 由 ViewFx 把关）。
    if (PostDof > 0.5) {
        vec2 px = 1.5 / InSize;
        vec3 blur = (texture(DiffuseSampler, uv + vec2(px.x, 0.0)).rgb
                   + texture(DiffuseSampler, uv - vec2(px.x, 0.0)).rgb
                   + texture(DiffuseSampler, uv + vec2(0.0, px.y)).rgb
                   + texture(DiffuseSampler, uv - vec2(0.0, px.y)).rgb) * 0.25;
        float vmask = smoothstep(0.30, 0.48, abs(uv.y - 0.5));
        base = mix(base, blur, vmask);
    }

    // 距离雾（近地平化）：bloom 之前，屏幕空间径向把外圈往雾色混。用抖动保像素风（不平滑 alpha）。
    if (AtmosHaze > 0.5) {
        vec2 hd = (uv - 0.5) / 0.5;
        float r = length(hd);
        float t = clamp((r - 0.55) / (1.05 - 0.55), 0.0, 1.0) * 0.35;
        // 抖动哈希不用 sin()：软件渲染下超越函数走 libm 慢路径，全屏 41 万像素实测 +44ms。
        // 换成纯乘加的 Hoskins 哈希（无超越函数），实测分布与 sin 版一致（均值 0.500、环内覆盖率 0.3050 vs 0.3028）。
        vec2 fp = floor(uv * InSize);
        vec3 p3 = fract(vec3(fp.x, fp.y, fp.x + fp.y) * 0.1031);
        p3 += dot(p3, p3.yzx + 33.33);
        float dth = fract((p3.x + p3.y) * p3.z);
        if (dth < t) {
            base = mix(base, vec3(0.62, 0.68, 0.78), 1.0);
        }
    }

    // 泛光：亮部阈值 0.75 提取，9 个方向模糊叠加
    vec3 bloom = vec3(0.0);
    float radius = 7.0;
    for (int i = 0; i < 9; i++) {
        float ang = 0.6981317 * float(i);
        vec2 off = vec2(cos(ang), sin(ang)) * (radius / InSize);
        vec3 s = texture(DiffuseSampler, texCoord + off).rgb;
        float l = clamp((luma(s) - 0.75) / 0.25, 0.0, 1.0);
        bloom += s * l;
    }
    bloom /= 9.0;
    vec3 c = base + bloom * 0.55;

    // 轻微对比度 + 暖沙色调分级
    c = (c - 0.5) * 1.08 + 0.5;
    // 晨昏色调按世界时间三段插值；关时回到旧固定暖调（逐像素不变）
    c *= AtmosTimeTint > 0.5 ? timeTintVector(AtmosTime) : vec3(1.04, 1.0, 0.94);

    // tonemap：量化之后对高光段做软压缩（保留硬边、不做全局 ACES）。sandbox_fx 在 post chain 里
    // 跑在 sandbox_post 量化之后，所以这里就是「量化之后」。
    if (PostTonemap > 0.5) {
        c = tonemapSoft(c);
    }

    // 暗角：四角压到中心约 55%
    vec2 d = (texCoord - 0.5) / 0.5;
    float r = length(d);
    float vig = clamp(1.0 - 0.45 * pow(r, 2.2), 0.0, 1.0);
    c *= mix(0.62, 1.0, vig);

    // 交战冲击：白色暗角（中心严格 0，越往边缘越白，高斯式软过渡，无硬边）
    // 峰值不透明度 0.13：已后期平静帧实算，四角 8x8 提升 +25.7%（门禁 10%~30%），整屏均值 +2.2%；
    // 再高（如 0.22）四角到 +44%，就泛成闪光弹了。
    float vr = clamp(length(d) / 1.41421356, 0.0, 1.0);
    float vfall = exp(-pow((1.0 - vr) / 0.30, 2.0));
    float vmask = smoothstep(0.45, 0.75, vr) * vfall;
    float valpha = 0.13 * clamp(Shock, 0.0, 1.0) * vmask;
    c = mix(c, vec3(1.0), valpha);

    // Probe>1.5：只染左上 1/4 象限（其余保持采样到的原画面，用来验基图不是黑 / 被 Iris 顶掉）；
    // 0.5<Probe<=1.5：整屏洋红（验后处理 pass 有没有真的画到屏上）。
    if (Probe > 1.5) {
        if (uv.x < 0.5 && uv.y > 0.5) {
            c = vec3(1.0, 0.0, 1.0);
        }
    } else if (Probe > 0.5) {
        c = vec3(1.0, 0.0, 1.0);
    }

    fragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
