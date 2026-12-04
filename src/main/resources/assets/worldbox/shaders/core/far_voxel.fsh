#version 150

// 远景体素的片元：顶点色原样输出（不接光照、不接雾——雾会把颜色往雾色混，量化就认错基色）。
// 只有盘外海面在极远处按距离做抖动淡出，让海慢慢化进天空，不留一条硬边。
in vec4 vColor;
in vec3 vWorld;
in float vOcean;

uniform vec2 CameraXZ;
uniform vec2 OceanShift;      // 海面模型位移（跟着相机走的那一份）
uniform float OceanFadeStart;
uniform float OceanFadeEnd;

out vec4 fragColor;

// 屏幕像素上的固定伪随机，不随时间跳
float dither(vec2 p) {
    return fract(sin(dot(floor(p), vec2(12.9898, 78.233))) * 43758.5453);
}

void main() {
    if (vOcean > 0.5) {
        float d = length(vWorld.xz + OceanShift - CameraXZ);
        float t = (d - OceanFadeStart) / max(OceanFadeEnd - OceanFadeStart, 1.0);
        if (t > dither(gl_FragCoord.xy)) {
            discard;
        }
    }
    fragColor = vColor;
}
