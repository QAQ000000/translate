package app.lingualive.caption;

import android.content.Context;

/** Resource-backed semantic UI colors shared by programmatically built views. */
final class UiTokens {
    final int background;
    final int surface;
    final int surfaceContainer;
    final int surfaceContainerHigh;
    final int contentPrimary;
    final int contentSecondary;
    final int actionPrimary;
    final int onActionPrimary;
    final int actionPrimaryContainer;
    final int onActionPrimaryContainer;
    final int outline;
    final int stateInfo;
    final int stateWarning;
    final int stateError;
    final int stateSuccess;
    final int disabledSurface;
    final int disabledContent;
    final int ripple;
    final int previewSurface;
    final int spacingPage;
    final int spacingSection;
    final int spacingItem;
    final int spacingCompact;
    final int touchTargetMinimum;
    final float typePageTitle;
    final float typeSheetTitle;
    final float typeBody;
    final float typeLabel;
    final float typeSupporting;

    private UiTokens(Context context) {
        background = context.getColor(R.color.app_background);
        surface = context.getColor(R.color.app_surface);
        surfaceContainer = context.getColor(R.color.app_surface_container);
        surfaceContainerHigh = context.getColor(R.color.app_surface_container_high);
        contentPrimary = context.getColor(R.color.app_content_primary);
        contentSecondary = context.getColor(R.color.app_content_secondary);
        actionPrimary = context.getColor(R.color.app_action_primary);
        onActionPrimary = context.getColor(R.color.app_on_action_primary);
        actionPrimaryContainer = context.getColor(R.color.app_action_primary_container);
        onActionPrimaryContainer = context.getColor(R.color.app_on_action_primary_container);
        outline = context.getColor(R.color.app_outline);
        stateInfo = context.getColor(R.color.app_state_info);
        stateWarning = context.getColor(R.color.app_state_warning);
        stateError = context.getColor(R.color.app_state_error);
        stateSuccess = context.getColor(R.color.app_state_success);
        disabledSurface = context.getColor(R.color.app_disabled_surface);
        disabledContent = context.getColor(R.color.app_disabled_content);
        ripple = context.getColor(R.color.app_ripple);
        previewSurface = context.getColor(R.color.app_preview_surface);
        spacingPage = context.getResources().getDimensionPixelSize(R.dimen.spacing_page);
        spacingSection = context.getResources().getDimensionPixelSize(R.dimen.spacing_section);
        spacingItem = context.getResources().getDimensionPixelSize(R.dimen.spacing_item);
        spacingCompact = context.getResources().getDimensionPixelSize(R.dimen.spacing_compact);
        touchTargetMinimum = context.getResources().getDimensionPixelSize(
                R.dimen.touch_target_minimum);
        float scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        typePageTitle = context.getResources().getDimension(R.dimen.type_page_title)
                / scaledDensity;
        typeSheetTitle = context.getResources().getDimension(R.dimen.type_sheet_title)
                / scaledDensity;
        typeBody = context.getResources().getDimension(R.dimen.type_body) / scaledDensity;
        typeLabel = context.getResources().getDimension(R.dimen.type_label) / scaledDensity;
        typeSupporting = context.getResources().getDimension(R.dimen.type_supporting)
                / scaledDensity;
    }

    static UiTokens from(Context context) {
        return new UiTokens(context);
    }
}
