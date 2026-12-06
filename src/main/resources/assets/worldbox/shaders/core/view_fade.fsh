#version 150

// 中心渐变过渡的遮罩（ADR 0017）：把上一帧（旧画面）盖在新画面上，
// 中间一个圆洞随进度从 0 涨到半对角线，洞里露出新画面；洞外旧帧按进度整体淡出。
//
// 数学口径必须和 Java 侧 com.yumo233.worldbox.client.render.ViewFadeMath 一致：
//   坐标 = 以屏幕中心为原点、半高为 1 的空间（x 按 Aspect 拉伸）
//   半径 = Progress * length(Aspect, 1)   —— 进度 1 时盖满整个屏幕
//   边缘羽化 = length(Aspect,1) * 0.03     —— 和 ViewFadeMath.FEATHER_FRACTION 同步

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D OldFrame;   // 过渡开始时抓下来的那一帧
uniform float Progress;       // 0..1
uniform float Aspect;         // 宽 / 高

void main() {
    float aspect = (Aspect > 0.0 && !isinf(Aspect) && !isnan(Aspect)) ? Aspect : 1.0;
    float ceiling = sqrt(aspect * aspect + 1.0);
    float progress = clamp(Progress, 0.0, 1.0);

    // NDC (-1..1) -> 以中心为原点、半高为 1 的空间
    vec2 ndc = vUv * 2.0 - 1.0;
    vec2 p = vec2(ndc.x * aspect, ndc.y);
    float distance = length(p);
    float radius = progress * ceiling;

    if (distance <= radius) {
        // 洞里：什么都不画，露出本帧照常渲染的新画面
        discard;
    }

    float feather = ceiling * 0.03;
    float edge = clamp((distance - radius) / feather, 0.0, 1.0);
    float alpha = (1.0 - progress) * edge;
    if (alpha <= 0.002) {
        // 进度走完（或边缘之外已经没有可见部分）：整块丢掉，省一次混色
        discard;
    }
    fragColor = vec4(texture(OldFrame, vUv).rgb, alpha);
}
