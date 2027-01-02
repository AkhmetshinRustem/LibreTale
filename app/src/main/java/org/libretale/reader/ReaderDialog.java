package org.libretale.reader;

import android.app.*;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

/** Shared presentation for confirmations and settings pickers. */
final class ReaderDialog extends AlertDialog.Builder {
    private final ReaderTheme theme;
    private final float scale, font;
    private final boolean bold;

    ReaderDialog(Activity activity, ReaderTheme palette, float scale, float font) {
        super(activity,palette.light ? android.R.style.Theme_Material_Light_Dialog_Alert
                : android.R.style.Theme_Material_Dialog_Alert);
        this.theme = palette;
        this.scale = scale;
        this.font = font;
        bold = activity.getSharedPreferences("reader",0).getBoolean("bold_text",false);
    }

    private int dp(int value) { return Math.round(value * scale); }

    private int touchHeight() {
        return Math.max(dp(48), Math.round(48*getContext().getResources().getDisplayMetrics().density));
    }

    @Override public AlertDialog.Builder setTitle(CharSequence title) {
        TextView heading = new TextView(getContext());
        heading.setText(title);
        heading.setAccessibilityHeading(true);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setTextSize(19*font);
        heading.setTextColor(theme.accent);
        heading.setPaddingRelative(dp(20),dp(18),dp(20),dp(10));
        return setCustomTitle(heading);
    }

    private ArrayAdapter<CharSequence> options(CharSequence[] labels, int selected) {
        return new ArrayAdapter<CharSequence>(getContext(),selected == -2
                ? android.R.layout.simple_list_item_1 : android.R.layout.simple_list_item_single_choice,labels) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                TextView row = (TextView)super.getView(position,recycled,parent);
                boolean active = position == selected;
                row.setSingleLine(false);
                row.setEllipsize(null);
                row.setTextColor(active ? theme.accent : theme.ink);
                row.setTextSize(16*font);
                row.setTypeface(bold || active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                row.getLayoutParams().height=ViewGroup.LayoutParams.WRAP_CONTENT;
                row.setMinHeight(Math.max(dp(52),touchHeight()));
                row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                row.setPaddingRelative(dp(20),dp(10),dp(16),dp(10));
                row.setBackgroundColor(active ? theme.surface : android.graphics.Color.TRANSPARENT);
                if (row instanceof CheckedTextView)
                    ((CheckedTextView)row).setCheckMarkTintList(ColorStateList.valueOf(active ? theme.accent : theme.muted));
                return row;
            }
        };
    }

    @Override public AlertDialog.Builder setSingleChoiceItems(CharSequence[] labels,int selected,DialogInterface.OnClickListener click) {
        return super.setSingleChoiceItems(options(labels,selected),selected,click);
    }

    @Override public AlertDialog.Builder setItems(CharSequence[] labels,DialogInterface.OnClickListener click) {
        return super.setAdapter(options(labels,-2),click);
    }

    @Override public AlertDialog create() {
        AlertDialog dialog = super.create();
        dialog.setOnShowListener(ignored -> {
            GradientDrawable panel = new GradientDrawable();
            panel.setColor(theme.paper);
            panel.setCornerRadius(dp(18));
            if (theme.contrast) panel.setStroke(dp(2),theme.border);
            Window window = dialog.getWindow();
            window.setBackgroundDrawable(panel);
            window.setDimAmount(0.45f);
            window.setLayout(Math.min(dp(480),Math.round(window.getWindowManager()
                    .getCurrentWindowMetrics().getBounds().width()*0.92f)), -2);
            TextView message = dialog.findViewById(android.R.id.message);
            if (message != null) {
                message.setTextColor(theme.ink);
                message.setTextSize(16*font);
                if (bold) message.setTypeface(Typeface.DEFAULT_BOLD);
            }
            for (int id : new int[]{-1,-2,-3}) {
                Button button = dialog.getButton(id);
                if (button == null) continue;
                button.setAllCaps(false);
                button.setTextColor(theme.accent);
                button.setTextSize(15*font);
                button.setSingleLine(false);
                button.setEllipsize(null);
                button.setMinHeight(touchHeight());
                if (bold) button.setTypeface(Typeface.DEFAULT_BOLD);
            }
        });
        return dialog;
    }
}
