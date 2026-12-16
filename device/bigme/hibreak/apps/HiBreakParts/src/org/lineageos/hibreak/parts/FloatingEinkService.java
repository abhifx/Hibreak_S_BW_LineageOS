/*
 * SPDX-License-Identifier: Apache-2.0
 */
package org.lineageos.hibreak.parts;

import android.app.ActivityTaskManager;
import android.app.KeyguardManager;
import android.app.TaskStackListener;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Native system-uid Floating E-ink Center overlay & optional draggable 'E' bubble.
 * Opens from the EinkCenter QS tile, the Extra Side Button (Double-press by default),
 * Settings, or tapping the floating 'E' bubble. Crisp two-tone e-ink aesthetics:
 * pure #FEFEFE paper, #000000 ink, hairline/2dp borders, zero shadows or animations.
 */
final class FloatingEinkService {
    private static final String TAG = "HiBreakFloatingEink";
    private static final int PAPER = 0xFFFEFEFE;
    private static final int INK = 0xFF000000;
    private static final int MUTED = 0xFF4A4A4A;
    private static final int SUBTLE_FILL = 0xFFEBEBEB;
    private static final long LIGHT_WRITE_MS = 60;

    private static FloatingEinkService sInstance;

    private final Context mContext;
    private final ContentResolver mResolver;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final WindowManager mWm;

    private View mBubble;
    private WindowManager.LayoutParams mBubbleParams;
    private TextView mBubbleBadge;

    private View mPanel;
    private TextView mPanelSubtitle;
    private TextView mResetAutoBtn;
    private LinearLayout mFastPill;
    private TextView mFastTitle;
    private TextView mFastSub;
    private LinearLayout mReadingPill;
    private TextView mReadingTitle;
    private TextView mReadingSub;
    private TextView mInvertBtn;
    private TextView mAutoBtn;
    private TextView mPowerBtn;
    private SeekBar mColdBar;
    private SeekBar mWarmBar;
    private TextView mColdValue;
    private TextView mWarmValue;
    private Switch mBubbleSwitch;
    private final Map<String, TextView> mSpeedPills = new LinkedHashMap<>();

    private String mTopPackage;
    private boolean mDraggingLight;
    private int mPendingCold = -1;
    private int mPendingWarm = -1;
    private long mLastLightWrite;
    private final Runnable mFlushLights = this::flushLights;
    private final Runnable mRefreshUi = this::refreshUi;

    private FloatingEinkService(Context context) {
        mContext = context.getApplicationContext();
        mResolver = mContext.getContentResolver();
        mWm = mContext.getSystemService(WindowManager.class);
    }

    static synchronized void start(Context context) {
        if (sInstance != null) return;
        sInstance = new FloatingEinkService(context);
        sInstance.init();
    }

    static void openPanel(Context context) {
        start(context);
        sInstance.mHandler.post(() -> sInstance.showPanel());
    }

    static void togglePanel(Context context) {
        start(context);
        sInstance.mHandler.post(() -> {
            if (sInstance.mPanel != null && sInstance.mPanel.isAttachedToWindow()) {
                sInstance.hidePanel();
            } else {
                sInstance.showPanel();
            }
        });
    }

    private void init() {
        mResolver.registerContentObserver(Settings.System.getUriFor(Keys.EINK_PANEL_TRIGGER),
                false, new ContentObserver(mHandler) {
                    @Override
                    public void onChange(boolean selfChange) {
                        togglePanel(mContext);
                    }
                });

        ContentObserver stateObserver = new ContentObserver(mHandler) {
            @Override
            public void onChange(boolean selfChange) {
                mHandler.removeCallbacks(mRefreshUi);
                mHandler.post(mRefreshUi);
            }
        };
        for (String key : new String[] {
                Keys.BUBBLE_ENABLED,
                Keys.EINK_PROFILE,
                Keys.EINK_APP_PROFILES,
                Keys.EINK_SPEED_MODE,
                Keys.FRONTLIGHT_ENABLED,
                Keys.FRONTLIGHT_COLD,
                Keys.FRONTLIGHT_WARM,
                Settings.System.SCREEN_BRIGHTNESS_MODE
        }) {
            mResolver.registerContentObserver(Settings.System.getUriFor(key), false, stateObserver);
        }

        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        mContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    hidePanel();
                    removeBubble();
                } else {
                    updateTopPackage();
                    refreshUi();
                }
            }
        }, filter, null, mHandler, Context.RECEIVER_NOT_EXPORTED);

        try {
            ActivityTaskManager.getService().registerTaskStackListener(new TaskStackListener() {
                @Override
                public void onTaskStackChanged() {
                    mHandler.post(() -> updateTopPackage());
                }
            });
        } catch (RemoteException e) {
            Log.w(TAG, "registerTaskStackListener failed", e);
        }

        updateTopPackage();
        refreshUi();
    }

    private void updateTopPackage() {
        try {
            ActivityTaskManager.RootTaskInfo info =
                    ActivityTaskManager.getService().getFocusedRootTaskInfo();
            String pkg = (info != null && info.topActivity != null)
                    ? info.topActivity.getPackageName() : null;
            if (!TextUtils.equals(pkg, mTopPackage)) {
                mTopPackage = pkg;
                refreshUi();
            }
        } catch (RemoteException ignored) {
        }
    }

    private boolean isTargetApp(String pkg) {
        return pkg != null && !pkg.isEmpty()
                && !pkg.equals(mContext.getPackageName())
                && !pkg.equals("com.android.systemui")
                && !pkg.equals("android");
    }

    private String appLabel(String pkg) {
        if (!isTargetApp(pkg)) return "System";
        try {
            PackageManager pm = mContext.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private boolean isInteractiveUnlocked() {
        PowerManager pm = mContext.getSystemService(PowerManager.class);
        KeyguardManager km = mContext.getSystemService(KeyguardManager.class);
        return pm != null && pm.isInteractive() && (km == null || !km.isKeyguardLocked());
    }

    private void refreshUi() {
        boolean bubbleOn = Settings.System.getInt(mResolver, Keys.BUBBLE_ENABLED, 0) != 0;
        if (bubbleOn && isInteractiveUnlocked()) {
            showBubble();
        } else {
            removeBubble();
            if (!isInteractiveUnlocked()) hidePanel();
        }
        updateBubbleState();
        updatePanelState();
    }

    // ------------------------------------------------------------------ Floating 'E' Bubble

    private void showBubble() {
        if (mWm == null || (mBubble != null && mBubble.isAttachedToWindow())) return;
        Rect bounds = currentBounds();
        int size = dp(48);
        int defX = Math.max(0, bounds.width() - size - dp(12));
        int defY = Math.round(bounds.height() * 0.42f);
        int x = clamp(Settings.System.getInt(mResolver, Keys.BUBBLE_X, defX),
                0, Math.max(0, bounds.width() - size));
        int y = clamp(Settings.System.getInt(mResolver, Keys.BUBBLE_Y, defY),
                0, Math.max(0, bounds.height() - size));

        LinearLayout circle = new LinearLayout(mContext);
        circle.setOrientation(LinearLayout.VERTICAL);
        circle.setGravity(Gravity.CENTER);
        circle.setBackground(box(INK, PAPER, dp(2), size / 2));

        TextView letter = new TextView(mContext);
        letter.setText("E");
        letter.setTextColor(PAPER);
        letter.setTextSize(19);
        letter.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        letter.setIncludeFontPadding(false);
        letter.setGravity(Gravity.CENTER);

        mBubbleBadge = new TextView(mContext);
        mBubbleBadge.setTextColor(PAPER);
        mBubbleBadge.setTextSize(9);
        mBubbleBadge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        mBubbleBadge.setIncludeFontPadding(false);
        mBubbleBadge.setGravity(Gravity.CENTER);

        circle.addView(letter);
        circle.addView(mBubbleBadge);
        circle.setOnClickListener(v -> togglePanel(mContext));
        circle.setOnTouchListener(new BubbleTouchListener(circle, size));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = x;
        lp.y = y;
        lp.windowAnimations = 0;
        lp.setTitle("HiBreakEinkBubble");
        lp.setFitInsetsTypes(0);

        try {
            mWm.addView(circle, lp);
            mBubble = circle;
            mBubbleParams = lp;
            updateBubbleState();
        } catch (RuntimeException e) {
            Log.w(TAG, "addView bubble failed", e);
        }
    }

    private void removeBubble() {
        if (mBubble == null || mWm == null) return;
        try {
            if (mBubble.isAttachedToWindow()) mWm.removeViewImmediate(mBubble);
        } catch (RuntimeException ignored) {
        }
        mBubble = null;
        mBubbleParams = null;
        mBubbleBadge = null;
    }

    private void updateBubbleState() {
        if (mBubbleBadge == null) return;
        int eff = Eink.profileFor(Eink.getAppProfiles(mResolver), mTopPackage,
                Eink.getProfile(mResolver));
        mBubbleBadge.setText(eff == Eink.PROFILE_READING ? "READ"
                : eff == Eink.APP_INVERTED ? "INV" : "FAST");
    }

    private final class BubbleTouchListener implements View.OnTouchListener {
        private final View mView;
        private final int mSize;
        private float mDownX;
        private float mDownY;
        private int mStartX;
        private int mStartY;
        private boolean mDragging;
        private boolean mLongFired;
        private final Runnable mLongPress = () -> {
            if (!mDragging && !mLongFired) {
                mLongFired = true;
                openSettings(null);
            }
        };

        BubbleTouchListener(View view, int size) {
            mView = view;
            mSize = size;
        }

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            if (mBubbleParams == null) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDownX = event.getRawX();
                    mDownY = event.getRawY();
                    mStartX = mBubbleParams.x;
                    mStartY = mBubbleParams.y;
                    mDragging = false;
                    mLongFired = false;
                    mHandler.postDelayed(mLongPress, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - mDownX;
                    float dy = event.getRawY() - mDownY;
                    if (!mDragging && Math.hypot(dx, dy)
                            > ViewConfiguration.get(mContext).getScaledTouchSlop()) {
                        mDragging = true;
                        mHandler.removeCallbacks(mLongPress);
                    }
                    if (mDragging) {
                        Rect bounds = currentBounds();
                        mBubbleParams.x = clamp(mStartX + Math.round(dx),
                                0, Math.max(0, bounds.width() - mSize));
                        mBubbleParams.y = clamp(mStartY + Math.round(dy),
                                0, Math.max(0, bounds.height() - mSize));
                        try {
                            mWm.updateViewLayout(mView, mBubbleParams);
                        } catch (RuntimeException ignored) {
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    mHandler.removeCallbacks(mLongPress);
                    if (mDragging) {
                        Settings.System.putInt(mResolver, Keys.BUBBLE_X, mBubbleParams.x);
                        Settings.System.putInt(mResolver, Keys.BUBBLE_Y, mBubbleParams.y);
                    } else if (!mLongFired) {
                        v.performClick();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    mHandler.removeCallbacks(mLongPress);
                    return true;
                default:
                    return false;
            }
        }
    }

    // ------------------------------------------------------------------ Floating E-ink Center

    private void showPanel() {
        if (mWm == null || !isInteractiveUnlocked()) return;
        if (mPanel != null && mPanel.isAttachedToWindow()) {
            updatePanelState();
            return;
        }
        updateTopPackage();

        Rect bounds = currentBounds();
        int width = Math.min(dp(344), Math.max(dp(280), bounds.width() - dp(24)));
        int maxH = Math.max(dp(240), bounds.height() - dp(48));

        LinearLayout card = new LinearLayout(mContext) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP) {
                    hidePanel();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(box(PAPER, INK, dp(2), dp(16)));
        card.setFocusableInTouchMode(true);
        card.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                hidePanel();
                return true;
            }
            return false;
        });

        // Header
        LinearLayout header = new LinearLayout(mContext);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(mContext);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = label("E-ink Center", 18, INK, true);
        mPanelSubtitle = label("", 12, MUTED, false);
        mPanelSubtitle.setPadding(0, dp(2), 0, 0);
        mPanelSubtitle.setSingleLine(true);
        mPanelSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(title);
        titleCol.addView(mPanelSubtitle);
        header.addView(titleCol, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView settingsBtn = pillButton("Settings", 12, false, () -> openSettings(null));
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        setLp.setMarginEnd(dp(8));
        header.addView(settingsBtn, setLp);

        TextView closeBtn = new TextView(mContext);
        closeBtn.setText("×");
        closeBtn.setTextSize(19);
        closeBtn.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        closeBtn.setTextColor(INK);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setBackground(box(PAPER, INK, Math.max(1, dp(1)), dp(17)));
        closeBtn.setOnClickListener(v -> hidePanel());
        header.addView(closeBtn, new LinearLayout.LayoutParams(dp(34), dp(34)));

        card.addView(header);
        card.addView(divider(dp(10), dp(10)));

        // Scrollable content area for safe fit on any font scale
        ScrollView scroll = new ScrollView(mContext) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int capped = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST);
                super.onMeasure(widthMeasureSpec, capped);
            }
        };
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout body = new LinearLayout(mContext);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Section 1: Display Mode
        LinearLayout modeHeader = new LinearLayout(mContext);
        modeHeader.setOrientation(LinearLayout.HORIZONTAL);
        modeHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView modeHeading = label("DISPLAY MODE", 11, MUTED, true);
        modeHeading.setLetterSpacing(0.08f);
        modeHeader.addView(modeHeading, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mResetAutoBtn = label("Reset to Auto", 11, INK, true);
        mResetAutoBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        mResetAutoBtn.setBackground(box(PAPER, INK, Math.max(1, dp(1)), dp(10)));
        mResetAutoBtn.setOnClickListener(v -> resetAppProfile());
        modeHeader.addView(mResetAutoBtn);
        body.addView(modeHeader);

        LinearLayout row1 = new LinearLayout(mContext);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(8), 0, dp(8));

        mFastTitle = label("Fast", 15, INK, true);
        mFastSub = label("Everyday · Smooth", 11, MUTED, false);
        mFastPill = modeCard(mFastTitle, mFastSub, () -> applyProfileChoice(Eink.PROFILE_DEFAULT));
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(56), 1f);
        p1.setMarginEnd(dp(4));
        row1.addView(mFastPill, p1);

        mReadingTitle = label("Reading", 15, INK, true);
        mReadingSub = label("Crisp · Clean text", 11, MUTED, false);
        mReadingPill = modeCard(mReadingTitle, mReadingSub,
                () -> applyProfileChoice(Eink.PROFILE_READING));
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, dp(56), 1f);
        p2.setMarginStart(dp(4));
        row1.addView(mReadingPill, p2);
        body.addView(row1);

        LinearLayout row2 = new LinearLayout(mContext);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        mInvertBtn = pillButton("Invert Dark App", 13, false, this::toggleInvertApp);
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        p3.setMarginEnd(dp(4));
        row2.addView(mInvertBtn, p3);

        TextView clearBtn = pillButton("Clear Ghosting", 13, true, () -> {
            hidePanel();
            mHandler.postDelayed(Eink::fullRefresh, 150);
        });
        LinearLayout.LayoutParams p4 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        p4.setMarginStart(dp(4));
        row2.addView(clearBtn, p4);
        body.addView(row2);

        // Section 1b: all composer speed modes. Auto follows the per-app profiles; any other
        // pick overrides them until Auto is selected again.
        LinearLayout speedHeader = new LinearLayout(mContext);
        speedHeader.setOrientation(LinearLayout.HORIZONTAL);
        speedHeader.setGravity(Gravity.CENTER_VERTICAL);
        speedHeader.setPadding(0, dp(10), 0, 0);
        TextView speedHeading = label("SPEED MODE", 11, MUTED, true);
        speedHeading.setLetterSpacing(0.08f);
        speedHeader.addView(speedHeading, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        speedHeader.addView(label("advanced", 11, MUTED, false));
        body.addView(speedHeader);

        LinearLayout speedRow1 = new LinearLayout(mContext);
        speedRow1.setOrientation(LinearLayout.HORIZONTAL);
        addSpeedPill(speedRow1, "Auto", Eink.SPEED_AUTO);
        addSpeedPill(speedRow1, "A2", Eink.SPEED_A2);
        addSpeedPill(speedRow1, "Hyper", Eink.SPEED_HYPER);
        addSpeedPill(speedRow1, "Extreme", Eink.SPEED_EXTREME);
        body.addView(speedRow1);

        LinearLayout speedRow2 = new LinearLayout(mContext);
        speedRow2.setOrientation(LinearLayout.HORIZONTAL);
        addSpeedPill(speedRow2, "Fast", Eink.SPEED_FAST);
        addSpeedPill(speedRow2, "HD 256", Eink.SPEED_HD256);
        addSpeedPill(speedRow2, "Regal", Eink.SPEED_REGAL);
        body.addView(speedRow2);

        body.addView(divider(dp(12), dp(10)));

        // Section 2: Front Light (Cold + Warm + Auto + Light)
        LinearLayout lightHeader = new LinearLayout(mContext);
        lightHeader.setOrientation(LinearLayout.HORIZONTAL);
        lightHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView lightHeading = label("FRONT LIGHT", 11, MUTED, true);
        lightHeading.setLetterSpacing(0.08f);
        lightHeader.addView(lightHeading, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mAutoBtn = pillButton("Auto", 11, false, this::toggleAutoLight);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        aLp.setMarginEnd(dp(6));
        lightHeader.addView(mAutoBtn, aLp);

        mPowerBtn = pillButton("Light", 11, false, this::toggleFrontLight);
        lightHeader.addView(mPowerBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
        body.addView(lightHeader);

        mColdValue = label("", 12, INK, true);
        mColdBar = buildSliderRow(body, "Cold", mColdValue, true);

        mWarmValue = label("", 12, INK, true);
        mWarmBar = buildSliderRow(body, "Warm", mWarmValue, false);

        body.addView(divider(dp(10), dp(10)));

        // Section 3: Quick Settings Navigation
        LinearLayout quickRow = new LinearLayout(mContext);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView appsBtn = pillButton("App Modes", 12, false,
                () -> openSettings(AppModesFragment.class.getName()));
        LinearLayout.LayoutParams q1 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        q1.setMarginEnd(dp(4));
        quickRow.addView(appsBtn, q1);

        TextView keyBtn = pillButton("Side Key", 12, false,
                () -> openSettings(ButtonSettingsFragment.class.getName()));
        LinearLayout.LayoutParams q2 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        q2.setMarginStart(dp(2));
        q2.setMarginEnd(dp(2));
        quickRow.addView(keyBtn, q2);

        TextView sleepBtn = pillButton("Sleep Photo", 12, false,
                () -> openSettings(SleepScreenFragment.class.getName()));
        LinearLayout.LayoutParams q3 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        q3.setMarginStart(dp(4));
        quickRow.addView(sleepBtn, q3);
        body.addView(quickRow);

        // Floating E button toggle
        LinearLayout bubbleRow = new LinearLayout(mContext);
        bubbleRow.setOrientation(LinearLayout.HORIZONTAL);
        bubbleRow.setGravity(Gravity.CENTER_VERTICAL);
        bubbleRow.setPadding(0, dp(10), 0, 0);
        TextView bubbleLbl = label("Floating 'E' button", 13, INK, false);
        bubbleRow.addView(bubbleLbl, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mBubbleSwitch = new Switch(mContext);
        mBubbleSwitch.setThumbTintList(ColorStateList.valueOf(PAPER));
        mBubbleSwitch.setTrackTintList(ColorStateList.valueOf(INK));
        mBubbleSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (Boolean.TRUE.equals(btn.getTag())) return;
            Settings.System.putInt(mResolver, Keys.BUBBLE_ENABLED, checked ? 1 : 0);
        });
        bubbleRow.addView(mBubbleSwitch);
        body.addView(bubbleRow);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                width, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
        lp.y = dp(64);
        lp.windowAnimations = 0;
        lp.setTitle("HiBreakEinkPanel");

        try {
            mWm.addView(card, lp);
            mPanel = card;
            card.requestFocus();
            updatePanelState();
        } catch (RuntimeException e) {
            Log.w(TAG, "addView panel failed", e);
        }
    }

    private void hidePanel() {
        flushLightsNow();
        if (mPanel == null || mWm == null) return;
        try {
            if (mPanel.isAttachedToWindow()) mWm.removeViewImmediate(mPanel);
        } catch (RuntimeException ignored) {
        }
        mPanel = null;
        mPanelSubtitle = null;
        mResetAutoBtn = null;
        mFastPill = null;
        mReadingPill = null;
        mInvertBtn = null;
        mAutoBtn = null;
        mPowerBtn = null;
        mColdBar = null;
        mWarmBar = null;
        mColdValue = null;
        mWarmValue = null;
        mBubbleSwitch = null;
        mSpeedPills.clear();
    }

    private SeekBar buildSliderRow(LinearLayout parent, String title, TextView valueView,
            boolean isCold) {
        LinearLayout row = new LinearLayout(mContext);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(2));

        TextView lbl = label(title, 13, INK, true);
        row.addView(lbl, new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));

        SeekBar bar = new SeekBar(mContext);
        bar.setMax(100);
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        bar.setSplitTrack(false);
        bar.setProgressDrawable(einkTrackDrawable());
        bar.setThumb(einkThumbDrawable());
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                valueView.setText(progress + "%");
                if (progress > 0 && Settings.System.getInt(mResolver, Keys.FRONTLIGHT_ENABLED, 1) == 0) {
                    Settings.System.putInt(mResolver, Keys.FRONTLIGHT_ENABLED, 1);
                }
                scheduleLightWrite(isCold, progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                mDraggingLight = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                flushLightsNow();
                mDraggingLight = false;
                updatePanelState();
            }
        });
        row.addView(bar, new LinearLayout.LayoutParams(0, dp(36), 1f));

        valueView.setGravity(Gravity.END);
        row.addView(valueView, new LinearLayout.LayoutParams(
                dp(40), ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(row);
        return bar;
    }

    private void scheduleLightWrite(boolean isCold, int val) {
        int clamped = Math.max(0, Math.min(100, val));
        if (isCold) mPendingCold = clamped;
        else mPendingWarm = clamped;
        long wait = mLastLightWrite + LIGHT_WRITE_MS - SystemClock.uptimeMillis();
        mHandler.removeCallbacks(mFlushLights);
        if (wait <= 0) {
            flushLights();
        } else {
            mHandler.postDelayed(mFlushLights, wait);
        }
    }

    private void flushLightsNow() {
        mHandler.removeCallbacks(mFlushLights);
        flushLights();
    }

    private void flushLights() {
        boolean wrote = false;
        if (mPendingCold >= 0) {
            Settings.System.putInt(mResolver, Keys.FRONTLIGHT_COLD, mPendingCold);
            mPendingCold = -1;
            wrote = true;
        }
        if (mPendingWarm >= 0) {
            Settings.System.putInt(mResolver, Keys.FRONTLIGHT_WARM, mPendingWarm);
            mPendingWarm = -1;
            wrote = true;
        }
        if (wrote) mLastLightWrite = SystemClock.uptimeMillis();
    }

    private void applyProfileChoice(int profile) {
        // Choosing a profile means leaving any advanced speed-mode override.
        Settings.System.putString(mResolver, Keys.EINK_SPEED_MODE, Eink.SPEED_AUTO);
        if (isTargetApp(mTopPackage)) {
            Map<String, Integer> map = Eink.getAppProfiles(mResolver);
            map.put(mTopPackage, profile);
            Eink.putAppProfiles(mResolver, map);
        } else {
            Eink.setProfile(mResolver, profile);
        }
        updatePanelState();
    }

    private void toggleInvertApp() {
        if (!isTargetApp(mTopPackage)) {
            applyProfileChoice(Eink.PROFILE_DEFAULT);
            return;
        }
        Map<String, Integer> map = Eink.getAppProfiles(mResolver);
        Integer own = map.get(mTopPackage);
        if (own != null && own == Eink.APP_INVERTED) {
            map.remove(mTopPackage);
        } else {
            map.put(mTopPackage, Eink.APP_INVERTED);
        }
        Eink.putAppProfiles(mResolver, map);
        updatePanelState();
    }

    private void resetAppProfile() {
        if (!isTargetApp(mTopPackage)) return;
        Map<String, Integer> map = Eink.getAppProfiles(mResolver);
        map.remove(mTopPackage);
        Eink.putAppProfiles(mResolver, map);
        updatePanelState();
    }

    private void toggleFrontLight() {
        boolean on = Settings.System.getInt(mResolver, Keys.FRONTLIGHT_ENABLED, 1) != 0;
        Settings.System.putInt(mResolver, Keys.FRONTLIGHT_ENABLED, on ? 0 : 1);
    }

    private void toggleAutoLight() {
        boolean auto = Settings.System.getInt(mResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        Settings.System.putInt(mResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                auto ? Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                        : Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
    }

    private void openSettings(String fragmentClass) {
        hidePanel();
        Intent intent = new Intent(mContext, SettingsActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (fragmentClass != null) {
            intent.putExtra(SettingsActivity.EXTRA_FRAGMENT, fragmentClass);
        }
        mContext.startActivity(intent);
    }

    private void updatePanelState() {
        if (mPanel == null || !mPanel.isAttachedToWindow()) return;

        Map<String, Integer> map = Eink.getAppProfiles(mResolver);
        int global = Eink.getProfile(mResolver);
        boolean hasTarget = isTargetApp(mTopPackage);
        Integer own = hasTarget ? map.get(mTopPackage) : null;
        int eff = Eink.profileFor(map, mTopPackage, global);

        String speedKey = Settings.System.getString(mResolver, Keys.EINK_SPEED_MODE);
        String manual = Eink.speedModeLabel(speedKey);
        String modeText = manual != null ? manual
                : eff == Eink.PROFILE_READING ? "Reading"
                : eff == Eink.APP_INVERTED ? "Inverted" : "Fast";
        String scope = hasTarget ? appLabel(mTopPackage) : "Global";
        String tag = manual != null ? "Manual"
                : (hasTarget && own != null) ? "Custom"
                : (hasTarget && Eink.READING_APPS.contains(mTopPackage)) ? "Reader" : "Auto";
        mPanelSubtitle.setText(scope + " · " + modeText + " (" + tag + ")");

        mResetAutoBtn.setVisibility(hasTarget && own != null ? View.VISIBLE : View.GONE);

        boolean fastSelected = eff == Eink.PROFILE_DEFAULT;
        boolean readingSelected = eff == Eink.PROFILE_READING;
        boolean invertedSelected = eff == Eink.APP_INVERTED;

        styleModeCard(mFastPill, mFastTitle, mFastSub, fastSelected);
        styleModeCard(mReadingPill, mReadingTitle, mReadingSub, readingSelected);
        stylePill(mInvertBtn, invertedSelected);
        mInvertBtn.setVisibility(hasTarget ? View.VISIBLE : View.GONE);

        String speed = speedKey != null ? speedKey : Eink.SPEED_AUTO;
        for (Map.Entry<String, TextView> e : mSpeedPills.entrySet()) {
            stylePill(e.getValue(), e.getKey().equals(speed));
        }

        boolean lightOn = Settings.System.getInt(mResolver, Keys.FRONTLIGHT_ENABLED, 1) != 0;
        boolean autoOn = Settings.System.getInt(mResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        stylePill(mAutoBtn, autoOn);
        mAutoBtn.setText(autoOn ? "Auto: On" : "Auto: Off");
        stylePill(mPowerBtn, lightOn);
        mPowerBtn.setText(lightOn ? "Light: On" : "Light: Off");

        if (!mDraggingLight) {
            int cold = FrontLightController.getCold(mContext);
            int warm = FrontLightController.getWarm(mContext);
            mColdBar.setProgress(cold);
            mWarmBar.setProgress(warm);
            mColdValue.setText(cold + "%");
            mWarmValue.setText(warm + "%");
        }

        boolean bubbleOn = Settings.System.getInt(mResolver, Keys.BUBBLE_ENABLED, 0) != 0;
        mBubbleSwitch.setTag(Boolean.TRUE);
        mBubbleSwitch.setChecked(bubbleOn);
        mBubbleSwitch.jumpDrawablesToCurrentState();
        mBubbleSwitch.setTag(Boolean.FALSE);
    }

    // ------------------------------------------------------------------ UI Helpers

    private Rect currentBounds() {
        if (mWm != null) {
            return mWm.getCurrentWindowMetrics().getBounds();
        }
        return new Rect(0, 0, 720, 1440);
    }

    private int dp(int value) {
        return Math.round(value * mContext.getResources().getDisplayMetrics().density);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private GradientDrawable box(int fill, int stroke, int strokePx, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(strokePx, stroke);
        d.setCornerRadius(radiusPx);
        return d;
    }

    private TextView label(String text, int sizeSp, int color, boolean bold) {
        TextView tv = new TextView(mContext);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private LinearLayout modeCard(TextView title, TextView sub, Runnable onClick) {
        LinearLayout card = new LinearLayout(mContext);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(8), dp(12), dp(8));
        card.addView(title);
        sub.setPadding(0, dp(2), 0, 0);
        card.addView(sub);
        card.setOnClickListener(v -> onClick.run());
        return card;
    }

    private void styleModeCard(LinearLayout card, TextView title, TextView sub, boolean selected) {
        card.setBackground(box(selected ? INK : PAPER, INK, dp(selected ? 2 : 1), dp(10)));
        title.setTextColor(selected ? PAPER : INK);
        sub.setTextColor(selected ? 0xFFDDDDDD : MUTED);
    }

    private TextView pillButton(String text, int sizeSp, boolean selected, Runnable onClick) {
        TextView tv = new TextView(mContext);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        tv.setIncludeFontPadding(false);
        stylePill(tv, selected);
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private void addSpeedPill(LinearLayout row, String text, String key) {
        TextView tv = pillButton(text, 11, false, () -> selectSpeedMode(key));
        mSpeedPills.put(key, tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        row.addView(tv, lp);
    }

    private void selectSpeedMode(String key) {
        Settings.System.putString(mResolver, Keys.EINK_SPEED_MODE, key);
        Eink.requestRepaint();
        updatePanelState();
    }

    private void stylePill(TextView tv, boolean selected) {
        tv.setBackground(box(selected ? INK : PAPER, INK, Math.max(1, dp(1)), dp(10)));
        tv.setTextColor(selected ? PAPER : INK);
    }

    private View divider(int topMarginPx, int bottomMarginPx) {
        View v = new View(mContext);
        v.setBackgroundColor(0xFFCCCCCC);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = topMarginPx;
        lp.bottomMargin = bottomMarginPx;
        v.setLayoutParams(lp);
        return v;
    }

    private Drawable einkTrackDrawable() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(SUBTLE_FILL);
        bg.setStroke(Math.max(1, dp(1)), INK);
        bg.setCornerRadius(dp(4));
        bg.setSize(-1, dp(8));

        GradientDrawable fg = new GradientDrawable();
        fg.setColor(INK);
        fg.setCornerRadius(dp(4));
        fg.setSize(-1, dp(8));

        ClipDrawable clip = new ClipDrawable(fg, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new Drawable[] {bg, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        return ld;
    }

    private Drawable einkThumbDrawable() {
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(INK);
        thumb.setStroke(dp(2), PAPER);
        thumb.setSize(dp(18), dp(18));
        return thumb;
    }
}
