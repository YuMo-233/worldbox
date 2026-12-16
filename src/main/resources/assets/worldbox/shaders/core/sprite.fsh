#version 150

// 像素精灵的片元：贴图原样输出，< 0.5 直接丢弃。
//   不接雾：雾会把红色往雾色混，emoji 的红/橙直接认错基色（远景层那条量化路也是同一个理由）。
//   不接半透明：丢弃 + 关混合，硬边就是硬边（工单 §7 G57「截图硬边」），
//     放大也只用最近邻，一个像素就是一块色。
in vec2 vUv;

// 采样器故意叫 SpriteMap 而不叫 Sampler0：VertexBuffer._drawWithShader 会先跑
// ShaderInstance.setDefaultUniforms()，那段把 Sampler0..Sampler11 全改写成
// RenderSystem.getShaderTexture(i)（当前绑着的方块图集/上一遍离屏图），再把我们的 Sampler0 冲掉，
// 精灵就会去采别人的贴图。自定义名不在那 12 个里，setSampler 才活得到 apply()。
uniform sampler2D SpriteMap;
uniform vec4 ColorModulator;
uniform float DebugMode;   // > 0.5 时直接吐洋红：只在排查时由 /worldbox debug sprite debug 打开

out vec4 fragColor;

void main() {
    if (DebugMode > 0.5) {
        // 探针：几何走到了片元这一关没有？走得到就整块洋红，跟贴图无关
        fragColor = vec4(1.0, 0.0, 1.0, 1.0);
        return;
    }
    vec4 c = texture(SpriteMap, vUv) * ColorModulator;
    if (c.a < 0.5) {
        discard;
    }
    fragColor = c;
}
