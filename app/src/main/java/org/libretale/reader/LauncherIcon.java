package org.libretale.reader;

import static org.libretale.reader.AppLanguage.tr;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

enum LauncherIcon {
    WING(R.string.ui_wing, "Wing", R.mipmap.launcher_wing),
    SAIL(R.string.ui_sail, "Sail", R.mipmap.launcher_sail),
    DOOR(R.string.ui_door, "Door", R.mipmap.launcher_door),
    FLOCK(R.string.ui_flock, "Flock", R.mipmap.launcher_flock),
    KITE(R.string.ui_kite, "Kite", R.mipmap.launcher_kite),
    BOOKMARK(R.string.ui_bookmark, "Bookmark", R.mipmap.launcher_bookmark),
    CONSTELLATION(R.string.ui_constellation, "Constellation", R.mipmap.launcher_constellation),
    WIND(R.string.ui_wind, "Wind", R.mipmap.launcher_wind),
    TRAIL(R.string.ui_trail, "Trail", R.mipmap.launcher_trail);

    private final int label;
    final int image;
    private final String suffix;

    LauncherIcon(int label, String suffix, int image) {
        this.label = label;
        this.suffix = suffix;
        this.image = image;
    }

    String label() { return tr(label); }

    private ComponentName component(Context context) {
        return new ComponentName(context, context.getPackageName() + ".Launcher" + suffix);
    }

    static LauncherIcon current(Context context) {
        PackageManager manager = context.getPackageManager();
        for (LauncherIcon icon : values()) {
            if (manager.getComponentEnabledSetting(icon.component(context))
                    == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return icon;
        }
        return TRAIL;
    }

    void apply(Context context) {
        PackageManager manager = context.getPackageManager();
        int flags = PackageManager.DONT_KILL_APP;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            List<PackageManager.ComponentEnabledSetting> changes = new ArrayList<>();
            for (LauncherIcon icon : values()) {
                changes.add(new PackageManager.ComponentEnabledSetting(icon.component(context),
                        icon == this ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags));
            }
            manager.setComponentEnabledSettings(changes);
            return;
        }
        manager.setComponentEnabledSetting(component(context), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags);
        for (LauncherIcon icon : values()) {
            if (icon != this) manager.setComponentEnabledSetting(icon.component(context),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, flags);
        }
    }
}
