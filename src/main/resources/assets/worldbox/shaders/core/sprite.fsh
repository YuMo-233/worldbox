#version 150

// 像素精灵的片元：贴图原样输出，< 0.5 直接丢弃。
//   不接雾：雾会把红色往雾色混，emoji 的红/橙直接认错基色（远景层那条量化路也是同一个理由）。
//   不接半透明：丢弃 + 关混合，硬边就是硬边（工单 §7 G57「截图硬边」），
//     放大也只用最近邻，一个像素就是一块色。
in vec2 vUv;

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;

out vec4 fragColor;

void main() {
    vec4 c = texture(Sampler0, vUv) * ColorModulator;
    if (c.a < 0.5) {
        discard;
    }
    fragColor = c;
}
