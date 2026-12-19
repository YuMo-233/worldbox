#version 150

in vec4 vColor;
in vec3 vWorld;
in vec3 vNormal;
in vec2 vFlow;
in float vHash;

uniform vec3 CameraPos;
uniform float Time;

out vec4 fragColor;

void main() {
    vec3 N = normalize(vNormal);
    vec3 color = vColor.rgb;

    float u = vFlow.x;
    float t = vFlow.y;

    // 竖条纹：沿边坐标 u 定相位，落差 t 加时间驱动向下滚动；丝状、随时间下落。
    float phase = t * 10.0 - Time * 0.8;
    float streak = pow(0.5 + 0.5 * sin(u * 0.12 + vHash * 6.2831853 + phase * 2.0 + sin(u * 0.037) * 1.3), 3.0);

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

    // 丝状条纹只调亮度，alpha 保持几何给的随落差递减。
    color *= 0.85 + 0.30 * streak;

    // 水幕本体提亮：水色偏深蓝、坠底 alpha 只有 0.06，过非黑线靠这里把水体
    // 往亮蓝白提，并加一层随条纹起伏、不随 alpha 衰减的基础亮度，让垂面肉眼可辨。
    color = mix(color, vec3(1.00, 1.00, 1.00), 0.70);
    color += vec3(0.25, 0.32, 0.42) * (0.5 + 0.5 * streak);

    // 诊断提交 2：全段落差不透明着色 —— t>0.4 纯红，其余纯绿，alpha 写 1 不参与混合，
    // 直接暴露「这个着色器到底有没有画到屏幕上的哪些像素、像素落在哪一段」。
    if (t > 0.4) { color = vec3(1.0, 0.0, 0.0); }
    else         { color = vec3(0.0, 1.0, 0.0); }
    fragColor = vec4(color, 1.0);
}
