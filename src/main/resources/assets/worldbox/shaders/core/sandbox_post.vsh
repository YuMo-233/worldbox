#version 150

// 沙盘像素风后处理：全屏两个三角形（NDC 直接给坐标，不走投影矩阵）。
in vec3 Position;

out vec2 vUv;

void main() {
    gl_Position = vec4(Position.xy, 0.0, 1.0);
    // NDC (-1..1) -> 纹理坐标 (0..1)
    vUv = Position.xy * 0.5 + 0.5;
}
