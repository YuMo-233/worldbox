#version 150

// 中心渐变过渡（ADR 0017）：全屏一个 quad，NDC 直接给坐标，不走投影矩阵。
in vec3 Position;

out vec2 vUv;

void main() {
    gl_Position = vec4(Position.xy, 0.0, 1.0);
    // NDC (-1..1) -> 纹理坐标 (0..1)；抓帧时逐行原样 blit，所以这里不用翻 Y
    vUv = Position.xy * 0.5 + 0.5;
}
