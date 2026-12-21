// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.graphics;

public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1;
    public static final int FILTER_BITMAP_FLAG = 2;
    public static final int DITHER_FLAG = 4;

    public enum Style { FILL, STROKE, FILL_AND_STROKE }
    public enum Align { LEFT, CENTER, RIGHT }
    public enum Cap { BUTT, ROUND, SQUARE }
    public enum Join { MITER, ROUND, BEVEL }

    public static class FontMetrics {
        public float top;
        public float ascent;
        public float descent;
        public float bottom;
        public float leading;
    }

    private int color = Color.BLACK;
    private int alpha = 255;
    private float textSize = 16f;
    private float strokeWidth = 1f;
    private Style style = Style.FILL;
    private Align textAlign = Align.LEFT;
    private Cap strokeCap = Cap.BUTT;
    private Join strokeJoin = Join.MITER;
    private Typeface typeface = Typeface.DEFAULT;
    private Shader shader;
    private PathEffect pathEffect;
    private boolean antiAlias;

    public Paint() {}
    public Paint(int flags) {
        this.antiAlias = (flags & ANTI_ALIAS_FLAG) != 0;
    }
    public Paint(Paint src) {
        if (src != null) {
            this.color = src.color;
            this.alpha = src.alpha;
            this.textSize = src.textSize;
            this.strokeWidth = src.strokeWidth;
            this.style = src.style;
            this.textAlign = src.textAlign;
            this.strokeCap = src.strokeCap;
            this.strokeJoin = src.strokeJoin;
            this.typeface = src.typeface;
            this.shader = src.shader;
            this.pathEffect = src.pathEffect;
            this.antiAlias = src.antiAlias;
        }
    }

    public int getColor() { return color; }
    public void setColor(int color) { this.color = color; this.alpha = (color >>> 24) & 0xFF; }

    public int getAlpha() { return alpha; }
    public void setAlpha(int a) { this.alpha = a & 0xFF; }

    public float getTextSize() { return textSize; }
    public void setTextSize(float textSize) { this.textSize = textSize; }

    public float getStrokeWidth() { return strokeWidth; }
    public void setStrokeWidth(float width) { this.strokeWidth = width; }

    public Style getStyle() { return style; }
    public void setStyle(Style style) { this.style = style != null ? style : Style.FILL; }

    public Align getTextAlign() { return textAlign; }
    public void setTextAlign(Align align) { this.textAlign = align != null ? align : Align.LEFT; }

    public Cap getStrokeCap() { return strokeCap; }
    public void setStrokeCap(Cap cap) { this.strokeCap = cap != null ? cap : Cap.BUTT; }

    public Join getStrokeJoin() { return strokeJoin; }
    public void setStrokeJoin(Join join) { this.strokeJoin = join != null ? join : Join.MITER; }

    public Typeface getTypeface() { return typeface; }
    public Typeface setTypeface(Typeface typeface) { this.typeface = typeface; return typeface; }

    public Shader getShader() { return shader; }
    public Shader setShader(Shader shader) { this.shader = shader; return shader; }

    public PathEffect getPathEffect() { return pathEffect; }
    public PathEffect setPathEffect(PathEffect effect) { this.pathEffect = effect; return effect; }

    public boolean isAntiAlias() { return antiAlias; }
    public void setAntiAlias(boolean aa) { this.antiAlias = aa; }
    public void setFakeBoldText(boolean fakeBoldText) {}
    public void setFilterBitmap(boolean filter) {}
    public void setDither(boolean dither) {}
    public void setShadowLayer(float radius, float dx, float dy, int shadowColor) {}
    public void clearShadowLayer() {}

    public float measureText(String text) {
        return text == null ? 0f : text.length() * textSize * 0.55f;
    }

    public float ascent() { return -textSize * 0.85f; }
    public float descent() { return textSize * 0.25f; }

    public float getFontMetrics(FontMetrics metrics) {
        if (metrics != null) {
            metrics.top = -textSize * 1.0f;
            metrics.ascent = -textSize * 0.85f;
            metrics.descent = textSize * 0.25f;
            metrics.bottom = textSize * 0.35f;
            metrics.leading = 0f;
        }
        return textSize * 1.25f;
    }

    public FontMetrics getFontMetrics() {
        FontMetrics fm = new FontMetrics();
        getFontMetrics(fm);
        return fm;
    }

    public void getTextBounds(String text, int start, int end, Rect bounds) {
        if (bounds != null) {
            int len = Math.max(0, end - start);
            bounds.set(0, Math.round(-textSize * 0.85f), Math.round(len * textSize * 0.55f), Math.round(textSize * 0.25f));
        }
    }
}
