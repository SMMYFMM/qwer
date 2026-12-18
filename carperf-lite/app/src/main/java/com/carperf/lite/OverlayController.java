package com.carperf.lite;

import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;

import com.carperf.model.MetricSnapshot;
import com.carperf.overlay.OverlayView;
import com.carperf.util.Prefs;

/** 精简版悬浮窗控制器：只负责悬浮窗的显示、样式参数与拖动位置，不做任何落库/历史逻辑。 */
public class OverlayController {

    private final Context context;
    private final WindowManager windowManager;
    private final Prefs prefs;
    private final Point screenSize = new Point();

    private OverlayView view;
    private WindowManager.LayoutParams lp;
    private boolean attached = false;
    private float dragStartX;
    private float dragStartY;
    private MetricSnapshot lastSnapshot;

    public OverlayController(Context context) {
        this.context = context.getApplicationContext();
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
        this.prefs = Prefs.get(this.context);
    }

    public boolean isShown() {
        return attached;
    }

    public void reconcile() {
        boolean want = prefs.overlayEnabled() && Settings.canDrawOverlays(context);
        if (!want) {
            hide();
            return;
        }
        if (windowManager == null) {
            return;
        }
        int style = prefs.overlayStyle();
        float density = context.getResources().getDisplayMetrics().density;
        float scale = Math.max(0.6f, Math.min(2.2f, prefs.overlayScalePercent() / 100f));
        int width = Math.round(OverlayView.designWidth(style) * density * scale);
        int height = Math.round(OverlayView.designHeight(style) * density * scale);

        refreshScreenSize();
        boolean fresh = view == null || !attached;
        if (fresh) {
            view = new OverlayView(context);
            view.setInteractionListener(new OverlayView.InteractionListener() {
                @Override
                public void onDragStart() {
                    if (lp != null) {
                        dragStartX = lp.x;
                        dragStartY = lp.y;
                    }
                }

                @Override
                public void onDrag(float dx, float dy) {
                    if (lp == null || screenSize.x <= 0) {
                        return;
                    }
                    int nx = clamp(Math.round(dragStartX + dx), 0, Math.max(0, screenSize.x - lp.width));
                    int ny = clamp(Math.round(dragStartY + dy), 0, Math.max(0, screenSize.y - lp.height));
                    lp.x = nx;
                    lp.y = ny;
                    try {
                        windowManager.updateViewLayout(view, lp);
                    } catch (Exception ignored) {
                    }
                }

                @Override
                public void onDragEnd() {
                    if (lp != null) {
                        prefs.setOverlayPosition(lp.x, lp.y);
                    }
                }

                @Override
                public void onTap() {
                    Intent intent = new Intent(context, MainActivity.class);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    try {
                        context.startActivity(intent);
                    } catch (Exception ignored) {
                    }
                }
            });
            lp = new WindowManager.LayoutParams();
            lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            lp.format = PixelFormat.TRANSLUCENT;
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.width = width;
            lp.height = height;
            int savedX = prefs.overlayX();
            int savedY = prefs.overlayY();
            if (savedX == Integer.MIN_VALUE || savedY == Integer.MIN_VALUE) {
                lp.x = Math.max(0, screenSize.x - width - dp(20));
                lp.y = dp(56);
            } else {
                lp.x = savedX;
                lp.y = savedY;
            }
        } else {
            lp.width = width;
            lp.height = height;
        }

        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (prefs.overlayLocked()) {
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        lp.alpha = Math.max(0.3f, Math.min(1f, prefs.overlayAlphaPercent() / 100f));
        lp.x = clamp(lp.x, 0, Math.max(0, screenSize.x - width));
        lp.y = clamp(lp.y, 0, Math.max(0, screenSize.y - height));

        view.setStyle(style);
        view.setShowCoreLoads(true);
        view.setShowNet(true);
        view.setRecording(false);
        view.setThresholds(prefs.tempThreshold(), prefs.memThreshold());
        view.setData(lastSnapshot, null);

        try {
            if (fresh) {
                windowManager.addView(view, lp);
                attached = true;
            } else {
                windowManager.updateViewLayout(view, lp);
            }
        } catch (Exception e) {
            attached = false;
            if (view != null) {
                try {
                    windowManager.removeView(view);
                } catch (Exception ignored) {
                }
            }
            view = null;
            lp = null;
        }
    }

    public void updateSnapshot(MetricSnapshot snapshot) {
        lastSnapshot = snapshot;
        if (view != null && attached) {
            view.setData(snapshot, null);
        }
    }

    public void hide() {
        if (attached && view != null && windowManager != null) {
            try {
                windowManager.removeView(view);
            } catch (Exception ignored) {
            }
        }
        attached = false;
        view = null;
        lp = null;
    }

    private void refreshScreenSize() {
        try {
            Display display = windowManager.getDefaultDisplay();
            display.getRealSize(screenSize);
        } catch (Exception e) {
            screenSize.set(context.getResources().getDisplayMetrics().widthPixels,
                    context.getResources().getDisplayMetrics().heightPixels);
        }
        if (screenSize.x <= 0 || screenSize.y <= 0) {
            screenSize.set(context.getResources().getDisplayMetrics().widthPixels,
                    context.getResources().getDisplayMetrics().heightPixels);
        }
    }

    private int dp(float v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }

    private static int clamp(int value, int min, int max) {
        if (max < min) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
