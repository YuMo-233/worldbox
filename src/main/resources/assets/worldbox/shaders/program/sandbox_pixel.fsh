#version 150

// Item 446 渲染拆分单：像素化后处理。光影处理完画面之后、作为后期链最后一步接入：
// Pixelate = 1 时把 uv 吸附到「屏幕分辨率 / PixelScale」的像素格中心再采样，
// 最近邻放大回原分辨率 —— 一个艺术像素对应屏幕上 N×N 个点，和近段像素档同口径。
// Pixelate = 0（开关关 / 不开光影）时逐像素直通，结果与改动前一致。
uniform sampler2D DiffuseSampler;

uniform vec2 InSize;
uniform vec2 OutSize;
uniform float Pixelate;    // 0/1：像素化开关（PostFxLayer 每帧按 client.pixelPostFx + 光影状态喂）
uniform float PixelScale;  // 一个艺术像素几个物理像素（固定 4）

in vec2 texCoord;

out vec4 fragColor;

void main() {
    vec2 uv = texCoord;
    if (Pixelate > 0.5 && PixelScale >= 1.0) {
        vec2 grid = max(InSize, vec2(1.0)) / PixelScale;
        uv = (floor(uv * grid) + 0.5) / grid;
    }
    fragColor = texture(DiffuseSampler, uv);
}
