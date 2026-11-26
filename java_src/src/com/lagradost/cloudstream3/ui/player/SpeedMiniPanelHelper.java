package com.lagradost.cloudstream3.ui.player;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.lagradost.cloudstream3.databinding.PlayerCustomLayoutBinding;
import com.lagradost.cloudstream3.utils.DataStoreHelper;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.WeakHashMap;

public final class SpeedMiniPanelHelper {
    private static final int MIN_HUNDREDTHS = 25;   // 0.25x
    private static final int MAX_HUNDREDTHS = 400;  // 4.00x
    private static final int STEP_HUNDREDTHS = 5;   // 0.05x
    private static final int ITEM_COUNT = (MAX_HUNDREDTHS - MIN_HUNDREDTHS) / STEP_HUNDREDTHS + 1; // 76
    private static final int DEFAULT_INDEX = (100 - MIN_HUNDREDTHS) / STEP_HUNDREDTHS; // 15 -> 1.00x

    private static final WeakHashMap<FullScreenPlayer, PanelController> CONTROLLERS = new WeakHashMap<>();

    private SpeedMiniPanelHelper() {
    }

    public static void attach(FullScreenPlayer player) {
        if (player == null) {
            return;
        }
        detach(player);

        PlayerCustomLayoutBinding binding = player.getPlayerBinding();
        if (binding == null || binding.piphide == null) {
            return;
        }
        FrameLayout piphide = binding.piphide;
        Context context = piphide.getContext();
        if (context == null) {
            return;
        }

        PanelController controller = new PanelController(player, binding, piphide, context);
        CONTROLLERS.put(player, controller);

        float initialSpeed = readCurrentSpeed(player);
        controller.syncSpeedFromExternal(initialSpeed);
        controller.syncVisibility(player.isShowing(), player.isLocked(), true);
    }

    public static void detach(FullScreenPlayer player) {
        if (player == null) {
            return;
        }
        PanelController old = CONTROLLERS.remove(player);
        if (old != null) {
            old.destroy();
        }
    }

    public static void syncVisibility(FullScreenPlayer player, boolean isShowing, boolean isLocked) {
        PanelController c = CONTROLLERS.get(player);
        if (c != null) {
            c.syncVisibility(isShowing, isLocked, false);
        }
    }

    public static void onSpeedUpdated(FullScreenPlayer player, float speed) {
        PanelController c = CONTROLLERS.get(player);
        if (c != null) {
            c.syncSpeedFromExternal(speed);
        }
    }

    public static boolean closeIfOpen(FullScreenPlayer player) {
        PanelController c = CONTROLLERS.get(player);
        if (c != null && c.isPanelOpen()) {
            c.closePanel();
            return true;
        }
        return false;
    }

    private static float readCurrentSpeed(FullScreenPlayer player) {
        try {
            IPlayer ip = player.getPlayer();
            if (ip != null) {
                float s = ip.getPlaybackSpeed();
                if (s > 0.0f) {
                    return s;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            float s = DataStoreHelper.INSTANCE.getPlayBackSpeed();
            if (s > 0.0f) {
                return s;
            }
        } catch (Throwable ignored) {
        }
        return 1.0f;
    }

    private static float speedFromIndex(int index) {
        int clamped = Math.max(0, Math.min(ITEM_COUNT - 1, index));
        return (MIN_HUNDREDTHS + clamped * STEP_HUNDREDTHS) / 100.0f;
    }

    private static int indexFromSpeed(float speed) {
        int hundredths = Math.round(speed * 100.0f);
        int idx = Math.round((hundredths - MIN_HUNDREDTHS) / (float) STEP_HUNDREDTHS);
        return Math.max(0, Math.min(ITEM_COUNT - 1, idx));
    }

    private static String formatButtonLabel(float speed) {
        int h = Math.round(speed * 100.0f);
        if (h % 10 == 0) {
            return String.format(Locale.US, "%.1fx", h / 100.0f);
        }
        return String.format(Locale.US, "%.2fx", h / 100.0f);
    }

    private static String formatListLabel(int index) {
        int h = MIN_HUNDREDTHS + index * STEP_HUNDREDTHS;
        return String.format(Locale.US, "%.2fx", h / 100.0f);
    }

    private static int resolveAccentColor(Context context) {
        try {
            TypedValue tv = new TypedValue();
            int attrId = context.getResources().getIdentifier("colorPrimary", "attr", context.getPackageName());
            if (attrId != 0 && context.getTheme().resolveAttribute(attrId, tv, true)) {
                return (tv.data & 0x00FFFFFF) | 0xFF000000;
            }
        } catch (Throwable ignored) {
        }
        return 0xFFFF8A00;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }

    private static final class PanelController {
        private final WeakReference<FullScreenPlayer> playerRef;
        private final WeakReference<PlayerCustomLayoutBinding> bindingRef;
        private final FrameLayout piphide;
        private final Context context;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());

        private final int accentColor;
        private final int itemHeightPx;
        private final int panelWidthPx;
        private final int thumbHeightPx;

        private final TextView speedButton;
        private final LinearLayout miniPanel;
        private final TextView headerSpeedText;
        private final SpeedScrollView scrollView;
        private final LinearLayout listContainer;
        private final View topSpacer;
        private final View bottomSpacer;
        private final TextView[] itemViews = new TextView[ITEM_COUNT];
        private final FrameLayout scrollAreaFrame;
        private final View scrollbarTrack;
        private final View scrollbarThumb;

        private int currentIndex = DEFAULT_INDEX;
        private int spacerHeightPx = 0;
        private int lastButtonTopMargin = -1;
        private int lastButtonRightMargin = -1;
        private int lastPanelHeight = -1;
        private int lastCheckedScrollY = -1;

        private boolean destroyed = false;
        private boolean buttonVisible = false;
        private boolean panelOpen = false;
        private boolean isUpdatingFromHelper = false;
        private boolean isProgrammaticScroll = false;
        private boolean isTouchingScroll = false;
        private boolean hasUncommittedDrag = false;
        private int programmaticTargetScrollY = 0;

        private final View.OnLayoutChangeListener layoutChangeListener;
        private final Runnable settleRunnable = new Runnable() {
            @Override
            public void run() {
                if (destroyed || !panelOpen) {
                    return;
                }
                int sy = scrollView.getScrollY();
                if (isTouchingScroll) {
                    scheduleSettleCheck();
                    return;
                }
                if (lastCheckedScrollY != sy) {
                    lastCheckedScrollY = sy;
                    scheduleSettleCheck();
                    return;
                }
                int snappedIdx = indexFromScrollY(sy);
                int targetY = snappedIdx * itemHeightPx;
                if (Math.abs(sy - targetY) > 1) {
                    isProgrammaticScroll = true;
                    programmaticTargetScrollY = targetY;
                    scrollView.smoothScrollTo(0, targetY);
                    scheduleClearProgrammaticScroll(240);
                }
                setCurrentIndex(snappedIdx, true);
            }
        };

        private final Runnable clearProgrammaticRunnable = new Runnable() {
            @Override
            public void run() {
                isProgrammaticScroll = false;
            }
        };

        PanelController(
                FullScreenPlayer player,
                PlayerCustomLayoutBinding binding,
                FrameLayout piphide,
                Context context) {
            this.playerRef = new WeakReference<>(player);
            this.bindingRef = new WeakReference<>(binding);
            this.piphide = piphide;
            this.context = context;

            this.accentColor = resolveAccentColor(context);
            this.itemHeightPx = dp(context, 34);
            this.panelWidthPx = dp(context, 132);
            this.thumbHeightPx = dp(context, 28);

            // 1. Top-Right Speed Button
            this.speedButton = new TextView(context);
            this.speedButton.setMinWidth(dp(context, 52));
            this.speedButton.setHeight(dp(context, 34));
            this.speedButton.setPadding(dp(context, 11), 0, dp(context, 11), 0);
            this.speedButton.setGravity(Gravity.CENTER);
            this.speedButton.setTextColor(Color.WHITE);
            this.speedButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            this.speedButton.setTypeface(Typeface.DEFAULT_BOLD);
            this.speedButton.setSingleLine(true);
            this.speedButton.setElevation(dp(context, 6));
            this.speedButton.setVisibility(View.GONE);
            this.speedButton.setAlpha(0f);
            this.speedButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (panelOpen) {
                        closePanel();
                    } else {
                        openPanel();
                    }
                }
            });
            updateButtonAppearance();

            FrameLayout.LayoutParams btnLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 34));
            btnLp.gravity = Gravity.TOP | Gravity.END;
            piphide.addView(this.speedButton, btnLp);

            // 2. Mini Speed Control Screen (Floating Card)
            this.miniPanel = new LinearLayout(context);
            this.miniPanel.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable panelBg = new GradientDrawable();
            panelBg.setColor(0xEB12151C);
            panelBg.setCornerRadius(dp(context, 16));
            panelBg.setStroke(dp(context, 1), 0x4DFFFFFF);
            this.miniPanel.setBackground(panelBg);
            this.miniPanel.setElevation(dp(context, 14));
            this.miniPanel.setClickable(true);
            this.miniPanel.setFocusable(true);
            this.miniPanel.setVisibility(View.GONE);
            this.miniPanel.setAlpha(0f);

            // Header row: current speed (tap to reset 1.0x) + close button
            LinearLayout headerRow = new LinearLayout(context);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            headerRow.setPadding(dp(context, 10), dp(context, 4), dp(context, 6), dp(context, 4));
            LinearLayout.LayoutParams headerRowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 38));
            this.miniPanel.addView(headerRow, headerRowLp);

            this.headerSpeedText = new TextView(context);
            this.headerSpeedText.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            this.headerSpeedText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            this.headerSpeedText.setTypeface(Typeface.DEFAULT_BOLD);
            this.headerSpeedText.setTextColor(Color.WHITE);
            this.headerSpeedText.setSingleLine(true);
            this.headerSpeedText.setPadding(dp(context, 2), 0, dp(context, 4), 0);
            this.headerSpeedText.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    jumpToIndex(DEFAULT_INDEX, true);
                }
            });
            LinearLayout.LayoutParams headerTextLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f);
            headerRow.addView(this.headerSpeedText, headerTextLp);

            TextView closeBtn = new TextView(context);
            closeBtn.setText("\u2715");
            closeBtn.setTextColor(Color.WHITE);
            closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
            closeBtn.setGravity(Gravity.CENTER);
            GradientDrawable closeBg = new GradientDrawable();
            closeBg.setShape(GradientDrawable.OVAL);
            closeBg.setColor(0x2EFFFFFF);
            closeBtn.setBackground(closeBg);
            closeBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    closePanel();
                }
            });
            LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                    dp(context, 26), dp(context, 26));
            headerRow.addView(closeBtn, closeLp);

            View divider = new View(context);
            divider.setBackgroundColor(0x28FFFFFF);
            this.miniPanel.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.8f))));

            // Scroll area frame: center highlight + vertical scrollable list + custom scrollbar
            this.scrollAreaFrame = new FrameLayout(context);
            LinearLayout.LayoutParams scrollAreaLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
            this.miniPanel.addView(this.scrollAreaFrame, scrollAreaLp);

            // Center highlight slot
            View centerHighlight = new View(context);
            GradientDrawable highlightBg = new GradientDrawable();
            highlightBg.setColor(withAlpha(this.accentColor, 0x33));
            highlightBg.setCornerRadius(dp(context, 10));
            highlightBg.setStroke(dp(context, 1), withAlpha(this.accentColor, 0xCC));
            centerHighlight.setBackground(highlightBg);
            FrameLayout.LayoutParams highlightLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, this.itemHeightPx);
            highlightLp.gravity = Gravity.CENTER_VERTICAL;
            highlightLp.leftMargin = dp(context, 8);
            highlightLp.rightMargin = dp(context, 14);
            this.scrollAreaFrame.addView(centerHighlight, highlightLp);

            // Vertical ScrollView (0.25x top -> 4.00x bottom; swipe UP = speed UP, swipe DOWN = speed DOWN)
            this.scrollView = new SpeedScrollView(context);
            this.scrollView.setVerticalScrollBarEnabled(false);
            this.scrollView.setHorizontalScrollBarEnabled(false);
            this.scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
            this.scrollView.setVerticalFadingEdgeEnabled(true);
            this.scrollView.setFadingEdgeLength(dp(context, 22));
            FrameLayout.LayoutParams svLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            this.scrollAreaFrame.addView(this.scrollView, svLp);

            this.listContainer = new LinearLayout(context);
            this.listContainer.setOrientation(LinearLayout.VERTICAL);
            this.listContainer.setPadding(0, 0, dp(context, 8), 0);
            this.scrollView.addView(this.listContainer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            this.topSpacer = new View(context);
            this.listContainer.addView(this.topSpacer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0));

            for (int i = 0; i < ITEM_COUNT; i++) {
                final int idx = i;
                TextView row = new TextView(context);
                row.setGravity(Gravity.CENTER);
                row.setText(formatListLabel(i));
                row.setSingleLine(true);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        jumpToIndex(idx, true);
                    }
                });
                this.itemViews[i] = row;
                this.listContainer.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, this.itemHeightPx));
            }

            this.bottomSpacer = new View(context);
            this.listContainer.addView(this.bottomSpacer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0));

            // Always-visible sleek custom vertical scrollbar on the right edge
            this.scrollbarTrack = new View(context);
            GradientDrawable trackBg = new GradientDrawable();
            trackBg.setColor(0x28FFFFFF);
            trackBg.setCornerRadius(dp(context, 2));
            this.scrollbarTrack.setBackground(trackBg);
            FrameLayout.LayoutParams trackLp = new FrameLayout.LayoutParams(
                    dp(context, 4), ViewGroup.LayoutParams.MATCH_PARENT);
            trackLp.gravity = Gravity.END;
            trackLp.rightMargin = dp(context, 5);
            trackLp.topMargin = dp(context, 10);
            trackLp.bottomMargin = dp(context, 10);
            this.scrollAreaFrame.addView(this.scrollbarTrack, trackLp);

            this.scrollbarThumb = new View(context);
            GradientDrawable thumbBg = new GradientDrawable();
            thumbBg.setColor(withAlpha(this.accentColor, 0xE6));
            thumbBg.setCornerRadius(dp(context, 2));
            this.scrollbarThumb.setBackground(thumbBg);
            FrameLayout.LayoutParams thumbLp = new FrameLayout.LayoutParams(
                    dp(context, 4), this.thumbHeightPx);
            thumbLp.gravity = Gravity.TOP | Gravity.END;
            thumbLp.rightMargin = dp(context, 5);
            thumbLp.topMargin = dp(context, 10);
            this.scrollAreaFrame.addView(this.scrollbarThumb, thumbLp);

            this.scrollbarTrack.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(
                        View v, int left, int top, int right, int bottom,
                        int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    if (!destroyed) {
                        updateScrollbarThumb(scrollView.getScrollY());
                    }
                }
            });

            FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                    this.panelWidthPx, dp(context, 236));
            panelLp.gravity = Gravity.TOP | Gravity.END;
            piphide.addView(this.miniPanel, panelLp);

            this.layoutChangeListener = new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(
                        View v, int left, int top, int right, int bottom,
                        int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    if (destroyed) {
                        return;
                    }
                    updateLayoutGeometry();
                }
            };
            piphide.addOnLayoutChangeListener(this.layoutChangeListener);

            this.scrollAreaFrame.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(
                        View v, int left, int top, int right, int bottom,
                        int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    if (destroyed) {
                        return;
                    }
                    int vh = bottom - top;
                    if (vh > 0) {
                        ensureSpacersAndCenter(vh);
                    }
                }
            });

            updateLayoutGeometry();
            refreshLabelsAndHighlight();
        }

        private void ensureSpacersAndCenter(int viewportH) {
            int desiredSpacer = Math.max(0, (viewportH - this.itemHeightPx) / 2);
            if (desiredSpacer != this.spacerHeightPx) {
                this.spacerHeightPx = desiredSpacer;
                ViewGroup.LayoutParams topLp = this.topSpacer.getLayoutParams();
                topLp.height = desiredSpacer;
                this.topSpacer.setLayoutParams(topLp);

                ViewGroup.LayoutParams botLp = this.bottomSpacer.getLayoutParams();
                botLp.height = desiredSpacer;
                this.bottomSpacer.setLayoutParams(botLp);

                this.scrollView.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!destroyed) {
                            scrollToIndexImmediate(currentIndex);
                        }
                    }
                });
            } else {
                updateScrollbarThumb(this.scrollView.getScrollY());
            }
        }

        private void updateLayoutGeometry() {
            int pipHeight = this.piphide.getHeight();
            if (pipHeight <= 0) {
                pipHeight = this.context.getResources().getDisplayMetrics().heightPixels;
            }
            boolean isTv = false;
            Object parent = this.piphide.getParent();
            if (parent instanceof View) {
                Object tag = ((View) parent).getTag();
                if ("television".equals(tag)) {
                    isTv = true;
                }
            }
            boolean fillerVisible = false;
            PlayerCustomLayoutBinding b = this.bindingRef.get();
            if (b != null && b.playerEpisodeFillerHolder != null) {
                fillerVisible = (b.playerEpisodeFillerHolder.getVisibility() == View.VISIBLE);
            }

            int btnTop;
            int btnRight;
            if (isTv) {
                btnTop = dp(this.context, 48);
                btnRight = dp(this.context, 32);
            } else if (fillerVisible) {
                btnTop = dp(this.context, 58);
                btnRight = dp(this.context, 16);
            } else {
                btnTop = dp(this.context, 18);
                btnRight = dp(this.context, 16);
            }

            int panelTop = btnTop + dp(this.context, 40);
            int maxAllowed = Math.max(dp(this.context, 160), pipHeight - panelTop - dp(this.context, 16));
            int panelHeight = Math.min(dp(this.context, 236), maxAllowed);

            if (btnTop != this.lastButtonTopMargin || btnRight != this.lastButtonRightMargin) {
                this.lastButtonTopMargin = btnTop;
                this.lastButtonRightMargin = btnRight;
                FrameLayout.LayoutParams btnLp = (FrameLayout.LayoutParams) this.speedButton.getLayoutParams();
                btnLp.topMargin = btnTop;
                btnLp.rightMargin = btnRight;
                this.speedButton.setLayoutParams(btnLp);
            }

            FrameLayout.LayoutParams panelLp = (FrameLayout.LayoutParams) this.miniPanel.getLayoutParams();
            if (panelLp.topMargin != panelTop || panelLp.rightMargin != btnRight || this.lastPanelHeight != panelHeight) {
                this.lastPanelHeight = panelHeight;
                panelLp.topMargin = panelTop;
                panelLp.rightMargin = btnRight;
                panelLp.height = panelHeight;
                this.miniPanel.setLayoutParams(panelLp);
            }
        }

        void syncVisibility(boolean isShowing, boolean isLocked, boolean immediate) {
            if (this.destroyed) {
                return;
            }
            updateLayoutGeometry();

            if (isLocked && this.panelOpen) {
                closePanel();
            }

            boolean shouldShowBtn = isShowing && !isLocked;
            if (this.buttonVisible == shouldShowBtn && !immediate) {
                return;
            }
            this.buttonVisible = shouldShowBtn;
            this.speedButton.animate().cancel();

            if (shouldShowBtn) {
                this.speedButton.setVisibility(View.VISIBLE);
                if (immediate) {
                    this.speedButton.setAlpha(1.0f);
                } else {
                    this.speedButton.animate().alpha(1.0f).setDuration(140).start();
                }
            } else {
                if (immediate || isLocked) {
                    this.speedButton.setAlpha(0f);
                    this.speedButton.setVisibility(View.GONE);
                } else {
                    this.speedButton.animate().alpha(0f).setDuration(140)
                            .withEndAction(new Runnable() {
                                @Override
                                public void run() {
                                    if (!destroyed && !buttonVisible) {
                                        speedButton.setVisibility(View.GONE);
                                    }
                                }
                            }).start();
                }
            }
        }

        boolean isPanelOpen() {
            return this.panelOpen;
        }

        void openPanel() {
            if (this.destroyed || this.panelOpen) {
                return;
            }
            updateLayoutGeometry();
            this.panelOpen = true;
            updateButtonAppearance();

            this.miniPanel.animate().cancel();
            this.miniPanel.setVisibility(View.VISIBLE);
            this.miniPanel.setAlpha(0f);
            this.miniPanel.setTranslationY(-dp(this.context, 8));
            this.miniPanel.animate()
                    .alpha(1.0f)
                    .translationY(0f)
                    .setDuration(160)
                    .start();

            this.scrollView.post(new Runnable() {
                @Override
                public void run() {
                    if (!destroyed && panelOpen) {
                        int vh = scrollAreaFrame.getHeight();
                        if (vh > 0) {
                            ensureSpacersAndCenter(vh);
                        }
                        scrollToIndexImmediate(currentIndex);
                    }
                }
            });
        }

        void closePanel() {
            if (this.destroyed || !this.panelOpen) {
                return;
            }
            this.mainHandler.removeCallbacks(this.settleRunnable);
            this.mainHandler.removeCallbacks(this.clearProgrammaticRunnable);

            if (this.hasUncommittedDrag) {
                commitSpeedToPlayer(this.currentIndex);
            }

            this.panelOpen = false;
            updateButtonAppearance();

            this.miniPanel.animate().cancel();
            this.miniPanel.animate()
                    .alpha(0f)
                    .translationY(-dp(this.context, 6))
                    .setDuration(130)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            if (!destroyed && !panelOpen) {
                                miniPanel.setVisibility(View.GONE);
                            }
                        }
                    }).start();
        }

        void syncSpeedFromExternal(float speed) {
            if (this.destroyed || this.isUpdatingFromHelper || speed <= 0f) {
                return;
            }
            int idx = indexFromSpeed(speed);
            if (idx != this.currentIndex || !this.speedButton.getText().toString().endsWith("x")) {
                this.currentIndex = idx;
                refreshLabelsAndHighlight();
                if (this.panelOpen && !this.isTouchingScroll) {
                    scrollToIndexImmediate(idx);
                }
            }
        }

        private void jumpToIndex(int idx, boolean smooth) {
            int clamped = Math.max(0, Math.min(ITEM_COUNT - 1, idx));
            this.mainHandler.removeCallbacks(this.settleRunnable);
            this.mainHandler.removeCallbacks(this.clearProgrammaticRunnable);
            setCurrentIndex(clamped, true);

            int targetY = clamped * this.itemHeightPx;
            if (smooth) {
                this.isProgrammaticScroll = true;
                this.programmaticTargetScrollY = targetY;
                this.scrollView.smoothScrollTo(0, targetY);
                scheduleClearProgrammaticScroll(260);
            } else {
                scrollToIndexImmediate(clamped);
            }
        }

        private void scrollToIndexImmediate(int idx) {
            int targetY = Math.max(0, Math.min(ITEM_COUNT - 1, idx)) * this.itemHeightPx;
            this.isProgrammaticScroll = true;
            this.programmaticTargetScrollY = targetY;
            this.scrollView.scrollTo(0, targetY);
            updateScrollbarThumb(targetY);
            this.scrollView.post(this.clearProgrammaticRunnable);
        }

        private void scheduleClearProgrammaticScroll(long delayMs) {
            this.mainHandler.removeCallbacks(this.clearProgrammaticRunnable);
            this.mainHandler.postDelayed(this.clearProgrammaticRunnable, delayMs);
        }

        private void scheduleSettleCheck() {
            this.mainHandler.removeCallbacks(this.settleRunnable);
            this.mainHandler.postDelayed(this.settleRunnable, 120);
        }

        private int indexFromScrollY(int scrollY) {
            if (this.itemHeightPx <= 0) {
                return DEFAULT_INDEX;
            }
            int idx = Math.round(scrollY / (float) this.itemHeightPx);
            return Math.max(0, Math.min(ITEM_COUNT - 1, idx));
        }

        private void setCurrentIndex(int idx, boolean commit) {
            boolean changed = (idx != this.currentIndex);
            this.currentIndex = idx;
            float newSpeed = speedFromIndex(idx);

            if (changed) {
                refreshLabelsAndHighlight();
            }

            if (commit) {
                if (changed || this.hasUncommittedDrag) {
                    commitSpeedToPlayer(idx);
                }
            } else if (changed) {
                this.hasUncommittedDrag = true;
                applyLivePlayerSpeed(newSpeed);
            }
        }

        private void applyLivePlayerSpeed(float speed) {
            FullScreenPlayer p = this.playerRef.get();
            if (p == null) {
                return;
            }
            try {
                IPlayer ip = p.getPlayer();
                if (ip != null) {
                    ip.setPlaybackSpeed(speed);
                }
            } catch (Throwable ignored) {
            }
        }

        private void commitSpeedToPlayer(int idx) {
            this.hasUncommittedDrag = false;
            FullScreenPlayer p = this.playerRef.get();
            if (p == null) {
                return;
            }
            float speed = speedFromIndex(idx);
            this.isUpdatingFromHelper = true;
            try {
                p.setSpeedFromMiniPanel(speed);
            } catch (Throwable ignored) {
                applyLivePlayerSpeed(speed);
            } finally {
                this.isUpdatingFromHelper = false;
            }
        }

        private void refreshLabelsAndHighlight() {
            float speed = speedFromIndex(this.currentIndex);
            this.speedButton.setText(formatButtonLabel(speed));
            this.headerSpeedText.setText(formatListLabel(this.currentIndex));
            this.headerSpeedText.setTextColor(this.currentIndex == DEFAULT_INDEX ? Color.WHITE : this.accentColor);
            updateButtonAppearance();

            for (int i = 0; i < ITEM_COUNT; i++) {
                TextView tv = this.itemViews[i];
                if (tv == null) {
                    continue;
                }
                if (i == this.currentIndex) {
                    tv.setTextColor(Color.WHITE);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                    tv.setTypeface(Typeface.DEFAULT_BOLD);
                } else {
                    int h = MIN_HUNDREDTHS + i * STEP_HUNDREDTHS;
                    boolean major = (h % 25 == 0);
                    tv.setTextColor(major ? 0xCCFFFFFF : 0x77CCCCCC);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, major ? 13 : 12);
                    tv.setTypeface(major ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                }
            }
        }

        private void updateButtonAppearance() {
            boolean active = this.panelOpen || (this.currentIndex != DEFAULT_INDEX);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(this.panelOpen ? withAlpha(this.accentColor, 0xCC) : 0xAA10141B);
            bg.setCornerRadius(dp(this.context, 17));
            bg.setStroke(dp(this.context, 1), active ? withAlpha(this.accentColor, 0xEE) : 0x66FFFFFF);
            this.speedButton.setBackground(bg);
        }

        private void updateScrollbarThumb(int scrollY) {
            int trackH = this.scrollbarTrack.getHeight();
            if (trackH <= this.thumbHeightPx) {
                return;
            }
            int maxScrollY = (ITEM_COUNT - 1) * this.itemHeightPx;
            if (maxScrollY <= 0) {
                this.scrollbarThumb.setTranslationY(0f);
                return;
            }
            float fraction = Math.max(0f, Math.min(1f, scrollY / (float) maxScrollY));
            this.scrollbarThumb.setTranslationY(fraction * (trackH - this.thumbHeightPx));
        }

        void destroy() {
            if (this.destroyed) {
                return;
            }
            if (this.hasUncommittedDrag) {
                commitSpeedToPlayer(this.currentIndex);
            }
            this.destroyed = true;
            this.mainHandler.removeCallbacksAndMessages(null);
            try {
                this.piphide.removeOnLayoutChangeListener(this.layoutChangeListener);
            } catch (Throwable ignored) {
            }
            try {
                this.piphide.removeView(this.speedButton);
                this.piphide.removeView(this.miniPanel);
            } catch (Throwable ignored) {
            }
        }

        private final class SpeedScrollView extends ScrollView {
            SpeedScrollView(Context context) {
                super(context);
            }

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    isTouchingScroll = true;
                    isProgrammaticScroll = false;
                    mainHandler.removeCallbacks(clearProgrammaticRunnable);
                    mainHandler.removeCallbacks(settleRunnable);
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    isTouchingScroll = false;
                    lastCheckedScrollY = getScrollY();
                    scheduleSettleCheck();
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                    isTouchingScroll = true;
                    isProgrammaticScroll = false;
                    mainHandler.removeCallbacks(clearProgrammaticRunnable);
                    mainHandler.removeCallbacks(settleRunnable);
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    isTouchingScroll = false;
                    lastCheckedScrollY = getScrollY();
                    scheduleSettleCheck();
                }
                return super.onTouchEvent(ev);
            }

            @Override
            protected void onScrollChanged(int l, int t, int oldl, int oldt) {
                super.onScrollChanged(l, t, oldl, oldt);
                if (destroyed) {
                    return;
                }
                updateScrollbarThumb(t);
                if (isProgrammaticScroll) {
                    if (Math.abs(t - programmaticTargetScrollY) <= 1) {
                        isProgrammaticScroll = false;
                    }
                    return;
                }
                int idx = indexFromScrollY(t);
                setCurrentIndex(idx, false);
                if (!isTouchingScroll) {
                    lastCheckedScrollY = t;
                    scheduleSettleCheck();
                }
            }
        }
    }
}
