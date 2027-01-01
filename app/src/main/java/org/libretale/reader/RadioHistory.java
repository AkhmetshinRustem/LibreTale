package org.libretale.reader;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class RadioHistory {
    private static final String KEY = "recent_radio_streams";
    private static final int LIMIT = 30;

    static void clear(SharedPreferences.Editor editor) {
        editor.remove(KEY);
    }

    static List<String> recent(Context context) {
        String saved = context.getSharedPreferences("reader", Context.MODE_PRIVATE).getString(KEY,"");
        List<String> urls = new ArrayList<>();
        if (!saved.isEmpty()) urls.addAll(Arrays.asList(saved.split("\n")));
        return urls;
    }

    static void played(Context context, String url) {
        List<String> urls = recent(context);
        urls.remove(url);
        urls.add(0,url);
        if (urls.size() > LIMIT) urls.subList(LIMIT,urls.size()).clear();
        SharedPreferences prefs = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        prefs.edit().putString(KEY,String.join("\n",urls)).apply();
    }
}
