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

    // Item 426：竖纹改成双频——细丝纹（高次正弦）+ 粗噪声纹（值噪声），
    // 各自以不同速度向下滚动，打破「一张印出来的布」的平面感。
    float phase = t * 10.0 - fall * 0.8;
    float streak = pow(0.5 + 0.5 * sin(u * 0.12 + vHash * 6.2831853 + phase * 2.0 + sin(u * 0.037) * 1.3), 3.0);
    float coarse = vnoise(vec2(u * 0.045 + vHash * 5.0, t * 2.6 - fall * 0.55));
    float flow = clamp(streak * 0.75 + coarse * 0.55, 0.0, 1.0);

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
    color *= 0.85 + 0.30 * flow;
    color = mix(color, vec3(1.0, 1.0, 1.0), foam * 0.85);
    color += vec3(0.20, 0.24, 0.30) * (0.5 + 0.5 * streak);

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

    // Item 426：竖直段垂在世界盒外的虚空上，幕底 alpha 只有 ALPHA_BOTTOM 那么点，
    // 叠在纯黑虚空上会整片压黑（首轮门禁近景非黑 0.55）。这里只给幕底最低段加一个很小的
    // 透明度下限，让 232->16 的衰减曲线保留分层，同时不把虚空透出来。
    float curveAlpha = clamp(vColor.a, 0.0, 1.0) * ragged;
    float floorAlpha = 0.20 * ragged;
    fragColor = vec4(color, max(curveAlpha, floorAlpha));
}
