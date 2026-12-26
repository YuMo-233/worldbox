#version 150

// 远景体素的片元：顶点色原样输出（不接光照、不接雾——雾会把颜色往雾色混，量化就认错基色）。
// 只有盘外海面在极远处按距离做抖动淡出，让海慢慢化进天空，不留一条硬边。
// Item 522：LOD 海面 / 湖面走一套「永远在线」的水材质（程序法线 + Blinn-Phong 高光 + 天光反射 + 城市倒影 RT），
//   不再依赖 ViewFx 的水波纹开关；水面要亮、随视角/相机移动能看出流动感。基色仍用顶点色（固定色，不抄原版 biomeColors）。
in vec4 vColor;
in vec3 vWorld;
in float vOcean;

// Item 428/705：海面（及近景段的盘内湖）只当远景 LOD —— 区块渲染距离以内整块挖掉
// （真水方块在那儿），往外按屏幕抖动淡入；OceanInnerEnd <= 0 表示不挖（俯瞰/沙盘档，逐像素不变）。
// 触发条件由 FarTerrainClient.applyFarUniforms 决定：光影开启，或近景真方块可见。
uniform float OceanInnerStart;
uniform float OceanInnerEnd;
// Item 705：盘内湖 LOD 水格的挖除带（相机水平距离，格）。<= 0 表示不挖，逐像素与旧着色器一致。
uniform float LakeCarveStart;
uniform float LakeCarveEnd;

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
uniform float LodWater;         // Item 522：LOD 水材质总开关（默认开）
uniform float ReflectionStrength; // Item 522：城市倒影强度（0~1）
uniform vec2 ScreenSize;        // Item 522：主帧缓冲物理像素尺寸（倒影 UV 归一化用）
uniform sampler2D ReflectionTex; // Item 522：城市倒影 RT（镜像地形渲出来的）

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

// Item 522：程序噪声（Hoskins hash，无 sin）。世界坐标锚定 → 流动感随相机移动不变。
float hash21(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm(vec2 p) {
    float v = 0.0;
    float amp = 0.5;
    for (int i = 0; i < 3; i++) {
        v += amp * vnoise(p);
        p = p * 2.03 + vec2(17.3, 9.1);
        amp *= 0.5;
    }
    return v;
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
    // 水面顶点 alpha 编码（Item 384 Phase A）：144 + 档位*32 + 岸线 16；陆地 alpha = 255。
    // 默认开关关闭时只走 color = vColor.rgb 原样直出，旧场景逐像素不变。
    float alphaByte = floor(vColor.a * 255.0 + 0.5);
    bool lakeWater = !ocean && alphaByte < 250.0;
    // Item 705：盘内湖在近景段是原版水方块，渲染距离之内整块挖掉（和盘外海环同一套抖动，
    // 但用独立的 LakeCarveStart/End），往外才露出 LOD 自绘水，避免和原版水 z-fight。
    // 这段必须排在下面的效果早退之前：水效果全关时近景湖更不能自绘，不然就是 z-fight。
    // LakeCarveEnd <= 0（俯瞰/沙盘档不挖）时这段是空操作，老行为不变。
    if (lakeWater && LakeCarveEnd > 0.0) {
        float dl = length(vWorld.xz - CameraXZ);
        float kl = (dl - LakeCarveStart) / max(LakeCarveEnd - LakeCarveStart, 1.0);
        if (kl < dither(gl_FragCoord.xy + 17.0)) {
            discard;
        }
    }
    // Item 384 Phase C：效果全关时直接原样输出（与旧着色器同成本、逐像素一致）。
    // Item 384 Phase C：早退条件要带上 WaterParticles，否则关着浪缘水花也会掉进慢路径。
    // Item 522：LodWater 开了就不早退（要走水材质慢路径）。
    // Item 705：水效果只服务远景 LOD 自绘水；近景段盘内湖/盘外海已被上面的挖除段整片丢掉，
    // 露出的原版水方块不经过这条慢路径，效果不会套到近景水面上。
    if (WaterDepth < 0.5 && WaterRipple < 0.5 && WaterFoam < 0.5
            && WaterParticles < 0.5 && LodWater < 0.5) {
        fragColor = vec4(vColor.rgb, 1.0);
        return;
    }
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
        if (LodWater > 0.5) {
            // Item 522：LOD 水材质（永远在线）。低频涌浪 + 两层 FBM 细节 → 有流动感；
            // 简化 Blinn-Phong → 会动的亮高光；菲涅尔天光反射（固定基色，不抄原版）；
            // 屏幕空间采样倒影 RT（法线扭曲）→ 城市倒影。末端做高亮压缩，防地平线掠射爆白。
            vec2 wp = vWorld.xz;
            float t = Time;
            vec2 flowA = vec2(t * 0.05, t * 0.037);
            vec2 flowB = vec2(-t * 0.30, t * 0.42);
            float es = 8.0;
            float sw0 = fbm(wp * 0.021 + flowA);
            float swx = fbm((wp + vec2(es, 0.0)) * 0.021 + flowA);
            float swz = fbm((wp + vec2(0.0, es)) * 0.021 + flowA);
            float e = 0.6;
            float n0 = fbm(wp * 0.11 + flowB);
            float nx = fbm((wp + vec2(e, 0.0)) * 0.11 + flowB);
            float nz = fbm((wp + vec2(0.0, e)) * 0.11 + flowB);
            float m0 = fbm(wp * 0.26 + flowB * 1.3);
            float mx = fbm((wp + vec2(e, 0.0)) * 0.26 + flowB * 1.3);
            float mz = fbm((wp + vec2(0.0, e)) * 0.26 + flowB * 1.3);
            // 低频涌浪权重最大（远处也看得见起伏），中高频细节只在小尺度加碎光。
            float gx = (swx - sw0) / es * 3.4 + (nx - n0) / e * 0.11 * 0.55 + (mx - m0) / e * 0.11 * 0.45;
            float gz = (swz - sw0) / es * 3.4 + (nz - n0) / e * 0.11 * 0.55 + (mz - m0) / e * 0.11 * 0.45;
            vec3 N = normalize(vec3(-gx * 1.7, 1.0, -gz * 1.7));
            float ndv = clamp(dot(N, V), 0.0, 1.0);
            float fres = 0.03 + 0.97 * pow(1.0 - ndv, 4.0);
            vec3 R = reflect(-V, N);
            vec3 sky = mix(vec3(0.50, 0.67, 0.93), vec3(0.16, 0.38, 0.78), clamp(R.y, 0.0, 1.0));
            vec3 L = normalize(vec3(0.18, 0.95, 0.12));
            vec3 H = normalize(L + V);
            float ndh = max(dot(N, H), 0.0);
            float spec = pow(ndh, 140.0);
            float specMask = smoothstep(0.60, 0.97, spec);
            vec2 suv = gl_FragCoord.xy / max(ScreenSize, vec2(1.0));
            vec2 distort = N.xz * 0.05;
            vec2 ruv = clamp(suv + distort, vec2(0.002), vec2(0.998));
            vec3 refl = texture(ReflectionTex, ruv).rgb;
            // 倒影 RT 已清成天空色：把「比天空更亮」的分量压掉，只留城市/地形相对天空的暗结构，
            // 否则近水面会被糊成低分辨率白方块团（云上门禁出图实测穿帮）。
            float reflLum = dot(refl, vec3(0.299, 0.587, 0.114));
            float skyLum = dot(sky, vec3(0.299, 0.587, 0.114));
            vec3 reflTerr = mix(refl, refl * vec3(0.70, 0.80, 0.94), smoothstep(skyLum * 0.85, skyLum * 1.25, reflLum));
            // 天光反射 + 城市倒影 + 高光，量都收敛，末端统一高亮压缩。
            color = mix(color, sky, clamp(fres * 0.50, 0.0, 0.22));
            color = mix(color, reflTerr, clamp(ReflectionStrength, 0.0, 1.0) * (0.16 + 0.46 * fres));
            color += vec3(1.0, 0.96, 0.82) * specMask * 0.16;
            // 高亮压缩：掠射角（地平线）天光/倒影/高光叠加易推到纯白硬带；
            // 只在亮度超 0.75 后做 Reinhard 压缩，保住中低亮度水色与蓝度判据。
            float lum0 = dot(color, vec3(0.299, 0.587, 0.114));
            float hiK = smoothstep(0.75, 1.20, lum0);
            color = mix(color, color / (1.0 + max(color - vec3(0.75), vec3(0.0))), hiK);
            color = min(color, vec3(0.96));
        } else if (WaterRipple > 0.5) {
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
