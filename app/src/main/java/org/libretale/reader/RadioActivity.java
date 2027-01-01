package org.libretale.reader;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.LinearLayout;
import android.graphics.drawable.GradientDrawable;

public final class RadioActivity extends Activity {
    private RadioScreen player;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        android.content.SharedPreferences prefs = getSharedPreferences("reader",MODE_PRIVATE);
        ReaderTheme theme = new ReaderTheme(ReaderTheme.fromStoredSelection(prefs.getInt("theme",-1)),
                prefs.getBoolean("high_contrast",false));
        float scale = getResources().getDisplayMetrics().density * prefs.getFloat("interface_scale",1f);
        player = new RadioScreen(this,RadioScreen.PLAYER,state,null);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{theme.paperStart,theme.paper,theme.paper}));
        root.addView(player.content(),new LinearLayout.LayoutParams(-1,0,1));
        root.addView(MainActivity.tabs(this,theme,0,value -> Math.round(value*scale),
                prefs.getFloat("font_scale",1f),tab -> startActivity(new Intent(this,MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        .putExtra("radioTab",tab))));
        root.setOnApplyWindowInsetsListener((v,insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime()
                    | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            return WindowInsets.CONSUMED;
        });
        getWindow().setDecorFitsSystemWindows(false);
        setContentView(root);
        int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(theme.light ? bars : 0,bars);
        setTitle(player.content().getAccessibilityPaneTitle());
        overridePendingTransition(0,0);
    }

    @Override public void finish() {
        super.finish();
        overridePendingTransition(0,0);
    }

    @Override protected void onStart() { super.onStart(); player.start(); }
    @Override protected void onStop() { player.stop(); super.onStop(); }
    @Override protected void onDestroy() { player.dispose(); super.onDestroy(); }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        player.saveState(state);
    }

    @Override protected void onActivityResult(int code,int result,Intent data) {
        super.onActivityResult(code,result,data);
        if (RadioScreen.handles(code)) player.onActivityResult(code,result,data);
    }
}
