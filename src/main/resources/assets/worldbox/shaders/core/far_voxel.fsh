#version 150

// 远景体素的片元：顶点色原样输出（不接光照、不接雾——雾会把颜色往雾色混，量化就认错基色）。
// 只有盘外海面在极远处按距离做抖动淡出，让海慢慢化进天空，不留一条硬边。
in vec4 vColor;
in vec3 vWorld;
in float vOcean;

uniform vec2 CameraXZ;
uniform float OceanFadeStart;
uniform float OceanFadeEnd;
uniform float BoardSize;
uniform float SeaLevel;
uniform float Time;
uniform vec3 CameraPos;
uniform float WaterRipple;
uniform float WaterDepth;
uniform float WaterFoam;

out vec4 fragColor;

// 屏幕像素上的固定伪随机，不随时间跳
float dither(vec2 p) {
    return fract(sin(dot(floor(p), vec2(12.9898, 78.233))) * 43758.5453);
}

void main() {
    bool ocean = vOcean > 0.5;
    if (ocean) {
        float d = length(vWorld.xz - CameraXZ);
        float t = (d - OceanFadeStart) / max(OceanFadeEnd - OceanFadeStart, 1.0);
        if (t > dither(gl_FragCoord.xy)) {
            discard;
        }
    }
    // Item 384 Phase A：三个效果全关时直接原样输出（与旧着色器同成本、逐像素一致）。
    if (WaterDepth < 0.5 && WaterRipple < 0.5 && WaterFoam < 0.5) {
        fragColor = vec4(vColor.rgb, 1.0);
        return;
    }
    // 水面顶点 alpha 编码（Item 384 Phase A）：144 + 档位*32 + 岸线 16；陆地 alpha = 255。
    // 默认开关关闭时只走 color = vColor.rgb 原样直出，旧场景逐像素不变。
    float alphaByte = floor(vColor.a * 255.0 + 0.5);
    bool lakeWater = !ocean && alphaByte < 250.0;
    vec3 color = vColor.rgb;
    if (ocean || lakeWater) {
        float tier = 0.0;
        float shore = 0.0;
        if (lakeWater) {
            float rel = alphaByte - 144.0;
            tier = clamp(floor(rel / 32.0), 0.0, 2.0);
            shore = (rel - tier * 32.0) > 8.0 ? 1.0 : 0.0;
        } else {
            // 盘外海环：按离棋盘边的切比雪夫距离分浅/中/深三档，紧贴棋盘边的一圈和盘内浅水同色。
            float dx = max(max(-vWorld.x, vWorld.x - BoardSize), 0.0);
            float dz = max(max(-vWorld.z, vWorld.z - BoardSize), 0.0);
            float d = max(dx, dz);
            tier = d < 24.0 ? 0.0 : (d < 96.0 ? 1.0 : 2.0);
        }
        if (WaterDepth > 0.5) {
            float shade = tier < 0.5 ? 1.0 : (tier < 1.5 ? 0.86 : 0.72);
            color *= shade;
        }
        vec3 V = normalize(CameraPos - vWorld);
        if (WaterRipple > 0.5) {
            // 两层滚动波纹（波长 24 / 9 格，振幅比 1 : 0.55，速度 0.6 / 1.1 格每秒）
            vec2 p = vWorld.xz;
            float ph1 = p.x * 0.2618 + p.z * 0.19 + Time * 0.6 * 0.2618;
            float ph2 = (p.x + p.z) * 0.55 - Time * 1.1 * 0.55;
            float s1 = cos(ph1);
            float s2 = cos(ph2);
            vec3 N = normalize(vec3(0.085 * s1 + 0.047 * s2, 1.0, 0.045 * s1 - 0.062 * s2));
            float ndv = clamp(dot(N, V), 0.0, 1.0);
            float fres = 0.02 + 0.98 * pow(1.0 - ndv, 5.0);
            vec3 R = reflect(-V, N);
            vec3 sky = mix(vec3(0.55, 0.70, 0.95), vec3(0.22, 0.45, 0.85), clamp(R.y, 0.0, 1.0));
            color = mix(color, sky, clamp(fres * 1.8, 0.0, 0.35));
            vec3 L = normalize(vec3(0.18, 0.95, 0.12));
            vec3 H = normalize(L + V);
            float spec = pow(max(dot(N, H), 0.0), 80.0);
            float q = step(0.35, spec) * 0.25 + step(0.60, spec) * 0.25
                    + step(0.80, spec) * 0.25 + step(0.93, spec) * 0.25;
            color += vec3(1.0, 0.96, 0.82) * q * 0.55;
        }
        if (WaterFoam > 0.5 && shore > 0.5) {
            float band = fract(dot(vWorld.xz, vec2(0.45, 0.45)) + Time * 0.35);
            float edge = smoothstep(0.52, 0.58, band) * (1.0 - smoothstep(0.78, 0.84, band));
            color = mix(color, vec3(0.86, 0.93, 1.0), edge * 0.65);
        }
    }
    fragColor = vec4(color, 1.0);
}
