package com.syncsphere.android;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.os.Bundle;
import android.os.Build;
import android.graphics.Path;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityEvent;

import org.json.JSONObject;

public class RemoteAccessibilityService extends AccessibilityService {
    private static RemoteAccessibilityService instance;
    private static final int MAX_TEXT_LENGTH = 1000;

    @Override public void onServiceConnected() { instance = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    public static boolean dispatch(JSONObject event) {
        RemoteAccessibilityService service = instance;
        if (service == null || event == null) return false;
        switch (event.optString("t")) {
            case "tap":
                return service.gesture(event, "x", "y", "x", "y", 80);
            case "longpress":
                return service.gesture(event, "x", "y", "x", "y", 600);
            case "swipe":
                long duration = Math.max(50, Math.min(2000, event.optLong("ms", 300)));
                return service.gesture(event, "x1", "y1", "x2", "y2", duration);
            case "key":
                return service.performKey(event.optString("k"));
            case "text":
                return service.editText(event.optString("v"), event.optBoolean("replace", false));
            default:
                return false;
        }
    }

    private boolean gesture(JSONObject event, String x1Key, String y1Key,
            String x2Key, String y2Key, long duration) {
        float x1 = coordinate(event, x1Key);
        float y1 = coordinate(event, y1Key);
        float x2 = coordinate(event, x2Key);
        float y2 = coordinate(event, y2Key);
        if (Float.isNaN(x1) || Float.isNaN(y1) || Float.isNaN(x2) || Float.isNaN(y2)) return false;

        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        Path path = new Path();
        path.moveTo(x1 * Math.max(0, metrics.widthPixels - 1), y1 * Math.max(0, metrics.heightPixels - 1));
        path.lineTo(x2 * Math.max(0, metrics.widthPixels - 1), y2 * Math.max(0, metrics.heightPixels - 1));
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    private static float coordinate(JSONObject event, String key) {
        double value = event.optDouble(key, Double.NaN);
        return Double.isFinite(value) ? (float) Math.max(0, Math.min(1, value)) : Float.NaN;
    }

    private boolean performKey(String key) {
        switch (key) {
            case "back":
                return performGlobalAction(GLOBAL_ACTION_BACK);
            case "home":
                return performGlobalAction(GLOBAL_ACTION_HOME);
            case "recents":
                return performGlobalAction(GLOBAL_ACTION_RECENTS);
            case "notifications":
                return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
            case "backspace":
                return editFocusedText(true, "");
            default:
                return false;
        }
    }

    private boolean editText(String text, boolean replace) {
        if (text.isEmpty() || text.length() > MAX_TEXT_LENGTH) return false;
        return editFocusedText(false, text, replace);
    }

    private boolean editFocusedText(boolean deleteLastCharacter, String suffix) {
        return editFocusedText(deleteLastCharacter, suffix, false);
    }

    private boolean editFocusedText(boolean deleteLastCharacter, String suffix, boolean replace) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focused == null || !focused.isEditable()) return false;

        CharSequence current = focused.getText();
        String value = current == null ? "" : current.toString();
        CharSequence hint = focused.getHintText();
        if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focused.isShowingHintText())
                || (hint != null && hint.toString().equals(value))
                || isMessagePlaceholder(value)) value = "";
        if (deleteLastCharacter) {
            if (value.isEmpty()) return false;
            int lastCharacter = value.offsetByCodePoints(value.length(), -1);
            value = value.substring(0, lastCharacter);
        } else if (replace) {
            value = suffix;
        } else {
            value += suffix;
        }
        Bundle arguments = new Bundle();
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments);
    }

    private static boolean isMessagePlaceholder(String value) {
        String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
        return normalized.equals("message")
                || normalized.equals("type a message")
                || normalized.equals("enter message")
                || normalized.equals("new message");
    }
}
