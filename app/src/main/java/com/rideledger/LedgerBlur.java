package com.rideledger;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import java.util.function.Consumer;

/** Blurs the surface behind a window. The new window (including its text) stays sharp. */
final class LedgerBlur implements View.OnAttachStateChangeListener {
    private final View foreground;
    private final View host;
    private final WindowManager manager;
    private final Consumer<Boolean> crossWindow = this::onBlurChanged;
    private LedgerBlur previous;
    private View source;
    private boolean local;

    static void window(Context context, Window window, int radius) {
        if (Build.VERSION.SDK_INT >= 31) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.setBlurBehindRadius(radius);
            window.setAttributes(params);
        }
        if (context instanceof Activity) {
            View host = ((Activity) context).findViewById(android.R.id.content);
            if (host != null) new LedgerBlur(window.getDecorView(), host, window.getWindowManager());
        }
    }

    static void popup(View menu, View anchor) {
        // Spinner also asks for rows while measuring, before its list has a window.
        if (menu == null || menu.getTag(R.id.ledger_blur_binding) != null) return;
        View host = anchor.getRootView().findViewById(android.R.id.content);
        if (host != null) new LedgerBlur(menu, host, null);
    }

    /** A non-modal suggestion list must leave both the caret and the keyboard legible. */
    static void suggestions(View list, View field) {
        if (list == null) return;
        list.post(() -> {
            if (!list.isAttachedToWindow() || !field.isAttachedToWindow()) return;
            View host = field.getRootView().findViewById(android.R.id.content);
            if (host == null || list.getWidth() == 0) return;
            int[] a = new int[2], b = new int[2];
            host.getLocationOnScreen(a);
            list.getLocationOnScreen(b);
            int x = b[0] - a[0], y = b[1] - a[1];
            Drawable crop = new InsetDrawable(sample(host), -x, -y,
                    x + list.getWidth() - host.getWidth(), y + list.getHeight() - host.getHeight());
            ColorDrawable tint = new ColorDrawable(field.getContext().getColor(R.color.ledger_menu_glass));
            int left = list.getPaddingLeft(), top = list.getPaddingTop();
            int right = list.getPaddingRight(), bottom = list.getPaddingBottom();
            list.setBackground(new LayerDrawable(new Drawable[]{crop, tint}));
            list.setPadding(left, top, right, bottom);
        });
    }

    private LedgerBlur(View view, View host, WindowManager manager) {
        this.foreground = view;
        this.host = host;
        this.manager = manager;
        view.setTag(R.id.ledger_blur_binding, this);
        view.addOnAttachStateChangeListener(this);
        if (view.isAttachedToWindow()) onViewAttachedToWindow(view);
    }

    @Override public void onViewAttachedToWindow(View view) {
        if (view.getRootView() == host.getRootView() || source != null) return;
        source = host;
        if (manager != null) {
            // A sheet may be presented over a report, or a confirmation over an editor.
            previous = (LedgerBlur) host.getTag(R.id.ledger_top_window);
            if (previous != null) source = previous.foreground.findViewById(android.R.id.content);
            if (source == null) source = host;
            host.setTag(R.id.ledger_top_window, this);
            if (Build.VERSION.SDK_INT >= 31) {
                onBlurChanged(manager.isCrossWindowBlurEnabled());
                manager.addCrossWindowBlurEnabledListener(crossWindow);
                return;
            }
        }
        onBlurChanged(false);
    }

    @Override public void onViewDetachedFromWindow(View view) {
        if (source == null) return;
        if (manager != null) {
            if (Build.VERSION.SDK_INT >= 31) manager.removeCrossWindowBlurEnabledListener(crossWindow);
            LedgerBlur top = (LedgerBlur) host.getTag(R.id.ledger_top_window);
            if (top == this) host.setTag(R.id.ledger_top_window, previous);
            else {
                while (top != null && top.previous != this) top = top.previous;
                if (top != null) {
                    // The lower window was dismissed before its child.
                    boolean restore = top.local;
                    top.onBlurChanged(true);
                    top.previous = previous;
                    top.source = source;
                    if (restore) top.onBlurChanged(false);
                }
            }
            previous = null;
        }
        onBlurChanged(true);
        source = null;
    }

    private void onBlurChanged(boolean nativeBlur) {
        boolean needsLocal = !nativeBlur;
        if (source == null || local == needsLocal) return;
        local = needsLocal;
        Layer layer = (Layer) source.getTag(R.id.ledger_blur_layer);
        if (local) {
            if (layer == null) {
                layer = new Layer(source);
                source.setTag(R.id.ledger_blur_layer, layer);
            }
            layer.users++;
        } else if (layer != null && --layer.users == 0) {
            layer.clear(source);
            source.setTag(R.id.ledger_blur_layer, null);
        }
    }

    private static final class Layer {
        int users;
        final Drawable cover;

        Layer(View source) {
            if (Build.VERSION.SDK_INT >= 31 && source.isHardwareAccelerated()) {
                float radius = 9 * source.getResources().getDisplayMetrics().density;
                source.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
                cover = null;
            } else {
                cover = sample(source);
                cover.setBounds(0, 0, source.getWidth(), source.getHeight());
                source.getOverlay().add(cover);
            }
        }

        void clear(View view) {
            if (cover != null) view.getOverlay().remove(cover);
            else if (Build.VERSION.SDK_INT >= 31) view.setRenderEffect(null);
        }
    }

    /** Freeze only the covered view at very low resolution. No full-size copy or disk I/O. */
    private static Drawable sample(View source) {
        int w = source.getWidth(), h = source.getHeight();
        int step = Math.max(8, Math.max(Math.max(w, h) / 160,
                Math.round(7 * source.getResources().getDisplayMetrics().density)));
        if (w > 0 && h > 0) {
            try {
                Bitmap bitmap = Bitmap.createBitmap(Math.max(1, w / step), Math.max(1, h / step),
                        Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bitmap);
                canvas.drawColor(source.getContext().getColor(R.color.ledger_page));
                canvas.scale((float) bitmap.getWidth() / w, (float) bitmap.getHeight() / h);
                source.draw(canvas);
                // Average adjacent samples before expanding them. This suppresses high-contrast
                // speckles from text and QR codes without filtering a screen-sized image.
                Bitmap softened = Bitmap.createScaledBitmap(bitmap,
                        Math.max(1, bitmap.getWidth() / 2), Math.max(1, bitmap.getHeight() / 2), true);
                BitmapDrawable image = new BitmapDrawable(source.getResources(), softened);
                image.setFilterBitmap(true);
                return image;
            } catch (IllegalArgumentException | IllegalStateException unsupported) {
                // A hardware-only image may not be drawable on a software canvas.
            }
        }
        return new ColorDrawable(source.getContext().getColor(R.color.ledger_page));
    }

    static Drawable page(View behind, Drawable veil) {
        veil.setAlpha(198);
        return new LayerDrawable(new Drawable[]{sample(behind), veil});
    }

    static void fullScreen(Context context, Window window) {
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(0f);
        window(context, window, Math.round(16 * context.getResources().getDisplayMetrics().density));
    }
}
