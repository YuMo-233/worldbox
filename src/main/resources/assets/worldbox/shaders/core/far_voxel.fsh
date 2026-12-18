#version 150

// 远景体素的片元：顶点色原样输出（不接光照、不接雾——雾会把颜色往雾色混，量化就认错基色）。
// 只有盘外海面在极远处按距离做抖动淡出，让海慢慢化进天空，不留一条硬边。
in vec4 vColor;
in vec3 vWorld;
in float vOcean;

// Item 428：光影下海面只当远景 LOD —— 区块渲染距离以内整块挖掉（真水方块在那儿），
// 往外按屏幕抖动淡入；OceanInnerEnd <= 0 表示不挖（非光影的老行为，逐像素不变）。
uniform float OceanInnerStart;
uniform float OceanInnerEnd;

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
uniform float WaterParticles;   // Item 384 Phase C：浪缘水花（默认 0）

out vec4 fragColor;

// 屏幕像素上的固定伪随机，不随时间跳
float dither(vec2 p) {
    return fract(sin(dot(floor(p), vec2(12.9898, 78.233))) * 43758.5453);
}

// Item 384 Phase C：世界格点用的 hash（Hoskins 变体，只用 fract + 乘加，不调 sin）。
vec3 cellHash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xxy + p3.yzz) * p3.zyx);
}

void main() {
    bool ocean = vOcean > 0.5;
    if (ocean) {
        float d = length(vWorld.xz - CameraXZ);
        float t = (d - OceanFadeStart) / max(OceanFadeEnd - OceanFadeStart, 1.0);
        if (t > dither(gl_FragCoord.xy)) {
            discard;
        }
        if (OceanInnerEnd > 0.0) {
            float k = (d - OceanInnerStart) / max(OceanInnerEnd - OceanInnerStart, 1.0);
            if (k < dither(gl_FragCoord.xy + 17.0)) {
                discard;
            }
        }
    }
    // Item 384 Phase A：效果全关时直接原样输出（与旧着色器同成本、逐像素一致）。
    // Item 384 Phase C：早退条件要带上 WaterParticles，否则关着浪缘水花也会掉进慢路径。
    if (WaterDepth < 0.5 && WaterRipple < 0.5 && WaterFoam < 0.5 && WaterParticles < 0.5) {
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
            float shade = tier < 0.5 ? 1.0 : (tier < 1.5 ? 0.90 : 0.78);
            color *= shade;
        }
        vec3 V = normalize(CameraPos - vWorld);
        if (WaterRipple > 0.5) {
            // 两层滚动波纹（波长 24 / 9 格，振幅比 1 : 0.55，速度 0.6 / 1.1 格每秒）
            vec2 p = vWorld.xz;
            float ph1 = p.x * 0.2618 + p.y * 0.19 + Time * 0.6 * 0.2618;
            float ph2 = (p.x + p.y) * 0.55 - Time * 1.1 * 0.55;
            float s1 = cos(ph1);
            float s2 = cos(ph2);
            vec3 N = normalize(vec3(0.085 * s1 + 0.047 * s2, 1.0, 0.045 * s1 - 0.062 * s2));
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
        }
        if (WaterFoam > 0.5 && shore > 0.5) {
            float band = fract(dot(vWorld.xz, vec2(0.45, 0.45)) + Time * 0.35);
            float edge = smoothstep(0.52, 0.58, band) * (1.0 - smoothstep(0.78, 0.84, band));
            color = mix(color, vec3(0.86, 0.93, 1.0), edge * 0.65);
        }
        if (WaterParticles > 0.5) {
            // Item 384 Phase C：浪缘水花。只在贴岸的一圈水面上（湖 = 岸线那格，盘外海环 = 最浅档），
            // 世界锚定、随浪向漂、短寿命循环。一格 8 世界格、一格最多一粒（半径 ~0.9 格）。
            float zone = lakeWater ? shore : (tier < 0.5 ? 1.0 : 0.0);
            if (zone > 0.5) {
                vec2 sp2 = vWorld.xz / 8.0 + vec2(Time * 0.11, -Time * 0.07);
                vec2 sc = floor(sp2);
                vec2 sf = sp2 - sc;
                vec3 hh = cellHash(sc);
                float life = fract(Time * 0.7 + hh.x * 5.0 + hh.y * 3.0);
                float alive = step(0.72, life);
                float d = length(sf - (0.25 + 0.5 * hh.yz)) * 8.0;
                float speck = alive * (1.0 - smoothstep(0.45, 0.95, d));
                color = mix(color, vec3(0.92, 0.97, 1.0), speck * 0.80);
            }
        }
    }
    fragColor = vec4(color, 1.0);
}
