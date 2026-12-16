#version 150

// DOT 档的片元：就是一个平色块，没有贴图、没有雾、不混合。
//   颜色由顶点带进来（房子米黄 / 树冠绿），整颗点一个色 —— 工单 §4.2「点不入调色盘」：
//   精灵层合成时 Quantize = 0，这个色原样出屏（G62）。
in vec4 vColor;

uniform vec4 ColorModulator;
uniform float DebugMode;   // > 0.5 吐洋红，只在排查时由 /worldbox debug sprite debug 打开

out vec4 fragColor;

void main() {
    if (DebugMode > 0.5) {
        fragColor = vec4(1.0, 0.0, 1.0, 1.0);
        return;
    }
    fragColor = vColor * ColorModulator;
}
