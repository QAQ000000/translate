package app.lingualive.caption;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Exercises the production overlay with Android's real text layout and touch dispatch. */
final class OverlayRegressionProbe {
    static void run(Context context, Bundle results) throws Exception {
        Fixture fixture = new Fixture(context);
        fixture.firstStableUsesAvailableLines();
        fixture.reflowKeepsTheLatestEnd();
        fixture.narrowOriginalKeepsTheLatestEnd();
        fixture.multilineOriginalKeepsTheLatestEnd();
        fixture.identicalTextAdvancesCaptionIdentity();
        fixture.unlockSettlesPendingCaptionText();
        fixture.menuButtonsReceiveTouches();
        fixture.idleAppearanceUpdatesPreview();
        fixture.translationResetPreservesRecognitionPrefix();
        fixture.translationResetIsolatesLateCacheWrites();
        new Fixture(context).failedRemotePartialRestoresCommittedTranslation();
        new Fixture(context).supersededRemotePartialRestoresCommittedTranslation();
        freshGeometryIgnoresStalePreferences(context);
        windowVisibilityAndLockFlags(context);
        results.putInt("checks", 14);
    }

    private static void freshGeometryIgnoresStalePreferences(Context context) throws Exception {
        SharedPreferences preferences = context.getSharedPreferences(
                AppSettings.PREFS, Context.MODE_PRIVATE);
        String[] keys = {"overlay_width", "overlay_height", "overlay_x", "overlay_y"};
        boolean[] present = new boolean[keys.length];
        int[] previous = new int[keys.length];
        for (int i = 0; i < keys.length; i++) {
            present[i] = preferences.contains(keys[i]);
            previous[i] = preferences.getInt(keys[i], 0);
        }
        try {
            int width = Math.round(context.getResources().getDisplayMetrics().density * 260);
            SettingsBridge.putInt(context, "overlay_width", width);
            SettingsBridge.putInt(context, "overlay_height", -2);
            SettingsBridge.putInt(context, "overlay_x", 23);
            SettingsBridge.putInt(context, "overlay_y", 131);
            SharedPreferences stale = (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                        if ("getInt".equals(method.getName())
                                && args[0].toString().startsWith("overlay_")) {
                            return 1;
                        }
                        return method.invoke(preferences, args);
                    });
            Context staleContext = new ContextWrapper(context) {
                @Override
                public SharedPreferences getSharedPreferences(String name, int mode) {
                    return stale;
                }
            };
            OverlayWindow window = new OverlayWindow(staleContext,
                    context.getSystemService(WindowManager.class), new WindowEvents());
            WindowManager.LayoutParams params = window.layoutSnapshot();
            require(params.width == width, "Rebuilt overlay read stale width");
            require(params.height == -2, "Rebuilt overlay read stale height");
            require(params.x == 23, "Rebuilt overlay read stale x");
            require(params.y == 131, "Rebuilt overlay read stale y");
        } finally {
            SharedPreferences.Editor restore = preferences.edit();
            for (int i = 0; i < keys.length; i++) {
                if (present[i]) {
                    restore.putInt(keys[i], previous[i]);
                } else {
                    restore.remove(keys[i]);
                }
            }
            require(restore.commit(), "Could not restore overlay geometry");
        }
    }

    /** A real View tree with a recording WindowManager; never attaches a system overlay. */
    private static void windowVisibilityAndLockFlags(Context context) {
        WindowManager realManager = context.getSystemService(WindowManager.class);
        int[] operations = new int[3];
        WindowManager manager = (WindowManager) Proxy.newProxyInstance(
                WindowManager.class.getClassLoader(), new Class<?>[]{WindowManager.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "addView": operations[0]++; return null;
                        case "updateViewLayout": operations[1]++; return null;
                        case "removeView": operations[2]++; return null;
                        default: return method.invoke(realManager, args);
                    }
                });
        OverlayWindow window = new OverlayWindow(context, manager, new WindowEvents());
        window.setAppForeground(true);
        require((window.layoutSnapshot().flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0,
                "Foreground visibility did not set flags before attachment");
        require(window.show() && window.isAttached(), "Show did not attach the window");
        require(window.rootView().getVisibility() == View.INVISIBLE,
                "Foreground app did not hide the window");
        window.setAppForeground(false);
        require(window.rootView().getVisibility() == View.VISIBLE,
                "Background app did not restore the window");
        require((window.layoutSnapshot().flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0,
                "Unlocked window did not restore touch handling");
        window.setLocked(true);
        require((window.layoutSnapshot().flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0,
                "Locked window did not enable click-through");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            require(window.layoutSnapshot().alpha <= 0.8f, "Locked window obscures forwarded touches");
        }
        window.hide();
        window.hide();
        require(!window.isAttached() && operations[0] == 1 && operations[2] == 1,
                "Hide did not release exactly one window");
        require(operations[1] > 0, "State changes did not update the attached window");
        require(window.show() && operations[0] == 2, "Hidden window could not be shown again");
        window.hide();
    }

    private static class WindowEvents implements OverlayWindow.Listener {
        int closeRequests;
        int settingsRequests;
        int layoutChanges;

        @Override
        public void onCloseRequested() { closeRequests++; }

        @Override
        public void onSettingsRequested() { settingsRequests++; }

        @Override
        public void onLockChanged(boolean locked) { }

        @Override
        public void onCaptionLayoutChanged() { layoutChanges++; }

        @Override
        public void onWindowFailure(String message, RuntimeException error) {
            throw new AssertionError(message, error);
        }
    }

    private static final class Fixture extends WindowEvents {
        final Context context;
        final SubtitleOverlayService service = new SubtitleOverlayService();
        final OverlayWindow window;

        Fixture(Context context) throws Exception {
            this.context = context;
            Method attach = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
            attach.setAccessible(true);
            attach.invoke(service, context);
            set("preferences", context.getSharedPreferences(AppSettings.PREFS, Context.MODE_PRIVATE));
            set("mainHandler", new Handler(Looper.getMainLooper()));
            window = new OverlayWindow(context, context.getSystemService(WindowManager.class), this);
            set("overlayWindow", window);
            call("applyAppearanceIntent", new Class<?>[]{Intent.class},
                    new Intent().putExtra(SubtitleOverlayService.EXTRA_FONT_SIZE, 26));
        }

        @Override
        public void onCaptionLayoutChanged() {
            super.onCaptionLayoutChanged();
            try {
                call("reflowTranslationPage");
            } catch (Exception error) {
                throw new AssertionError("Service did not settle the resized caption page", error);
            }
        }

        void firstStableUsesAvailableLines() throws Exception {
            set("translationEnabled", true);
            window.setTranslation(true, "", "");
            resize(320, 360);
            TextView translation = translationView();
            require(translation.getMaxLines() == 1, "Expected the empty translation state");
            String candidate = "这是直接提交的第一条稳定译文，需要使用窗口已经提供的多行空间。";
            require(lines(translation, candidate) > 1, "Fixture must need multiple lines");
            require(window.translationFitsPage(candidate),
                    "First stable was measured against the empty state's single line");
        }

        void reflowKeepsTheLatestEnd() throws Exception {
            set("translationEnabled", true);
            String latest = repeat("这是完整的长译文，窗口缩小后仍须保留最新内容。", 12) + "最终句尾";
            set("committedTranslationText", latest);
            set("latestCommittedTranslationText", latest);
            set("lastTranslationText", latest);
            window.setTranslation(true, latest, "");
            int previousLayoutChanges = layoutChanges;
            resize(160, 200);
            String visible = get("lastTranslationText");
            require(visible.endsWith("最终句尾"), "Reflow hid the latest committed end");
            require(window.translationFitsPage(visible),
                    "Reflow left an overflowing committed page");
            require(translationView().getText().toString().equals(visible),
                    "Service settled a page without rendering it through the window");
            require(layoutChanges > previousLayoutChanges,
                    "Geometry change did not request Service reflow");
            resize(320, 360);
            require(((String) get("lastTranslationText")).endsWith("最终句尾"),
                    "Growing the overlay lost the latest end");
        }

        void narrowOriginalKeepsTheLatestEnd() throws Exception {
            set("translationEnabled", false);
            window.setTranslation(false, "", "");
            resize(160, 84);
            window.setAppearance(42, 0, Color.WHITE, false, true);
            window.setRecognitionText(repeat("旧字幕文字", 20) + "最终句尾");
            TextView source = subtitleView();
            require(source.getMaxLines() == 1, "Fixture must have one source line");
            require(source.getText().toString().endsWith("尾"), "Narrow source hid the latest end");
            require(lines(source, source.getText().toString()) <= 1,
                    "Narrow source still relies on END ellipsis");
        }

        void multilineOriginalKeepsTheLatestEnd() throws Exception {
            set("translationEnabled", false);
            window.setTranslation(false, "", "");
            window.setAppearance(26, 0, Color.WHITE, false, true);
            resize(220, 180);
            String original = repeat("前面已经说过的字幕内容", 20) + "最新识别句尾";
            window.setRecognitionText(10L, 1L, original);
            TextView source = subtitleView();
            require(source.getMaxLines() >= 2, "Fixture must have multiple source lines");
            require(lines(source, original) > source.getMaxLines(), "Fixture must overflow");
            String visible = source.getText().toString();
            require(visible.endsWith("最新识别句尾"), "Multiline source hid the latest end");
            require(lines(source, visible) <= source.getMaxLines(),
                    "Multiline source still relies on END ellipsis");
        }

        void identicalTextAdvancesCaptionIdentity() throws Exception {
            window.setRecognitionText(20L, 1L, "はい");
            window.setRecognitionText(21L, 7L, "はい");
            require(((Long) channelField("recognitionChannel", "currentUnitId")) == 21L,
                    "Repeated text kept the previous recognition unit");
            require(((Long) channelField("recognitionChannel", "currentVersion")) == 7L,
                    "Repeated text did not advance the recognition version");
            window.setTranslation(true, 30L, 1L, "好的", "");
            window.setTranslation(true, 31L, 8L, "好的", "");
            require(((Long) channelField("translationChannel", "currentUnitId")) == 31L,
                    "Repeated text kept the previous translation unit");
            require(((Long) channelField("translationChannel", "currentVersion")) == 8L,
                    "Repeated text did not advance the translation version");
        }

        void unlockSettlesPendingCaptionText() throws Exception {
            window.setRecognitionText(40L, 1L, "旧原文");
            window.setTranslation(true, 50L, 1L, "旧译文", "");
            // Arrange the exit-animation state: accepted text has not reached TextView yet.
            setChannelField("recognitionChannel", "latestText", "最新原文");
            setChannelField("recognitionChannel", "isAnimating", true);
            setChannelField("translationChannel", "latestText", "最新译文");
            setChannelField("translationChannel", "isAnimating", true);
            window.setLocked(false);
            require("最新原文".contentEquals(subtitleView().getText()),
                    "Unlock discarded the pending recognition text");
            require("最新译文".contentEquals(translationView().getText()),
                    "Unlock discarded the pending translation text");
            for (TextView view : new TextView[]{subtitleView(), translationView()}) {
                require(view.getAlpha() == 1f && view.getTranslationY() == 0f,
                        "Unlock left a caption partly hidden");
            }
            require(!((Boolean) channelField("recognitionChannel", "isAnimating"))
                            && !((Boolean) channelField("translationChannel", "isAnimating")),
                    "Unlock left an active caption animation");
        }

        void failedRemotePartialRestoresCommittedTranslation() throws Exception {
            prepareRemotePartial();
            RealtimeTranslationController.Failure failure = new RealtimeTranslationController.Failure(
                    RealtimeTranslationController.FailurePhase.INFERENCE,
                    RealtimeTranslationController.FailureKind.CONFIGURATION,
                    false, 73L, "next source", "probe failure");
            call("handleTranslationFailure",
                    new Class<?>[]{long.class, long.class, RealtimeTranslationController.Failure.class},
                    71L, 72L, failure);
            require("上一条完整译文".equals(get("lastTranslationText")),
                    "Failed partial restored an empty translation");
            require("上一条完整译文".contentEquals(translationView().getText()),
                    "Failed partial did not render the last committed translation");
            call("stopTranslation");
        }

        void supersededRemotePartialRestoresCommittedTranslation() throws Exception {
            prepareRemotePartial();
            set("translationInFlight", true);
            set("activeTranslationStable", false);
            call("queueRecognizedTranslation",
                    new Class<?>[]{String.class, boolean.class, String.class},
                    "next complete source", true, "probe-stable");
            require("上一条完整译文".equals(get("lastTranslationText")),
                    "Stable preemption restored an empty translation");
            require("上一条完整译文".contentEquals(translationView().getText()),
                    "Stable preemption blanked the translation view");
            call("stopTranslation");
        }

        private void prepareRemotePartial() throws Exception {
            set("translationEnabled", true);
            set("translationGeneration", 71L);
            set("translationControllerEpoch", 72L);
            set("activeTranslationControllerRequestId", 73L);
            set("activeTranslationSource", "next source");
            set("translationUnitEnded", true);
            set("committedTranslationText", "上一条完整译文");
            set("latestCommittedTranslationText", "上一条完整译文");
            set("lastTranslationText", "上一条完整译文");
            call("applyRemoteTranslationPartial",
                    new Class<?>[]{long.class, long.class, long.class, String.class, String.class},
                    71L, 72L, 73L, "next source", "新草稿");
            require("新草稿".equals(get("lastTranslationText")), "Partial was not applied");
            require("上一条完整译文".equals(get("committedTranslationText")),
                    "Partial discarded the last committed translation");
        }

        private Object channel(String name) throws Exception {
            Field field = OverlayWindow.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(window);
        }

        private Object channelField(String name, String fieldName) throws Exception {
            Object channel = channel(name);
            Field field = channel.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.get(channel);
        }

        private void setChannelField(String name, String fieldName, Object value) throws Exception {
            Object channel = channel(name);
            Field field = channel.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(channel, value);
        }

        void menuButtonsReceiveTouches() throws Exception {
            window.setLocked(false);
            resize(160, 420);
            LinearLayout root = (LinearLayout) window.rootView();
            root.performClick();
            require(window.isMenuExpanded(), "Click did not open the editor");
            LinearLayout menu = (LinearLayout) root.getChildAt(2);
            root.measure(View.MeasureSpec.makeMeasureSpec(params().width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(dp(700), View.MeasureSpec.AT_MOST));
            root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
            ViewGroup bottomRow = (ViewGroup) menu.getChildAt(1);
            Button colors = (Button) bottomRow.getChildAt(0);
            Button close = (Button) bottomRow.getChildAt(3);
            for (Button button : new Button[]{colors, close}) {
                Rect bounds = new Rect();
                button.getDrawingRect(bounds);
                root.offsetDescendantRectToMyCoords(button, bounds);
                long now = SystemClock.uptimeMillis();
                MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                        bounds.exactCenterX(), bounds.exactCenterY(), 0);
                try {
                    require(!root.onInterceptTouchEvent(down),
                            button.getText() + " was intercepted for resize");
                    if (button == colors) {
                        int[] delivered = {0};
                        colors.setOnTouchListener((view, event) -> {
                            delivered[0] |= 1 << event.getActionMasked();
                            return false;
                        });
                        root.dispatchTouchEvent(down);
                        MotionEvent up = MotionEvent.obtain(now, now + 30, MotionEvent.ACTION_UP,
                                bounds.exactCenterX(), bounds.exactCenterY(), 0);
                        try {
                            root.dispatchTouchEvent(up);
                        } finally {
                            up.recycle();
                        }
                        require(delivered[0] == ((1 << MotionEvent.ACTION_DOWN)
                                        | (1 << MotionEvent.ACTION_UP)),
                                "Color button did not receive both dispatched touch events");
                        // An unattached View queues performClick until attachment.
                        // Execute that click now after verifying actual event delivery.
                        colors.performClick();
                        colors.setOnTouchListener(null);
                        require(root.getChildAt(3).getVisibility() == View.VISIBLE,
                                "Color button click did not open the color options");
                    }
                } finally {
                    down.recycle();
                }
            }
            close.performClick();
            ((Button) bottomRow.getChildAt(2)).performClick();
            require(closeRequests == 1 && settingsRequests == 1,
                    "Window menu did not deliver close/settings requests");
            root.performClick();
            require(!window.isMenuExpanded(), "Click did not close the editor");
        }

        void idleAppearanceUpdatesPreview() throws Exception {
            call("applyAppearanceIntent", new Class<?>[]{Intent.class},
                    new Intent().putExtra(SubtitleOverlayService.EXTRA_FONT_SIZE, 30)
                            .putExtra(SubtitleOverlayService.EXTRA_COLOR, Color.CYAN)
                            .putExtra(SubtitleOverlayService.EXTRA_TEXT_SHADOW_ENABLED, false)
                            .putExtra(SubtitleOverlayService.EXTRA_TEXT, "未采集时更新的预览句尾"));
            require(((String) get("lastRecognitionText")).equals("未采集时更新的预览句尾"),
                    "Idle appearance update ignored preview text");
            require(window.fontSize() == 30, "Idle appearance ignored font size");
            require(window.subtitleColor() == Color.CYAN, "Idle appearance ignored color");
            require(!window.textShadowEnabled(), "Idle appearance ignored shadow setting");
        }

        void translationResetPreservesRecognitionPrefix() throws Exception {
            StreamingTranscriptAssembler assembler = new StreamingTranscriptAssembler();
            StableSourceBuffer buffer = get("stableSourceBuffer");
            assembler.accept("I think we should go", false, false);
            StreamingTranscriptAssembler.Update prefix =
                    assembler.accept("I think we should go there", false, false);
            require(!prefix.stableText.isEmpty(), "Fixture needs a stable prefix");
            buffer.append(prefix.stableText);
            call("stopTranslation");
            set("semanticStableBatching", true);
            call("restoreRecognitionPrefixForTranslation");
            StreamingTranscriptAssembler.Update endpoint =
                    assembler.accept("I think we should go there tomorrow", true, true);
            require(buffer.finish(endpoint.stableText).equals(endpoint.displayText),
                    "Translation reconfiguration discarded the ASR prefix");
            SemanticTranslationBuffer semantic = get("semanticTranslationBuffer");
            require(semantic.offerStable(endpoint.stableText, true).get(0)
                            .equals(endpoint.displayText),
                    "Reconfigured translation received only the ASR suffix");
            call("stopTranslation");
        }

        void translationResetIsolatesLateCacheWrites() throws Exception {
            ExactTranslationCache previous = get("remoteTranslationResultCache");
            call("stopTranslation");
            ExactTranslationCache current = get("remoteTranslationResultCache");
            previous.put("same prompt", "old target language");
            require(current.get("same prompt") == null,
                    "Old worker populated the new translation configuration's cache");
        }

        int lines(TextView view, String text) {
            LinearLayout root = (LinearLayout) window.rootView();
            int width = params().width - root.getPaddingLeft() - root.getPaddingRight()
                    - view.getPaddingLeft() - view.getPaddingRight();
            return StaticLayout.Builder.obtain(text, 0, text.length(), view.getPaint(), width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(view.getIncludeFontPadding())
                    .setLineSpacing(view.getLineSpacingExtra(), view.getLineSpacingMultiplier())
                    .build().getLineCount();
        }

        void resize(int widthDp, int heightDp) {
            window.setBounds(params().x, params().y, dp(widthDp), dp(heightDp));
        }

        TextView subtitleView() {
            return (TextView) ((ViewGroup) ((ViewGroup) window.rootView()).getChildAt(1)).getChildAt(0);
        }

        TextView translationView() {
            return (TextView) ((ViewGroup) ((ViewGroup) window.rootView()).getChildAt(1)).getChildAt(1);
        }

        int dp(int value) {
            return Math.round(context.getResources().getDisplayMetrics().density * value);
        }

        WindowManager.LayoutParams params() {
            return window.layoutSnapshot();
        }

        void set(String name, Object value) throws Exception {
            Field field = SubtitleOverlayService.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(service, value);
        }

        @SuppressWarnings("unchecked")
        <T> T get(String name) throws Exception {
            Field field = SubtitleOverlayService.class.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(service);
        }

        Object call(String name) throws Exception {
            return call(name, new Class<?>[0]);
        }

        Object call(String name, Class<?>[] types, Object... args) throws Exception {
            Method method = SubtitleOverlayService.class.getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method.invoke(service, args);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static String repeat(String text, int count) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < count; i++) {
            result.append(text);
        }
        return result.toString();
    }
}
