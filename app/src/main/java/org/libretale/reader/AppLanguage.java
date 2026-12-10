package org.libretale.reader;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;

import java.util.Locale;

final class AppLanguage {
    static final String PREFERENCE = "app_language";
    private static Application application;
    private static SharedPreferences preferences;
    private static Resources localized;
    private static Locale current;

    static void initialize(Application context) {
        application = context;
        preferences = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
    }

    static Locale locale() {
        String choice = preferences.getString(PREFERENCE, "");
        if ("ru".equals(choice)) return Locale.forLanguageTag("ru");
        if ("en".equals(choice)) return Locale.ENGLISH;
        Locale system = Resources.getSystem().getConfiguration().getLocales().get(0);
        return "ru".equals(system.getLanguage()) || "en".equals(system.getLanguage()) ? system : Locale.ENGLISH;
    }

    static synchronized String tr(int resource, Object... arguments) {
        Locale locale = locale();
        if (localized == null || !locale.equals(current)) {
            Configuration override = new Configuration();
            override.setLocale(locale);
            localized = application.createConfigurationContext(override).getResources();
            current = locale;
        }
        return arguments.length == 0 ? localized.getString(resource) : localized.getString(resource, arguments);
    }

    private AppLanguage() {}
}
