package com.bbbot.autoplayer.service;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

import com.bbbot.autoplayer.util.GameIntegration;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class BotAccessibilityService extends AccessibilityService {
    private static final String TAG = "BotA11y";
    private static BotAccessibilityService instance;

    public static BotAccessibilityService getInstance() { return instance; }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        // Apply this dynamically as well as in XML so Android cannot retain the
        // old game-only package filter after an in-place APK update.
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            info.packageNames = null;
            info.notificationTimeout = 50L;
            setServiceInfo(info);
        }
        GameIntegration.setAccessibilityTrackingActive(true);
        Log.i(TAG, "Accessibility connected; all-package foreground tracking enabled");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return;
        }
        GameIntegration.noteAccessibilityForeground(event.getPackageName());
    }

    @Override
    public void onInterrupt() {
        FloatingService service = FloatingService.getInstance();
        if (service != null) service.emergencyPause();
    }

    /** Injects one continuous press-drag-release gesture and waits for Android's acknowledgement. */
    public boolean performDragBlocking(int fromX, int fromY, int toX, int toY, int durationMs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        Path path = new Path();
        path.moveTo(fromX, fromY);
        path.lineTo(toX, toY);
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(path, 0, Math.max(250, durationMs));
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
        CountDownLatch completed = new CountDownLatch(1);
        AtomicBoolean success = new AtomicBoolean(false);
        AccessibilityService.GestureResultCallback callback =
                new AccessibilityService.GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        success.set(true);
                        completed.countDown();
                    }

                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        completed.countDown();
                    }
                };
        try {
            // Dispatch on the service/main looper for vendor implementations that
            // reject calls coming from the bot's worker HandlerThread.
            AtomicBoolean accepted = new AtomicBoolean(false);
            CountDownLatch dispatched = new CountDownLatch(1);
            new Handler(Looper.getMainLooper()).post(() -> {
                accepted.set(dispatchGesture(gesture, callback, null));
                dispatched.countDown();
            });
            if (!dispatched.await(2, TimeUnit.SECONDS) || !accepted.get()) return false;
            boolean callbackArrived = completed.await(durationMs + 2500L, TimeUnit.MILLISECONDS);
            if (!callbackArrived) {
                // dispatchGesture already accepted ownership of the touch stream.
                // Never inject a second root swipe merely because a vendor forgot
                // to deliver the callback; visual verification will decide.
                Log.w(TAG, "Gesture callback timeout; treating accepted dispatch as injected");
                return true;
            }
            return success.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception error) {
            Log.e(TAG, "Accessibility drag failed", error);
            return false;
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return super.onKeyEvent(event);
        FloatingService service = FloatingService.getInstance();
        if (service == null || service.getEngine() == null) return super.onKeyEvent(event);

        if (event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP) {
            Log.i(TAG, "VOL UP -> start/resume/pause");
            service.toggleAutomationFromShortcut();
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN) {
            Log.i(TAG, "VOL DOWN -> emergency pause");
            service.emergencyPause();
            return true;
        }
        return super.onKeyEvent(event);
    }

    @Override
    public void onDestroy() {
        FloatingService service = FloatingService.getInstance();
        if (service != null) service.emergencyPause();
        GameIntegration.setAccessibilityTrackingActive(false);
        instance = null;
        super.onDestroy();
    }
}