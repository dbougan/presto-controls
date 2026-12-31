package org.presto.controls;

import android.app.Application;

/** Persistent: Android starts this process at boot and again right after a crash. */
public final class ControlsApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        if (getProcessName().endsWith(":music")) {
            android.webkit.WebView.setDataDirectorySuffix("music");
            return;
        }
        SystemLink.get(this);
        Speaker.get(this); // stays connected whatever is on the screen
    }
}
