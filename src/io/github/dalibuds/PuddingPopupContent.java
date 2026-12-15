// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Android Views port of PuddingPods' PortraitPopupBody, LandscapePopupBody, PodStatus and
 * three-mode AncSwitch. See the upstream attribution in README.md.
 */
final class PuddingPopupContent {
    private static final int[] BATTERY_SLOTS = {1, 2, 0};
    private static final String[] BATTERY_NAMES = {"Trái", "Phải", "Hộp sạc"};
    private static final String[] MODE_NAMES = {"Xuyên âm", "Chống ồn", "Tắt"};
    private static final String[] MODE_DRAWABLES = {"ic_transparent", "ic_openanc", "ic_closeanc"};

    private final Context context;
    private final LinearLayout panel;
    private final boolean landscape;
    private final TextView[] batteryLabels = new TextView[3];
    private final ImageView[] batteryIcons = new ImageView[3];
    private final LinearLayout[] modeButtons = new LinearLayout[3];
    private final TextView[] modeLabels = new TextView[3];
    private final ImageView[] modeIcons = new ImageView[3];
    private final int[][] modeResources = new int[3][2];
    private final int[][] batteryResources = new int[2][10];
    private final int[] lastKnownLevel = {100, 100, 100};
    private final int[] previousIcon = {-1, -1, -1};
    private final TextView status;
    private final TextView more;
    private final int surface;
    private final int actionSurface;
    private final int foreground;
    private final int divider;
    private final int ripple;

    PuddingPopupContent(Context context, IntConsumer onAncModeChange, Runnable onMore, Runnable onDone) {
        this.context = context;
        Configuration config = context.getResources().getConfiguration();
        landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
                && config.screenWidthDp >= 560;
        boolean dark = (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        surface = dark ? 0xff242424 : 0xffffffff;
        actionSurface = dark ? 0xff3b3b3b : 0xffe9e9e9;
        foreground = dark ? 0xfff5f5f5 : 0xff191919;
        divider = dark ? 0xff333333 : 0xffeeeeee;
        ripple = dark ? 0x30ffffff : 0x20000000;

        panel = column();
        panel.setPadding(dp(24), dp(23), dp(24), dp(23));
        panel.setBackground(shape(dark ? 0xff1a1a1a : 0xfff7f7f7, 28));
        TextView title = label("REDMI Buds 8 Lite", 20, foreground, false);
        title.setGravity(Gravity.CENTER);
        panel.addView(title, full());
        status = label("", 13, foreground, false);
        status.setGravity(Gravity.CENTER);
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addSection(panel, status, 6);

        for (int i = 0; i < 10; i++) {
            batteryResources[0][i] = drawable("common_" + (i + 1));
            batteryResources[1][i] = drawable("charge_" + (i + 1));
        }

        LinearLayout controls = column();
        controls.addView(batteryCard(), full());
        addSection(controls, ancCard(onAncModeChange), landscape ? 8 : 12);

        more = footerButton("Thêm", onMore);
        TextView done = footerButton("Xong", onDone);
        if (landscape) {
            LinearLayout body = new LinearLayout(context);
            body.setGravity(Gravity.CENTER_VERTICAL);
            body.addView(controls, weighted(0.60f, 0));
            LinearLayout footer = column();
            footer.addView(more, full());
            addSection(footer, done, 12);
            body.addView(footer, weighted(0.40f, 10));
            addSection(panel, body, 13);
        } else {
            LinearLayout footer = new LinearLayout(context);
            footer.addView(more, weighted(1f, 0));
            footer.addView(done, weighted(1f, 12));
            addSection(panel, controls, 14);
            addSection(panel, footer, 16);
        }
    }

    View view() { return panel; }

    boolean isLandscape() { return landscape; }

    private LinearLayout batteryCard() {
        LinearLayout card = new LinearLayout(context);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(0, dp(landscape ? 10 : 16), 0, dp(landscape ? 10 : 16));
        card.setBackground(shape(surface, 16));
        for (int i = 0; i < BATTERY_NAMES.length; i++) {
            if (i != 0) {
                View rule = new View(context);
                rule.setBackgroundColor(divider);
                card.addView(rule, new LinearLayout.LayoutParams(Math.max(1, dp(0.5f)), dp(landscape ? 40 : 56)));
            }
            LinearLayout battery = column();
            battery.setGravity(Gravity.START);
            int inset = dp(landscape ? 10 : 12);
            int verticalInset = dp(landscape ? 2 : 4);
            battery.setPaddingRelative(inset, verticalInset, inset, verticalInset);
            battery.addView(label(BATTERY_NAMES[i], 16, foreground, true));
            TextView percent = label("–", 13, 0xff808080, false);
            batteryLabels[i] = percent;
            addSection(battery, percent, 4);
            ImageView icon = new ImageView(context);
            batteryIcons[i] = icon;
            battery.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
            card.addView(battery, weighted(1f, 0));
        }
        return card;
    }

    private LinearLayout ancCard(IntConsumer onMode) {
        int iconBox = dp(landscape ? 40 : 60);
        LinearLayout card = new LinearLayout(context);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(0, dp(landscape ? 8 : 16), 0, dp(landscape ? 8 : 16));
        card.setBackground(shape(surface, 16));
        for (int i = 0; i < MODE_NAMES.length; i++) {
            final int index = i;
            modeResources[i][0] = drawable(MODE_DRAWABLES[i] + "_off");
            modeResources[i][1] = drawable(MODE_DRAWABLES[i] + "_on");
            LinearLayout button = column();
            button.setGravity(Gravity.CENTER);
            button.setFocusable(true);
            button.setContentDescription(MODE_NAMES[i]);
            button.setOnClickListener(v -> onMode.accept(index));
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), null, shape(-1, 14)));
            modeButtons[i] = button;
            android.widget.FrameLayout frame = new android.widget.FrameLayout(context);
            button.addView(frame, new LinearLayout.LayoutParams(iconBox, iconBox));
            ImageView icon = new ImageView(context);
            modeIcons[i] = icon;
            int normal = dp(landscape ? 32 : 48);
            frame.addView(icon, new android.widget.FrameLayout.LayoutParams(normal, normal, Gravity.CENTER));
            TextView caption = label(MODE_NAMES[i], landscape ? 12 : 14, foreground, false);
            caption.setGravity(Gravity.CENTER);
            modeLabels[i] = caption;
            addSection(button, caption, 4);
            card.addView(button, weighted(1f, 0));
        }
        return card;
    }

    void render(List<?> battery, int selected, boolean connected, boolean ready) {
        for (int i = 0; i < BATTERY_SLOTS.length; i++) {
            int slot = BATTERY_SLOTS[i];
            int level = battery.size() > slot ? (Integer) battery.get(slot) : -1;
            if (level >= 0) lastKnownLevel[i] = level;
            boolean charging = level >= 0 && battery.size() > slot + 3
                    && ((Integer) battery.get(slot + 3)) == 1;
            batteryLabels[i].setText(level < 0 ? "–" : level + "%");
            // PodStatus uses ten steps, each covering 10 percentage points.
            int step = Math.max(0, Math.min(9, (lastKnownLevel[i] - 1) / 10));
            batteryIcons[i].setImageResource(batteryResources[charging ? 1 : 0][step]);
            batteryIcons[i].setContentDescription(charging ? BATTERY_NAMES[i] + " đang sạc" : null);
        }
        for (int i = 0; i < modeButtons.length; i++) {
            boolean active = i == selected;
            LinearLayout button = modeButtons[i];
            button.setSelected(active);
            button.setEnabled(connected && ready);
            button.setAlpha(connected ? 1f : 0.42f);
            modeLabels[i].setTextColor(active ? 0xff0d84ff : foreground);
            int icon = modeResources[i][active ? 1 : 0];
            if (icon != previousIcon[i]) {
                previousIcon[i] = icon;
                ImageView image = modeIcons[i];
                int size = dp(landscape ? (active ? 40 : 32) : (active ? 60 : 48));
                android.view.ViewGroup.LayoutParams params = image.getLayoutParams();
                params.width = size;
                params.height = size;
                image.setLayoutParams(params);
                image.setImageResource(icon);
                image.setAlpha(0.45f);
                image.animate().alpha(1f).setDuration(300).start();
            }
        }
        more.setEnabled(connected);
        more.setAlpha(connected ? 1f : 0.42f);
    }

    void setStatus(String text) {
        status.setText(text);
        status.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private TextView footerButton(String text, Runnable click) {
        TextView button = label(text, 16, foreground, false);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setFocusable(true);
        button.setOnClickListener(v -> click.run());
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape(actionSurface, 14), null));
        return button;
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private void addSection(LinearLayout column, View view, int top) {
        LinearLayout.LayoutParams params = full();
        params.topMargin = dp(top);
        column.addView(view, params);
    }

    private static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private LinearLayout.LayoutParams weighted(float weight, int startMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, weight);
        params.setMarginStart(dp(startMargin));
        return params;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(color);
        if (bold) label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return label;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int drawable(String name) {
        return context.getResources().getIdentifier(name, "drawable", context.getPackageName());
    }

    private int dp(float size) {
        return Math.round(size * context.getResources().getDisplayMetrics().density);
    }
}
