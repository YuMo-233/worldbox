#version 150

// 地形和水面共用当前世界的天空光。注记保持原色，精灵、领土和 UI 在别的通道绘制。
// 只有盘外海面在极远处按距离做抖动淡出，让海慢慢化进天空，不留一条硬边。
in vec4 vColor;
in vec3 vWorld;
in float vOcean;
flat in float vHandoff;
flat in float vAnnotation;
uniform sampler2D Sampler2;  // 原版 LightTexture，横轴方块光，纵轴天空光
uniform sampler2D SceneDepth;
uniform int DirectDepth; // 0 画布，1 直画并读主深度副本，2 直画且无近景交接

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
    if (vAnnotation > 0.5) {
        fragColor = vec4(vColor.rgb, 1.0);
        return;
    }
    bool handoff = vHandoff > 0.5;
    // 洞内仰视不能把地表背面当作洞顶。直画只读独立深度副本，永远不采样当前写入的附件。
    if (handoff && (!gl_FrontFacing || (DirectDepth == 1
            && texelFetch(SceneDepth, ivec2(gl_FragCoord.xy), 0).r < 1.0))) {
        discard;
    }
    // 画布 alpha 只存两位信息。交接减 1/4，水面减 1/8，空像素仍为 0。
    // 光照会改变颜色方向，不能再拿受光后的 RGB 判断是否应当跳过陆地上的叠层。
    bool ocean = vOcean > 0.5;
    bool water = ocean || vColor.a < 0.98;
    float coverage = DirectDepth == 0 ? 1.0 - (handoff ? 0.25 : 0.0) - (water ? 0.125 : 0.0) : 1.0;
    vec3 skyLight = texelFetch(Sampler2, ivec2(0, 15), 0).rgb;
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
    // 水面特效关闭时也必须经过同一张光照贴图。
    // Item 384 Phase C：早退条件要带上 WaterParticles，否则关着浪缘水花也会掉进慢路径。
    if (WaterDepth < 0.5 && WaterRipple < 0.5 && WaterFoam < 0.5 && WaterParticles < 0.5) {
        fragColor = vec4(vColor.rgb * skyLight, coverage);
        return;
    }
    // 水面顶点 alpha 编码（Item 384 Phase A）：144 + 档位*32 + 岸线 16；陆地 alpha = 255。
    // 先按未经照明的材质数据计算水面效果，最后只乘一次光照。
    float alphaByte = floor(vColor.a * 255.0 + 0.5);
    bool lakeWater = !ocean && water;
    vec3 color = vColor.rgb;
    if (water) {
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
    fragColor = vec4(color * skyLight, coverage);
}
