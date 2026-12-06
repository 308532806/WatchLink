package io.github.watchlink.xposed;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;

/** Transient, in-memory slide between modes on the existing native pager. */
final class TemperatureModeTransition implements AutoCloseable {
    private ValueAnimator animator;
    private Bitmap bitmap;
    private BitmapDrawable outgoing;
    private View page;
    private ViewGroup parent;
    private int left, top, width, height;
    private long generation;

    long capture(View target) {
        close();
        if (target == null || !target.isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()
                || !(target.getParent() instanceof ViewGroup group)
                || target.getWidth() <= 0 || target.getHeight() <= 0
                || (long) target.getWidth() * target.getHeight() > 8_000_000) return generation;
        page = target;
        parent = group;
        left = target.getLeft(); top = target.getTop(); width = target.getWidth(); height = target.getHeight();
        bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        target.draw(new Canvas(bitmap));
        outgoing = new BitmapDrawable(target.getResources(), bitmap);
        outgoing.setBounds(left, top, left + width, top + height);
        parent.getOverlay().add(outgoing);
        return generation;
    }

    void play(long token, int direction) {
        if (token != generation || page == null || !page.isAttachedToWindow()) { if(token==generation)close(); return; }
        final int sign = page.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -direction : direction;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(300);
        animator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        animator.addUpdateListener(a -> {
            float fraction = (float) a.getAnimatedValue();
            page.setTranslationX(sign * width * (1f - fraction));
            int x = left - Math.round(sign * width * fraction);
            outgoing.setBounds(x, top, x + width, top + height);
            parent.invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) { close(); }
        });
        animator.start();
    }

    @Override public void close() {
        generation++;
        if (animator != null) { animator.removeAllListeners(); animator.cancel(); animator = null; }
        if (page != null) page.setTranslationX(0);
        if (parent != null && outgoing != null) parent.getOverlay().remove(outgoing);
        if (bitmap != null) bitmap.recycle();
        page = null; parent = null; outgoing = null; bitmap = null;
    }
}
