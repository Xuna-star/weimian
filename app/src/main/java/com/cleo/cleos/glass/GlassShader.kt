package com.cleo.cleos.glass

/**
 * The liquid glass, as one AGSL pass over the (already blurred) backdrop.
 *
 * Coordinates are those of the padded layer the glass renders into: the glass itself
 * occupies [origin, origin + size], the margin around it holds backdrop content for the
 * refraction to pull from and room for the drop shadow.
 *
 * How it reads, top to bottom:
 *  - A rounded-rect signed distance gives "how deep inside the edge is this pixel".
 *  - The rim is modelled as a quarter-circle bevel of width `bevel`. Where the surface
 *    curves the sample point is pushed along the outward normal, hardest right at the
 *    edge. Positive `refraction` pulls content in from beyond the edge, so things slide
 *    into the rim before they are underneath the glass; negative magnifies instead.
 *  - Red and blue are displaced a little less / more than green (`dispersion`), which is
 *    the faint rainbow fringe real glass shows at a curved edge.
 *  - Vibrancy (saturation) and a tint are applied after refraction, so the tint does not
 *    wash out the bent edge detail.
 *  - A thin specular line runs along the edge, brightest where the rim faces `light` and,
 *    more weakly, on the opposite side where light exits.
 *  - Outside the glass only a soft shadow is drawn.
 *  - `zoom` magnifies the flat middle (the tab bar lens uses it while it is held).
 *
 * `origin`/`size` may describe a rectangle larger than the view the glass belongs to:
 * a pressed button swells by growing its outline here, inside the padded layer, rather
 * than by scaling the view. Scaling the view would scale the backdrop it samples too,
 * and the glass would stop lining up with what is actually behind it.
 *
 * `visible` is the part of the layer that is on screen. Samples are clamped into it:
 * the renderer only produces the effect's input for the region it will actually show
 * (it cannot know this shader reaches sideways), so a sample past the screen edge reads
 * transparent black and paints a hard, yellow-fringed cut into glass near the edge.
 * Clamping repeats the edge pixels instead, which reads as more glass.
 *
 * Every uniform is read somewhere: the shader compiler drops unused uniforms and setting
 * one that has been dropped throws.
 */
internal const val LIQUID_GLASS_AGSL = """
uniform shader content;

uniform float4 visible;
uniform float2 origin;
uniform float2 size;
uniform float radius;
uniform float bevel;
uniform float refraction;
uniform float zoom;
uniform float dispersion;
uniform float4 tint;
uniform float saturation;
uniform float lift;
uniform float highlight;
uniform float rimWidth;
uniform float2 light;
uniform float3 shadow;
uniform float4 touch;
// A second rounded rect this glass melts into: xy = centre offset from the glass centre,
// zw = half size. `blobShape` is (corner radius, reach). Reach 0 means no second shape,
// which is what every piece of glass but the tab lens passes.
uniform float4 blob;
uniform float2 blobShape;

float sdRoundRect(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

/**
 * Soft minimum: `min` with the corner rounded off over a width of k.
 *
 * Used on two distance fields it is what grows the waist — near the midpoint both shapes
 * are about equally far, the subtracted term is largest, and the merged surface bulges
 * out to meet itself. Past k apart the term vanishes and this is exactly `min`, i.e. the
 * two shapes are simply separate. That is the snap: it falls out of the formula, nothing
 * has to decide when the thread breaks.
 *
 */
float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

// Outward normal. `r` here may be larger than the real corner radius: rounding the
// normal field more than the outline keeps the diagonal crease (where the nearest edge
// switches from the side to the top) out of the rim, where it would show as a seam.
float2 outwardNormal(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    float2 n;
    if (q.x > 0.0 && q.y > 0.0) {
        n = normalize(q);
    } else if (q.x > q.y) {
        n = float2(1.0, 0.0);
    } else {
        n = float2(0.0, 1.0);
    }
    return float2(p.x < 0.0 ? -n.x : n.x, p.y < 0.0 ? -n.y : n.y);
}

/** The merged surface, as one distance field. Only called while a second shape exists. */
float mergedDist(float2 p, float2 halfSize, float r, float2 blobHalf, float blobR, float k) {
    return smin(sdRoundRect(p, halfSize, r), sdRoundRect(p - blob.xy, blobHalf, blobR), k);
}

float4 sampleAt(float2 p) {
    return content.eval(clamp(p, visible.xy, visible.zw));
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 p = coord - origin - halfSize;
    float minHalf = min(halfSize.x, halfSize.y);
    float r = min(radius, minHalf);
    float d = sdRoundRect(p, halfSize, r);

    // The second shape. With none, `merging` is 0 and every line below behaves exactly
    // as it did before this existed.
    float2 pb = p - blob.xy;
    float2 blobHalf = blob.zw;
    float blobR = min(blobShape.x, min(blobHalf.x, blobHalf.y));
    float k = blobShape.y;
    float merging = (k > 0.0 && blobHalf.x > 0.0 && blobHalf.y > 0.0) ? 1.0 : 0.0;
    if (merging > 0.0) {
        d = smin(d, sdRoundRect(pb, blobHalf, blobR), k);
    }

    float4 below = float4(0.0);
    if (shadow.x > 0.0) {
        float2 lift2 = float2(0.0, shadow.z);
        float ds = sdRoundRect(p - lift2, halfSize, r);
        if (merging > 0.0) {
            ds = smin(ds, sdRoundRect(pb - lift2, blobHalf, blobR), k);
        }
        float s = clamp(1.0 - max(ds, 0.0) / shadow.y, 0.0, 1.0);
        below = float4(0.0, 0.0, 0.0, shadow.x * s * s);
    }

    float coverage = clamp(0.5 - d, 0.0, 1.0);
    if (coverage <= 0.0) {
        return half4(below);
    }

    float depth = -d;
    float rim = max(min(bevel, minHalf), 0.001);
    float t = clamp(1.0 - depth / rim, 0.0, 1.0);
    float bend = 1.0 - sqrt(1.0 - t * t);

    // Which way the surface faces. For a single rect the analytic normal is used, partly
    // because its radius can be fudged to hide the diagonal crease. A merged surface has
    // no closed form to fudge, so its normal comes from the field's own slope instead —
    // which is the only thing that gets the waist right: there the surface faces along
    // the thread, a direction neither shape's own normal points in.
    float2 n;
    if (merging > 0.0) {
        float e = 1.0;
        float2 g = float2(
            mergedDist(p + float2(e, 0.0), halfSize, r, blobHalf, blobR, k)
                - mergedDist(p - float2(e, 0.0), halfSize, r, blobHalf, blobR, k),
            mergedDist(p + float2(0.0, e), halfSize, r, blobHalf, blobR, k)
                - mergedDist(p - float2(0.0, e), halfSize, r, blobHalf, blobR, k));
        float gl = length(g);
        n = gl > 0.0001 ? g / gl : outwardNormal(p, halfSize, max(r, rim));
    } else {
        n = outwardNormal(p, halfSize, max(r, rim));
    }

    // 边缘一圈不再向远处取样。
    //
    // 折射在最外一两个 dp 最强（bend 在这里最大），这意味着整圈轮廓的像素取的是**卡外**
    // 一整个 refraction 距离上的同一条带子：壁纸上那里有什么，边缘就被画成什么——一条
    // 横贯卡边的整齐细线，看着像画坏了而不是玻璃。弹窗还多一层麻烦：它的窗口只比卡片
    // 大几 dp，取样点落在窗口外，拿回来的是被截断的内容，反预乘之后色偏被放大成一条
    // 饱和的暖线。
    //
    // 所以把偏移从轮廓往内松开：最外 2~3dp 基本取正下方的东西（和卡片内部连续，不可能
    // 出现色差线），到 2~3dp 处恢复全额折射，玻璃的弯折该有的还在。
    //
    // 只对不透明的内容型玻璃（tint 大于 0.5 的卡片、弹窗）这么做。顶栏、圆按钮、tab
    // 透镜那类淡玻璃本来就靠边缘把背景扭进来立住形状，松开边缘会把它们的样子改掉。
    float solid = smoothstep(0.5, 0.62, tint.a);
    float grip = mix(1.0, smoothstep(0.0, max(rimWidth * 2.0, 2.0), depth), solid);
    float2 offset = n * (bend * refraction) * grip;
    float2 base = origin + halfSize + p / zoom;

    float4 c = sampleAt(base + offset);
    // 取回来的可能是空的。弹窗（下拉菜单）的窗口只比卡片大几 dp，而这里要往外取一整个
    // refraction 那么远，落在窗口外；层在窗口处被裁掉，回来的 alpha 接近 0，颜色接近
    // 黑——按 tint 混完就是围着卡片的一圈灰边。这种点退回正后方的取样：玻璃的边显示
    // 的就是它自己下面那点东西，和卡面连续。
    if (c.a < 0.5) c = sampleAt(base);
    if (dispersion > 0.0) {
        // Splitting the channels pays off over a dark wallpaper, where the shifted samples
        // carry a rainbow edge. Over a light one — and most of the built-in papers are pale
        // cream or pink — it only leaves a line of dirty yellow along the rim: red and green
        // both land on the warm background a couple of dp away, blue lands somewhere else.
        // The brighter the background, the less colour there is to split and the more the
        // mismatch shows, so the spread closes up with background luma: dark keeps the
        // rainbow, light is nearly free of it.
        float bgLuma = dot(c.rgb / max(c.a, 0.001), float3(0.2126, 0.7152, 0.0722));
        float keep = 1.0 - 0.92 * smoothstep(0.32, 0.68, bgLuma);
        float2 spread = offset * dispersion * keep;
        float4 cr = sampleAt(base + offset - spread);
        float4 cb = sampleAt(base + offset + spread);
        if (cr.a >= 0.5) c.r = cr.r;
        if (cb.a >= 0.5) c.b = cb.b;
    }

    float a = c.a;
    // 除以一个下限而不是 a 本身。层被窗口或屏幕边缘裁到时，最外面那圈像素回来的是
    // 半透明的残值；直接除会把一层几乎看不见的暖色放大成饱和的橙，边缘于是出现一条
    // 彩线。颜色用下限、合成仍用真实 alpha，这种像素最多显得淡一点，不会变色。
    float3 rgb = a > 0.001 ? clamp(c.rgb / max(a, 0.35), 0.0, 1.0) : float3(0.0);

    float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    rgb = clamp(mix(float3(luma), rgb, saturation) + lift, 0.0, 1.0);

    // 封边：轮廓一圈把 tint 加实，玻璃的边因此是一道干净的白，而不是一条背景色的过渡。
    // 只用在不透明的内容型玻璃上（卡片、弹窗）：chrome 和透镜的 tint 太淡，靠透明度
    // 撑着，加实会变成一圈白边。
    float seal = (1.0 - smoothstep(0.0, max(rimWidth * 2.0, 2.0), depth))
        * smoothstep(0.5, 0.62, tint.a);
    float tintA = mix(tint.a, 1.0, seal);
    rgb = mix(rgb, tint.rgb, tintA);
    a = mix(a, 1.0, tintA);

    float facing = dot(n, light);
    float lit = pow(max(facing, 0.0), 1.5) + 0.55 * pow(max(-facing, 0.0), 1.5);
    float line = 1.0 - smoothstep(0.0, rimWidth, depth);
    float spec = highlight * (line * (0.35 + 0.65 * lit) + 0.22 * bend * lit);
    if (touch.w > 0.0) {
        float2 dt = coord - touch.xy;
        spec += touch.w * 0.3 * exp(-dot(dt, dt) / (2.0 * touch.z * touch.z));
    }
    rgb = rgb + (1.0 - rgb) * clamp(spec, 0.0, 1.0);

    float4 glass = float4(rgb * a, a) * coverage;
    return half4(glass + below * (1.0 - coverage));
}
"""
