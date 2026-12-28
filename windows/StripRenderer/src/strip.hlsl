// One band of a page. Shrinking averages the source pixels under each screen pixel, so line art and
// screentones don't shimmer; enlarging uses Catmull-Rom, sharper than plain linear.
cbuffer Band : register(b0)
{
    float4 rect;     // screen pixels: left, top, right, bottom
    float2 origin;   // source pixel at the rect's top left
    float2 step;     // source pixels per screen pixel
    float2 texel;    // 1 / texture size
    float2 screen;   // 2 / screen size
};
Texture2D page : register(t0);
SamplerState linearClamp : register(s0);

float4 vs(uint id : SV_VertexID) : SV_Position
{
    float2 p = float2(id & 1 ? rect.z : rect.x, id & 2 ? rect.w : rect.y);
    return float4(p.x * screen.x - 1, 1 - p.y * screen.y, 0, 1);
}

float4 shrink(float2 at, float2 foot)
{
    int2 n = clamp((int2)ceil(foot), 1, 8);
    float4 sum = 0;
    [loop] for (int y = 0; y < n.y; y++)
        [loop] for (int x = 0; x < n.x; x++)
            sum += page.SampleLevel(linearClamp, (at + ((float2(x, y) + 0.5) / n - 0.5) * foot) * texel, 0);
    return sum / (n.x * n.y);
}

float4 enlarge(float2 at)
{
    float2 c = floor(at - 0.5) + 0.5, f = at - c;
    float2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f)), w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
    float2 w2 = f * (0.5 + f * (2.0 - 1.5 * f)), w3 = f * f * (-0.5 + 0.5 * f);
    float2 w12 = w1 + w2, p0 = (c - 1) * texel, p12 = (c + w2 / w12) * texel, p3 = (c + 2) * texel;
    float4 r = page.SampleLevel(linearClamp, float2(p12.x, p12.y), 0) * w12.x * w12.y;
    r += page.SampleLevel(linearClamp, float2(p12.x, p0.y), 0) * w12.x * w0.y;
    r += page.SampleLevel(linearClamp, float2(p0.x, p12.y), 0) * w0.x * w12.y;
    r += page.SampleLevel(linearClamp, float2(p3.x, p12.y), 0) * w3.x * w12.y;
    r += page.SampleLevel(linearClamp, float2(p12.x, p3.y), 0) * w12.x * w3.y;
    float total = w12.x * w12.y + w12.x * w0.y + w0.x * w12.y + w3.x * w12.y + w12.x * w3.y;
    return saturate(r / total);
}

float4 ps(float4 pos : SV_Position) : SV_Target
{
    float2 at = origin + (pos.xy - rect.xy) * step;
    return step.x < 0.99 ? enlarge(at) : shrink(at, step);
}
