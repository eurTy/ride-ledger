package com.rideledger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** A translucent plate with a continuous curved highlight. No bitmap or per-frame blur. */
final class LedgerGlass extends Drawable {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF face = new RectF();
    private final int start, end, radius;
    private final int[] reflection;
    private final float thickness;
    private float curve;

    LedgerGlass(Context context, int radiusPx, boolean action) {
        this(context, radiusPx, action, false);
    }

    LedgerGlass(Context context, int radiusPx, boolean action, boolean highlighted) {
        radius = radiusPx;
        start = context.getColor(action ? R.color.ledger_glass_action : R.color.ledger_glass);
        end = context.getColor(action ? R.color.ledger_glass_action_end : R.color.ledger_glass_end);
        int edge = context.getColor(highlighted ? R.color.ledger_active_rim : R.color.ledger_glass_edge);
        int side = context.getColor(highlighted ? R.color.ledger_active_rim : R.color.ledger_glass_rim);
        int glint = context.getColor(highlighted ? R.color.ledger_active_rim : R.color.ledger_glass_glint);
        reflection = new int[]{edge, side, action || highlighted ? edge : glint};
        thickness = Math.max(1f, context.getResources().getDisplayMetrics().density * (action || highlighted ? 1.1f : .8f));
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(thickness);
    }

    @Override protected void onBoundsChange(Rect bounds) {
        face.set(bounds);
        if (bounds.isEmpty()) return;
        face.inset(thickness / 2, thickness / 2);
        curve = Math.min(radius - thickness / 2, Math.min(face.width(), face.height()) / 2);
        fill.setShader(new LinearGradient(face.left, face.top, face.right, face.bottom,
                start, end, Shader.TileMode.CLAMP));
        rim.setShader(new LinearGradient(face.left, face.top, face.left, face.bottom,
                reflection, null, Shader.TileMode.CLAMP));
    }

    @Override public void draw(Canvas canvas) {
        if (face.isEmpty()) return;
        canvas.drawRoundRect(face, curve, curve, fill);
        canvas.drawRoundRect(face, curve, curve, rim);
    }

    @Override public void getOutline(Outline outline) {
        outline.setRoundRect(getBounds(), radius);
        // A fully opaque outline makes HWUI omit a rectangle in the middle of the shadow.
        // That optimization is visible through a translucent face.
        outline.setAlpha(.86f * fill.getAlpha() / 255f);
    }

    @Override public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        rim.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public int getAlpha() { return fill.getAlpha(); }

    @Override public void setColorFilter(ColorFilter filter) {
        fill.setColorFilter(filter);
        rim.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
