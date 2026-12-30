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
out vec4 fragColor;

// 屏幕像素上的固定伪随机，不随时间跳
float dither(vec2 p) {
    return fract(sin(dot(floor(p), vec2(12.9898, 78.233))) * 43758.5453);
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
    fragColor = vec4(vColor.rgb * skyLight, coverage);
}
