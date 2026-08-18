package com.bbbot.autoplayer.service;

import android.accessibilityservice.AccessibilityService;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

public class BotAccessibilityService extends AccessibilityService {
    private static final String TAG = "BotA11y";
    private static BotAccessibilityService instance;

    public static BotAccessibilityService getInstance() { return instance; }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Log.i(TAG, "Accessibility connected!");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override
    public void onInterrupt() { }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN &&
            event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP) {

            Log.i(TAG, "VOL UP -> toggle bot");

            FloatingService fs = FloatingService.getInstance();
            if (fs != null && fs.getEngine() != null) {
                if (fs.getEngine().isRunning()) {
                    fs.getEngine().togglePause();
                } else {
                    fs.getEngine().start();
                }
                return true; // перехватываем
            }
        }
        return super.onKeyEvent(event);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }
}