#version 150

in vec4 vColor;
in vec3 vWorld;
in vec3 vNormal;
in vec2 vFlow;
in float vHash;

uniform vec3 CameraPos;
uniform float Time;
uniform float LayerSpeed;

out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float hash11(float n) {
    n = fract(n * 0.1031);
    n *= n + 33.33;
    n *= n + n;
    return fract(n);
}

float noise1(float x) {
    float i = floor(x);
    float f = fract(x);
    f = f * f * (3.0 - 2.0 * f);
    return mix(hash11(i), hash11(i + 1.0), f);
}

void main() {
    vec3 N = normalize(vNormal);
    vec3 color = vColor.rgb;

    float u = vFlow.x;
    float t = vFlow.y;
    float fall = Time * LayerSpeed;
    // 稳定的层序号（LayerSpeed 三层各 1.0/1.35/1.7），取代原先逐列随机的 vHash 相位，
    // 消除每 16 格一列之间的相位跳变缝。
    float layerId = clamp((LayerSpeed - 1.0) / 0.7, 0.0, 1.0);

    // Item 426 返工（2026-12-22 打回「全是摩尔纹，读不出瀑布」）根因：旧竖丝是 20/34/48 rad/block
    // 三根正弦，近景周期 4~9px、英雄机位只剩 1~3px，屏幕采样率不够 → 超高频混叠，整片像织纹地毯。
    // 改法不是把频率再翻倍，而是给竖丝设「像素足迹上限」：沿 u 的 1D value-noise 多倍频
    // （波长 2.6 / 1.3 / 0.65 格），每档按 fwidth(u) 换算屏幕跨度，落到 4~10px 以下就平滑淡出
    //（带限抗混叠），任何机位都不再出现 1~3px 的抖动条纹。
    float pxPerBlock = 1.0 / max(fwidth(u), 1e-4);
    float wWide = smoothstep(3.0, 8.0, 2.60 * pxPerBlock);
    float wMid  = smoothstep(3.0, 8.0, 1.30 * pxPerBlock);
    float wFine = smoothstep(3.0, 8.0, 0.65 * pxPerBlock);
    float nWide = noise1((u + layerId * 7.3) / 2.60 + fall * 0.05);
    float nMid  = noise1((u - layerId * 3.7) / 1.30 - fall * 0.08);
    float nFine = noise1((u + layerId * 1.9) / 0.65 + fall * 0.10);
    float bandSum = 0.34 * wWide + 0.33 * wMid + 0.33 * wFine;
    float bandVal = (0.34 * wWide * nWide + 0.33 * wMid * nMid + 0.33 * wFine * nFine)
                    / max(bandSum, 1e-3);
    // 所有档都被像素足迹滤掉时（极远全景）退化成平滑水面，而不是发黑或无纹理。
    float strand = mix(0.5, bandVal, clamp(bandSum / 0.34, 0.0, 1.0));
    float streak = smoothstep(0.22, 0.78, strand);

    // 向下流动感：只调制丝的亮度、不移动丝位（丝位掺 t 会把竖丝洗成斜纹、列剖面全塌）。
    float flowBright = 0.82 + 0.18 * sin(t * 6.5 - fall * 1.5 + layerId * 2.0);
    // 沿丝滑动的水团明暗（u 向 2.2 格、t 向 0.2 落差），给丝束分节、避免整齐立柱。
    float churn = vnoise(vec2((u + layerId * 11.0) * 0.45, t * 5.0 - fall * 1.25));
    streak = clamp(streak * flowBright * (0.74 + 0.26 * churn), 0.0, 1.0);
    // 沿丝分节（t 向约 4 格一段的水团，随下落滑动）：竖丝被切成一段段往下滚，方向感更强；
    // 同样按 fwidth(t) 的像素足迹淡出，极远机位不产生高频拍纹。
    float pxPerBlockV = 1.0 / max(fwidth(t), 1e-4);
    float segW = smoothstep(3.0, 8.0, 2.80 * pxPerBlockV);
    float seg = vnoise(vec2((u + layerId * 5.0) * 0.45, t * 16.0 - fall * 2.2));
    streak = clamp(streak * mix(1.0, 0.82 + 0.36 * seg, segW), 0.0, 1.0);

    // 水沫——肩口翻腾段（t 小的上半截）白色泡沫最重；这是「水翻过海面砸下来」的关键观感。
    float foamNoise = vnoise(vec2(u * 0.085 + layerId * 4.0, t * 5.5 - fall * 1.6));
    float foam = smoothstep(0.52, 0.78, foamNoise + 0.30 * streak);
    foam *= smoothstep(0.50, 0.06, t);
    foam = clamp(foam + smoothstep(0.75, 0.98, streak) * 0.5 * smoothstep(0.9, 0.3, t), 0.0, 1.0);

    // 菲涅尔反射 + 高光（和远景海面同一套配方）；高光用平滑过渡，避免硬边 quantize 出高频边。
    vec3 V = normalize(CameraPos - vWorld);
    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float fres = 0.06 + 0.94 * pow(1.0 - ndv, 2.5);
    vec3 R = reflect(-V, N);
    vec3 sky = mix(vec3(0.55, 0.70, 0.95), vec3(0.22, 0.45, 0.85), clamp(R.y, 0.0, 1.0));
    color = mix(color, sky, clamp(fres * 1.6, 0.0, 0.55));
    vec3 L = normalize(vec3(0.18, 0.95, 0.12));
    vec3 H = normalize(L + V);
    float spec = pow(max(dot(N, H), 0.0), 24.0);
    color += vec3(1.0, 0.96, 0.82) * smoothstep(0.04, 0.20, spec) * 0.45;

    // Item 426 返工：水体改双色渐变（暗槽深水蓝 → 水体蓝 → 亮丝浅蓝白）。旧版「整体往白混 0.62
    // 再把暗槽压到 0.52」会把宽丝压成灰蓝条纹板；这里色调由 streak 在蓝白之间连续过渡，
    // 暗槽仍是亮到压得住盘外虚空的蓝水色（luma 远高于非黑线 6）。
    vec3 deepWater = vec3(0.12, 0.30, 0.56);
    vec3 bodyBlue  = vec3(0.36, 0.62, 0.90);
    vec3 crestWhite = vec3(0.86, 0.95, 1.00);
    vec3 water = mix(deepWater, bodyBlue, smoothstep(0.0, 0.55, streak));
    water = mix(water, crestWhite, 0.80 * smoothstep(0.55, 1.0, streak));
    color = mix(color, water, 0.78);
    color = mix(color, vec3(1.0, 1.0, 1.0), foam * 0.85);

    // 幕底溶进雾气——alpha 被噪声撕出毛边，幕底不再是齐刷刷直线。
    float ragged = 1.0 - smoothstep(0.55, 1.0, t) * 0.6 * (0.35 + 0.65 * vnoise(vec2(u * 0.13 + layerId * 9.0, t * 3.0 - fall)));

    // 竖丝亮核：只把最亮的丝束往亮蓝白提，近景仰视时一层层丝束往下滚。
    color = mix(color, vec3(0.95, 0.98, 1.0), pow(streak, 3.0) * 0.45 * smoothstep(0.0, 0.3, t));
    color = mix(color, vec3(1.0, 1.0, 1.0), foam * 0.35);
    // 幕底雾气：最下段再提亮，和落点雾气/水花粒子衔接。
    float mist = smoothstep(0.62, 1.0, t);
    color = mix(color, vec3(0.78, 0.85, 0.95), mist * 0.40);

    // 三层扇开的层递：外层（更靠近镜头、更薄）往冷白提，内层保持深蓝水体。
    color = mix(color, vec3(0.90, 0.95, 1.0), layerId * 0.26);
    float layerFade = mix(1.0, 0.78, layerId);

    // Item 426：最后才定不透明度。幕底 alpha 很小（ALPHA_BOTTOM=16/255），垂在世界盒外黑虚空上，
    // 纯靠 232->16 曲线会把下方画面压黑；所以保留 0.30 的幕纱兜底并让亮丝更实、暗槽略薄，
    // alpha 常量与 425 曲线均未动（门禁源码守卫钉死）。
    float curveAlpha = clamp(vColor.a, 0.0, 1.0) * ragged;
    float veilAlpha = (0.30 + 0.60 * streak) * ragged * layerFade
                    * mix(0.80, 1.0, smoothstep(0.0, 0.40, t));
    fragColor = vec4(color, max(curveAlpha, veilAlpha));
}
