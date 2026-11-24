package app.lingualive.caption;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

/**
 * View factories and styling helpers for the main control surface.
 * Everything here depends only on a Context and the current UiTokens,
 * never on Activity lifecycle or preference state.
 */
final class MainViewFactory {

    static final int MAX_PAGE_WIDTH_DP = 640;

    private final Context context;
    private final UiTokens ui;

    MainViewFactory(Context context, UiTokens ui) {
        this.context = context;
        this.ui = ui;
    }

    Spinner createSpinner() {
        Spinner spinner = new Spinner(context);
        spinner.setPadding(ui.spacingItem, dp(4), dp(40), dp(4));
        spinner.setMinimumHeight(dp(52));
        Drawable pickerBackground = context.getResources().getDrawable(
                R.drawable.bg_picker, context.getTheme());
        spinner.setBackground(new RippleDrawable(
                ColorStateList.valueOf(ui.ripple),
                pickerBackground,
                roundedBackground(ui.surface, 8, 0, Color.TRANSPARENT)));
        return spinner;
    }

    TextView createModelPicker(int id, String description) {
        TextView picker = new TextView(context);
        picker.setId(id);
        picker.setContentDescription(description);
        picker.setClickable(true);
        picker.setFocusable(true);
        configureModelChoiceText(picker, false);
        Drawable pickerBackground = context.getResources().getDrawable(
                R.drawable.bg_picker, context.getTheme());
        picker.setBackground(new RippleDrawable(
                ColorStateList.valueOf(ui.ripple),
                pickerBackground,
                roundedBackground(ui.surface, 8, 0, Color.TRANSPARENT)));
        return picker;
    }

    EditText remoteConfigInput(int id, String hint, int inputType) {
        EditText input = new EditText(context);
        input.setId(id);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setInputType(inputType);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setTextColor(ui.contentPrimary);
        input.setHintTextColor(ui.contentSecondary);
        input.setMinHeight(ui.touchTargetMinimum);
        input.setPadding(ui.spacingItem, 0, ui.spacingItem, 0);
        input.setBackground(cardBackground());
        return input;
    }

    ScrollView pageScroll(int id) {
        ScrollView page = new ScrollView(context);
        page.setId(id);
        page.setFillViewport(true);
        page.setClipToPadding(false);
        page.setBackgroundColor(ui.background);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(ui.spacingPage, ui.spacingPage, ui.spacingPage, dp(32));
        int availableWidth = context.getResources().getDisplayMetrics().widthPixels;
        int contentWidth = availableWidth > dp(MAX_PAGE_WIDTH_DP)
                ? dp(MAX_PAGE_WIDTH_DP) : ViewGroup.LayoutParams.MATCH_PARENT;
        ScrollView.LayoutParams contentParams = new ScrollView.LayoutParams(
                contentWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        contentParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        page.addView(content, contentParams);
        return page;
    }

    void addPageHeader(LinearLayout content, String titleValue, String subtitleValue) {
        TextView title = text(titleValue, ui.typePageTitle, ui.contentPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setAccessibilityHeading(true);
        content.addView(title);
        TextView subtitle = text(subtitleValue, ui.typeLabel, ui.contentSecondary);
        subtitle.setPadding(0, dp(4), 0, 0);
        subtitle.setLineSpacing(dp(2), 1f);
        content.addView(subtitle);
    }

    TextView navigationItem(String label, int icon, int id, String description) {
        TextView item = text(label, 12, ui.contentSecondary);
        item.setId(id);
        item.setContentDescription(description);
        item.setGravity(Gravity.CENTER);
        item.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        item.setCompoundDrawablePadding(dp(2));
        item.setClickable(true);
        item.setFocusable(true);
        item.setPadding(dp(5), dp(3), dp(5), dp(3));
        return item;
    }

    void configureSegmentButton(RadioButton button) {
        button.setButtonDrawable(null);
        button.setGravity(Gravity.CENTER);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, ui.typeLabel);
        button.setAutoSizeTextTypeUniformWithConfiguration(
                12, Math.round(ui.typeLabel), 1, TypedValue.COMPLEX_UNIT_SP);
        button.setSingleLine(true);
        button.setTextColor(ui.contentSecondary);
        button.setAllCaps(false);
        button.setPadding(dp(4), ui.spacingCompact, dp(4), ui.spacingCompact);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(ui.touchTargetMinimum);
        button.setMinimumHeight(ui.touchTargetMinimum);
    }

    void configureSwitch(Switch control) {
        control.setTextSize(TypedValue.COMPLEX_UNIT_SP, ui.typeBody);
        control.setTextColor(ui.contentPrimary);
        control.setGravity(Gravity.CENTER_VERTICAL);
        control.setMinHeight(dp(52));
        control.setMinimumHeight(dp(52));
        control.setPadding(0, 0, 0, 0);
    }

    void setBooleanStateDescription(View view, boolean enabled) {
        setStateDescription(view, enabled ? "已开启" : "已关闭");
    }

    void setStateDescription(View view, String description) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.setStateDescription(description);
        }
    }

    void refreshSegmentedGroup(RadioGroup group) {
        if (group == null) {
            return;
        }
        for (int index = 0; index < group.getChildCount(); index++) {
            View child = group.getChildAt(index);
            if (!(child instanceof RadioButton)) {
                continue;
            }
            RadioButton button = (RadioButton) child;
            boolean checked = button.isChecked();
            button.setTextColor(checked ? ui.actionPrimary : ui.contentSecondary);
            button.setTypeface(Typeface.DEFAULT, checked ? Typeface.BOLD : Typeface.NORMAL);
            button.setBackground(segmentBackground(checked));
        }
    }

    GradientDrawable segmentedContainerBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(ui.surfaceContainerHigh);
        background.setCornerRadius(ui.spacingCompact);
        return background;
    }

    Drawable segmentBackground(boolean selected) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(selected ? ui.surface : Color.TRANSPARENT);
        background.setCornerRadius(dp(6));
        if (selected) {
            background.setStroke(dp(1), ui.outline);
        }
        return rippleBackground(background, 6, ui.ripple);
    }

    Drawable navigationItemBackground(boolean selected) {
        GradientDrawable background = roundedBackground(
                Color.TRANSPARENT, 6, 0, Color.TRANSPARENT);
        return rippleBackground(background, 6, ui.ripple);
    }

    GradientDrawable previewBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(ui.previewSurface);
        background.setCornerRadius(ui.spacingCompact);
        return background;
    }

    TextView fieldLabel(String value) {
        TextView label = text(value, ui.typeLabel, ui.contentSecondary);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setPadding(0, dp(4), 0, dp(2));
        return label;
    }

    void configureModelChoiceText(View view, boolean dropdown) {
        if (!(view instanceof TextView)) {
            return;
        }
        TextView textView = (TextView) view;
        textView.setSingleLine(false);
        textView.setMaxLines(Integer.MAX_VALUE);
        textView.setEllipsize(null);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, dropdown ? 14 : 15);
        textView.setTextColor(ui.contentPrimary);
        textView.setGravity(Gravity.CENTER_VERTICAL);
        textView.setLineSpacing(dp(2), 1f);
        textView.setMinHeight(dp(dropdown ? 72 : 64));
        int verticalPadding = dp(dropdown ? 12 : 8);
        textView.setPadding(ui.spacingItem, verticalPadding,
                dropdown ? ui.spacingItem : ui.touchTargetMinimum, verticalPadding);
    }

    CharSequence styledModelChoice(String label) {
        SpannableString styled = new SpannableString(label);
        int summaryStart = label.indexOf('\n') + 1;
        if (summaryStart > 0 && summaryStart < label.length()) {
            styled.setSpan(new RelativeSizeSpan(0.86f), summaryStart, label.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            styled.setSpan(new ForegroundColorSpan(ui.contentSecondary), summaryStart,
                    label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return styled;
    }

    EditText colorInput(String hint, boolean numeric) {
        EditText input = new EditText(context);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        input.setMinHeight(ui.touchTargetMinimum);
        input.setPadding(ui.spacingItem, 0, ui.spacingItem, 0);
        input.setBackground(cardBackground());
        input.setInputType(numeric
                ? android.text.InputType.TYPE_CLASS_NUMBER
                : android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        return input;
    }

    GradientDrawable colorSwatchBackground(int color, boolean selected) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(7));
        int border = selected ? ui.contentPrimary : ui.outline;
        background.setStroke(dp(selected ? 3 : 1), border);
        return background;
    }

    LinearLayout heroCard() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(20), dp(20), dp(20));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.surfaceContainer);
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), Color.argb(45, 255, 255, 255));
        card.setBackground(bg);
        return card;
    }

    LinearLayout card() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(cardBackground());
        return card;
    }

    GradientDrawable cardBackground() {
        return roundedBackground(ui.surface, 16, 1, Color.argb(35, 255, 255, 255));
    }

    View statusDotView(int color) {
        View dot = new View(context);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        dot.setBackground(bg);
        return dot;
    }

    TextView badgePill(String text, int textColor, int bgColor) {
        TextView badge = new TextView(context);
        badge.setText(text);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setTextColor(textColor);
        badge.setPadding(dp(8), dp(2), dp(8), dp(2));
        badge.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(bgColor);
        badge.setBackground(bg);
        return badge;
    }

    Button capsuleButton(String value, int bgColor, int textColor) {
        Button button = baseButton(value);
        button.setTextColor(buttonTextColors(textColor, ui.disabledContent));
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setBackground(capsuleButtonBackground(bgColor));
        return button;
    }

    Drawable capsuleButtonBackground(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(24));
        return new RippleDrawable(ColorStateList.valueOf(ui.ripple), bg, null);
    }

    void addCardHeader(LinearLayout card, String title, String subtitle) {
        TextView titleView = text(title, ui.typeBody, ui.contentPrimary);
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleView.setAccessibilityHeading(true);
        card.addView(titleView);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subtitleView = text(subtitle, ui.typeSupporting, ui.contentSecondary);
            subtitleView.setPadding(0, dp(3), 0, 0);
            subtitleView.setLineSpacing(dp(2), 1f);
            card.addView(subtitleView);
        }
    }

    TextView sectionTitle(String value) {
        TextView title = text(value, ui.typeBody, ui.contentPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setAccessibilityHeading(true);
        return title;
    }

    TextView sectionDescription(String value) {
        TextView description = text(value, ui.typeSupporting, ui.contentSecondary);
        description.setLineSpacing(dp(2), 1f);
        return description;
    }

    TextView modelStatusText(int id) {
        TextView status = text("", ui.typeSupporting, ui.contentSecondary);
        status.setId(id);
        status.setLineSpacing(dp(2), 1f);
        status.setVisibility(View.GONE);
        return status;
    }

    ProgressBar modelDownloadProgress() {
        ProgressBar progress = new ProgressBar(context, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setIndeterminate(true);
        progress.setProgressTintList(ColorStateList.valueOf(ui.actionPrimary));
        progress.setIndeterminateTintList(ColorStateList.valueOf(ui.actionPrimary));
        progress.setVisibility(View.GONE);
        return progress;
    }

    LinearLayout.LayoutParams modelProgressMargins() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        params.setMargins(0, dp(6), 0, 0);
        return params;
    }

    View settingDivider() {
        View divider = new View(context);
        divider.setBackgroundColor(ui.outline);
        divider.setAlpha(0.65f);
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return divider;
    }

    LinearLayout settingActionRow(String titleValue, String summaryValue,
                                  String actionValue) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(72));
        row.setPadding(ui.spacingItem, ui.spacingCompact, ui.spacingItem, ui.spacingCompact);
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(rippleBackground(
                roundedBackground(Color.TRANSPARENT, 8, 0, Color.TRANSPARENT),
                8, ui.ripple));

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(titleValue, ui.typeBody, ui.contentPrimary);
        labels.addView(title);
        TextView summary = text(summaryValue, ui.typeSupporting, ui.contentSecondary);
        summary.setMaxLines(2);
        labels.addView(summary, margins(0, dp(2), 0, 0));
        row.addView(labels, weightedMargins(1f, 0, 0, ui.spacingItem, 0));

        TextView action = text(actionValue + "  ›", ui.typeLabel, ui.actionPrimary);
        action.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        action.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(action);
        return row;
    }

    LinearLayout actionRow(Button... buttons) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int index = 0; index < buttons.length; index++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (index > 0) {
                params.setMarginStart(ui.spacingCompact);
            }
            row.addView(buttons[index], params);
        }
        return row;
    }

    LinearLayout trailingAction(Button button) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(button, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    TextView text(String value, float size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    Button baseButton(String value) {
        Button button = new Button(context);
        button.setText(value);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, ui.typeLabel);
        button.setAllCaps(false);
        button.setPadding(ui.spacingCompact, 0, ui.spacingCompact, 0);
        button.setMinHeight(ui.touchTargetMinimum);
        button.setMinimumHeight(ui.touchTargetMinimum);
        button.setStateListAnimator(null);
        return button;
    }

    Button filledButton(String value) {
        Button button = baseButton(value);
        button.setTextColor(buttonTextColors(ui.onActionPrimary, ui.disabledContent));
        button.setBackground(filledButtonBackground(ui.actionPrimary));
        return button;
    }

    Drawable filledButtonBackground(int color) {
        return buttonBackground(color, ui.disabledSurface, 0, Color.TRANSPARENT);
    }

    Button outlinedButton(String value) {
        Button button = baseButton(value);
        button.setTextColor(buttonTextColors(ui.contentPrimary, ui.disabledContent));
        button.setBackground(buttonBackground(Color.TRANSPARENT,
                Color.TRANSPARENT, 1, ui.outline));
        return button;
    }

    Button tonalButton(String value) {
        Button button = baseButton(value);
        button.setTextColor(buttonTextColors(
                ui.onActionPrimaryContainer, ui.disabledContent));
        button.setBackground(buttonBackground(ui.actionPrimaryContainer,
                ui.disabledSurface, 0, Color.TRANSPARENT));
        return button;
    }

    Button textButton(String value) {
        Button button = baseButton(value);
        button.setTextColor(buttonTextColors(ui.actionPrimary, ui.disabledContent));
        button.setBackground(rippleBackground(
                roundedBackground(Color.TRANSPARENT, 8, 0, Color.TRANSPARENT),
                8, ui.ripple));
        return button;
    }

    Button compactOutlinedButton(String value) {
        Button button = outlinedButton(value);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, ui.typeLabel);
        return button;
    }

    Button permissionStatusButton(String value) {
        Button button = new Button(context);
        button.setText(value);
        button.setTextColor(buttonTextColors(ui.contentPrimary, ui.disabledContent));
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, ui.typeBody);
        button.setAllCaps(false);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setPadding(ui.spacingItem, 0, ui.spacingItem, 0);
        button.setMinHeight(dp(64));
        button.setMinimumHeight(dp(64));
        button.setStateListAnimator(null);
        button.setBackground(rippleBackground(
                roundedBackground(Color.TRANSPARENT, 8, 0, Color.TRANSPARENT),
                8, ui.ripple));
        return button;
    }

    Drawable buttonBackground(int color, int disabledColor,
                              int strokeWidth, int strokeColor) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                roundedBackground(disabledColor, 8, strokeWidth, strokeColor));
        states.addState(new int[]{}, roundedBackground(color, 8, strokeWidth, strokeColor));
        GradientDrawable mask = roundedBackground(ui.surface, 8, 0, Color.TRANSPARENT);
        return new RippleDrawable(ColorStateList.valueOf(ui.ripple),
                states, mask);
    }

    Drawable rippleBackground(GradientDrawable content, int radiusDp, int rippleColor) {
        GradientDrawable mask = roundedBackground(ui.surface, radiusDp, 0, Color.TRANSPARENT);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    GradientDrawable roundedBackground(int color, int radiusDp,
                                       int strokeWidthDp, int strokeColor) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) {
            background.setStroke(dp(strokeWidthDp), strokeColor);
        }
        return background;
    }

    ColorStateList buttonTextColors(int enabledColor, int disabledColor) {
        return new ColorStateList(
                new int[][]{
                        new int[]{-android.R.attr.state_enabled},
                        new int[]{}
                },
                new int[]{disabledColor, enabledColor});
    }

    LinearLayout.LayoutParams margins(int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(left, top, right, bottom);
        return params;
    }

    LinearLayout.LayoutParams weightedMargins(float weight, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        params.setMargins(left, top, right, bottom);
        return params;
    }

    int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
