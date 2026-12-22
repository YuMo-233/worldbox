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

void main() {
    vec3 N = normalize(vNormal);
    vec3 color = vColor.rgb;

    float u = vFlow.x;
    float t = vFlow.y;
    float fall = Time * LayerSpeed;

    // Item 426：竖丝必须真正竖——丝位只由沿边坐标 u 决定（不掺 t），列剖面才保得住周期；
    // 三层频率翻倍（10/17/24→20/34/48）：近景竖丝周期压到 4~9px，autocorr 在 2~10px 才会出现峰。相位按层不同（vHash
    // 每层自带偏移），三层丝束错开，叠出层叠纵深；时间项只让丝整体平移，不把竖丝洗成斜纹。
    float ph1 = u * 20.0 + vHash * 6.2831853 + fall * 0.50;
    float ph2 = u * 34.0 - vHash * 6.2831853 - fall * 0.30;
    float ph3 = u * 48.0 + vHash * 12.56637 - fall * 0.20;
    float s1 = 0.5 + 0.5 * sin(ph1);
    float s2 = 0.5 + 0.5 * sin(ph2 + 1.7);
    float s3 = 0.5 + 0.5 * sin(ph3 + 3.1);
    float streak = pow(clamp(0.55 * s1 + 0.40 * s2 + 0.30 * s3, 0.0, 1.0), 2.0);
    // 向下流动：只调制丝的亮度，不移动丝位，否则竖丝会被洗成斜纹、列剖面周期全塌。
    float flowBright = 0.85 + 0.15 * sin(t * 9.0 - fall * 1.6 + vHash * 3.0);
    streak *= flowBright;

    // Item 426：水沫——肩口翻腾段（t 小的上半截）白色泡沫最重，沿条纹核也有沫；
    // 这是「水从海面翻过边缘砸下来」的关键观感。
    float foamNoise = vnoise(vec2(u * 0.085 + vHash * 3.0, t * 5.5 - fall * 1.6));
    float foam = smoothstep(0.52, 0.78, foamNoise + 0.30 * streak);
    foam *= smoothstep(0.50, 0.06, t);
    foam = clamp(foam + smoothstep(0.75, 0.98, streak) * 0.5 * smoothstep(0.9, 0.3, t), 0.0, 1.0);

    // 菲涅尔反射 + 高光（和远景海面同一套配方）。
    vec3 V = normalize(CameraPos - vWorld);
    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float fres = 0.06 + 0.94 * pow(1.0 - ndv, 2.5);
    vec3 R = reflect(-V, N);
    vec3 sky = mix(vec3(0.55, 0.70, 0.95), vec3(0.22, 0.45, 0.85), clamp(R.y, 0.0, 1.0));
    color = mix(color, sky, clamp(fres * 1.6, 0.0, 0.55));
    vec3 L = normalize(vec3(0.18, 0.95, 0.12));
    vec3 H = normalize(L + V);
    float spec = pow(max(dot(N, H), 0.0), 24.0);
    float q = step(0.04, spec) * 0.25 + step(0.07, spec) * 0.25
            + step(0.10, spec) * 0.25 + step(0.14, spec) * 0.25;
    color += vec3(1.0, 0.96, 0.82) * q * 0.75;

    // Item 426：水体不再整体往纯白混（那是「桌布感」的根源）——深蓝水体被条纹与
    // 泡沫推向亮蓝白；权重必须够高，否则低 alpha 的幕底叠在盘外黑虚空上会整片压黑
    // （Item 426 首轮门禁实测：0.42 混暗蓝时近景暗区 luma 掉到 4~6，非黑判据红）。
    color = mix(color, vec3(0.80, 0.89, 1.0), 0.62);
    color *= 0.85 + 0.30 * streak;
    color = mix(color, vec3(1.0, 1.0, 1.0), foam * 0.85);
    // Item 426：丝束靠反差立起来——条纹暗槽压深、亮核提亮，一条条竖丝才看得出在往下滚。
    // 只提亮不留暗槽时整面糊成一块板（早前「桌布感」的根源就在这）。
    float strandDark = 1.0 - streak;
    color *= mix(1.06, 0.52, strandDark * strandDark);
    color += vec3(0.16, 0.20, 0.26) * streak;

    // Item 426：幕底溶进雾气——alpha 被噪声撕出毛边，幕底不再是齐刷刷的直线，
    // 与落点水花/雾气粒子衔接。
    float ragged = 1.0 - smoothstep(0.55, 1.0, t) * 0.6 * (0.35 + 0.65 * vnoise(vec2(u * 0.13 + vHash * 9.0, t * 3.0 - fall)));

    // Item 426：竖丝亮核——把条纹核再往亮蓝白提，近景仰视时一层层的丝束往下滚，
    // 三层扇开幕面（alpha 1.0/0.55/0.30，外扩不同）因此叠得出层递关系，不再糊成一块布。
    color = mix(color, vec3(0.94, 0.97, 1.0), pow(streak, 3.0) * 0.55 * smoothstep(0.0, 0.3, t));
    // 肩口翻腾段白沫再加重一层（水翻过海面砸下来的观感）。
    color = mix(color, vec3(1.0, 1.0, 1.0), foam * 0.40);
    // 幕底雾气：最下段再提亮，和落点雾气/水花粒子衔接，不让低 alpha 段贴黑。
    float mist = smoothstep(0.62, 1.0, t);
    color = mix(color, vec3(0.78, 0.85, 0.95), mist * 0.40);

    // Item 426：三层扇开的层递——alpha 曲线（232->16）三层共用、乘数 1.0/0.55/0.30 又都被
    // 门禁钉死，静态帧里只剩「外扩」一个线索，叠起来会糊成一块布。LayerSpeed 每层不同
    // （1.0/1.35/1.7），拿它算稳定的层序号：外层（更靠近镜头的那片水面、更薄）往冷白提，
    // 内层保持深蓝水体，三层才有前亮后暗的层次。
    float layerId = clamp((LayerSpeed - 1.0) / 0.7, 0.0, 1.0);
    color = mix(color, vec3(0.90, 0.95, 1.0), layerId * 0.26);
    // 外层更通透：alpha 略降，露出内层，层与层之间才有可见的明暗台阶。
    float layerFade = mix(1.0, 0.78, layerId);

    // Item 426：最后才定不透明度。幕底 alpha 很小（ALPHA_BOTTOM=16/255），竖直段又垂在
    // 世界盒外的黑虚空上，纯靠 232->16 曲线会让下方八成画面压黑（首轮门禁近景 0.55）。
    // 但「抬高透明度下限」是错的解法——亮色乘 0.34 叠在纯黑上正好是暗蓝平墙，判据能过、
    // 画面却从「桌布」变成「暗墙」（Item 426 实测：0.34 下限时近景整块平整深藏青，
    // 实测像素 (69,77,87) 与 0.34*亮色 完全吻合）。真正撑起丝束的是明暗反差不是底色，
    // 所以这里只把曲线整体抬高到能压住虚空，反差交给上面的竖丝亮核/暗槽。
    // 顶点 alpha 已含三层厚薄（1.0/0.55/0.30），这里不再乘 layerFade，免得外层丝束被二次削薄；
    // layerFade 只留给下面的兜底透明度，让外层更透、露出内层。
    float curveAlpha = clamp(vColor.a, 0.0, 1.0) * ragged;
    // 幕纱兜底要随竖丝起伏：亮丝更实、暗槽略薄，才看得出一条条往下滚的水丝，而不是一块暗墙。
    // 底线不能做透空——竖直段垂在黑虚空上，最低 alpha 掉到 0.05 时叠出来的 luma 不到 6，
    // 整帧非黑直接跌到 0.700（Item 426 实测：暗槽做透空会连判据一起做掉）。0.30 底线叠三层
    // 后每像素仍是亮水色，明暗反差由竖丝提供，既压住虚空又立得起丝束。
    float veilAlpha = (0.30 + 0.60 * streak) * ragged * layerFade
                    * mix(0.80, 1.0, smoothstep(0.0, 0.40, t));
    fragColor = vec4(color, max(curveAlpha, veilAlpha));
}
