package com.example.kora.overlay

/**
 * Android 13+ (API 33+) AGSL RuntimeShader for Kora's floating Siri-style orb.
 * Separated from [KoraOrbOverlay] so the Canvas fallback and GPU shader stay cleanly isolated.
 */
internal object KoraOrbAgslShader {
    const val SOURCE = """
        uniform float2 uRes;
        uniform float uTime;
        uniform float uEnergy;
        uniform float uRadius;
        uniform float uWobble;
        uniform float uMode;

        const float PI = 3.14159265359;

        float sdBulbousSquircle(float2 p, float2 dim) {
            float2 np = p / max(dim, float2(0.1));
            float px = max(abs(np.x), 0.0001);
            float py = max(abs(np.y), 0.0001);
            float dist = pow(pow(px, 2.4) + pow(py, 2.4), 1.0 / 2.4) - 1.0;
            return dist * min(dim.x, dim.y);
        }

        float2 calcNormal2D(float2 p, float2 dim) {
            float h = 0.8;
            float2 k = float2(1.0, -1.0);
            float2 g = k.xy * sdBulbousSquircle(p + k.xy * h, dim)
                + k.yy * sdBulbousSquircle(p + k.yy * h, dim)
                + k.yx * sdBulbousSquircle(p + k.yx * h, dim)
                + k.xx * sdBulbousSquircle(p + k.xx * h, dim);
            float l = length(g);
            return l > 0.0001 ? g / l : float2(0.0, 1.0);
        }

        half4 main(float2 fragCoord) {
            float2 c = uRes * 0.5;
            float2 p = fragCoord - c;

            float2 dim = float2(uRadius * (1.06 + uEnergy * 0.08), uRadius * (0.94 + uEnergy * 0.12));
            float d = sdBulbousSquircle(p, dim);
            float edge = smoothstep(1.3, -1.3, d);
            if (edge <= 0.001) return half4(0.0);

            float2 norm = calcNormal2D(p, dim);
            float distFromBorder = max(0.0, -d);

            // Solid pure-black upper dome (0.98) -> crystal-clear glass lower half (0.14).
            float yRatio = clamp((p.y + dim.y) / max(dim.y * 2.0, 1.0), 0.0, 1.0);
            float glassMask = smoothstep(0.36, 0.62, yRatio);
            float3 col = mix(float3(0.0, 0.0, 0.0), float3(0.18, 0.20, 0.24), glassMask * 0.22);

            // Delicate horizontal 4-wave Volumetric Spindle Wave along the equator.
            float edgeBand = max(uRadius * 0.18, 4.0);
            float edgeZone = clamp(1.0 - distFromBorder / edgeBand, 0.0, 1.0);
            float edgeMask = pow(max(edgeZone, 0.0001), 1.55);

            float3 waveAccum = float3(0.0);
            float totalDensity = 0.0;
            float intersectCount = 0.0;

            float xScale = 3.0;
            float yScale = (0.045 + uEnergy * 0.16);
            float lineThick = 0.026 + uEnergy * 0.014;
            float spindleW = 1.90;

            for (int i = 0; i < 4; i++) {
                float fi = float(i);
                float ampW = (i == 0) ? 1.15 : (i == 1) ? 0.72 : (i == 2) ? 1.10 : 0.76;
                float thickW = (i == 0) ? 1.18 : (i == 1) ? 0.78 : (i == 2) ? 1.15 : 0.78;
                float phW = fi * 0.42;
                float3 wCol = (i == 0) ? float3(0.00, 0.28, 1.00)
                    : (i == 1) ? float3(0.00, 1.00, 0.90)
                    : (i == 2) ? float3(1.00, 0.18, 0.14)
                    : float3(1.00, 0.62, 0.12);

                float dispOff = (fi - 1.5) * 2.6;
                float waveDisp = (edgeZone * 7.0) + (dispOff * edgeMask);
                float2 pWave = p - norm * (waveDisp * edgeMask);

                float2 wp = pWave / max(dim.x * 1.12, 1.0);
                float nx = (wp.x / spindleW) + 0.5;
                if (nx > 0.0 && nx < 1.0) {
                    float sNx = max(sin(nx * PI), 0.0001);
                    float env = pow(sNx, 2.4);
                    float fadeMask = smoothstep(0.0, 0.28, nx) * smoothstep(1.0, 0.72, nx);

                    float dyn = 1.0 + 0.12 * sin(uTime * 1.5 + fi * 1.3);
                    float amp = ampW * dyn * yScale * env;
                    float waveY = sin(wp.x * xScale + uTime * (1.45 + uEnergy * 0.85) + phW * 2.1) * amp;
                    float wd = abs(wp.y + waveY);

                    float currThick = lineThick * env * thickW;
                    float w = pow(clamp(currThick / (wd + currThick * 0.34), 0.0, 1.0), 1.65);
                    waveAccum += w * wCol * fadeMask * (0.62 + uEnergy * 0.45);
                    totalDensity += w * fadeMask;
                    intersectCount += smoothstep(currThick * 1.8, 0.0, wd);
                }
            }

            if (totalDensity > 2.8 && intersectCount >= 2.4) {
                float whiteF = smoothstep(2.8, 5.2, totalDensity);
                waveAccum = mix(waveAccum, float3(totalDensity * 0.26), whiteF * 0.42);
            }
            col += waveAccum;

            // Razor-sharp curved white glass rim (strongest along bottom glass arc).
            float rimMask = smoothstep(uRadius * 0.055, 0.0, distFromBorder);
            float bottomBias = smoothstep(0.10, 0.90, norm.y);
            col += float3(0.96, 0.98, 1.0) * rimMask * (0.20 + 0.80 * bottomBias);

            col = clamp(col, 0.0, 1.0);
            float baseAlpha = mix(0.98, 0.14, glassMask);
            float a = edge * clamp(baseAlpha + totalDensity * 0.55 + rimMask * 0.85, 0.0, 1.0);
            return half4(col * a, a);
        }
    """
}
