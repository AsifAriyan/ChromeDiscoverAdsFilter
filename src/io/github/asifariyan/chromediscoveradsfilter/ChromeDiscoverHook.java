package io.github.asifariyan.chromediscoveradsfilter;

import android.app.Activity;
import android.os.Bundle;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Filters sponsored/ad cards ("feedads") from Google Chrome's Discover feed by hooking
 * FeedSurfaceRendererBridge.onStreamUpdated(byte[]) and the underlying FeedStream update list.
 */
public class ChromeDiscoverHook implements IXposedHookLoadPackage {
    private static final String CHROME_PKG = "com.android.chrome";
    private static final String BRIDGE_CLASS =
            "org.chromium.chrome.browser.feed.FeedSurfaceRendererBridge";
    private static final String TAG = "ChromeDiscoverAdsFilter";
    private static final byte[] NEEDLE_LOWER = "feedads".getBytes();
    private static final byte[] NEEDLE_UPPER = "FEEDADS".getBytes();

    private static final AtomicBoolean BRIDGE_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean STREAM_HOOKED = new AtomicBoolean(false);

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!CHROME_PKG.equals(lpparam.packageName)) {
            return;
        }

        tryHookSplit(lpparam.classLoader);

        // Chrome uses isolatedSplits=true; split_chrome.apk loads on Activity creation.
        XposedHelpers.findAndHookMethod(
                Activity.class.getName(),
                lpparam.classLoader,
                "onCreate",
                Bundle.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.thisObject != null) {
                            tryHookSplit(param.thisObject.getClass().getClassLoader());
                        }
                    }
                });
    }

    private static void tryHookSplit(ClassLoader cl) {
        if (cl == null || BRIDGE_HOOKED.get()) {
            return;
        }
        Class<?> bridgeCls = findClassSafe(BRIDGE_CLASS, cl);
        if (bridgeCls == null || !BRIDGE_HOOKED.compareAndSet(false, true)) {
            return;
        }

        XposedHelpers.findAndHookMethod(
                BRIDGE_CLASS,
                cl,
                "onStreamUpdated",
                byte[].class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!STREAM_HOOKED.get() && param.thisObject != null) {
                            resolveAndHookFeedStream(param.thisObject);
                        }
                    }
                });

        XposedBridge.log(TAG + ": hooked FeedSurfaceRendererBridge.onStreamUpdated");
    }

    private static void resolveAndHookFeedStream(Object bridge) {
        try {
            for (Field f : bridge.getClass().getDeclaredFields()) {
                if (f.getType().isPrimitive()
                        || f.getType().getName().startsWith("org.chromium.")
                        || f.getType().getName().startsWith("org.jni_zero.")) {
                    continue;
                }
                f.setAccessible(true);
                Object renderer = f.get(bridge);
                if (renderer == null) {
                    continue;
                }
                for (Field rf : renderer.getClass().getDeclaredFields()) {
                    if (rf.getType().isPrimitive()) {
                        continue;
                    }
                    rf.setAccessible(true);
                    Object feedStream = rf.get(renderer);
                    if (feedStream == null) {
                        continue;
                    }
                    Method updateMethod = findUpdateListMethod(feedStream.getClass());
                    if (updateMethod != null && STREAM_HOOKED.compareAndSet(false, true)) {
                        XposedBridge.hookAllMethods(
                                feedStream.getClass(),
                                updateMethod.getName(),
                                new XC_MethodHook() {
                                    @Override
                                    protected void beforeHookedMethod(MethodHookParam param) {
                                        if (param.args != null
                                                && param.args.length == 1
                                                && param.args[0] instanceof List) {
                                            filterFeedList((List<?>) param.args[0]);
                                        }
                                    }
                                });
                        XposedBridge.log(
                                TAG
                                        + ": hooked FeedStream."
                                        + updateMethod.getName()
                                        + " on "
                                        + feedStream.getClass().getName());
                        return;
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": resolveAndHookFeedStream error: " + t);
        }
    }

    private static Method findUpdateListMethod(Class<?> cls) {
        for (Method m : cls.getDeclaredMethods()) {
            Class<?>[] params = m.getParameterTypes();
            if (m.getReturnType() == void.class
                    && params.length == 1
                    && (params[0] == ArrayList.class || params[0] == List.class)) {
                return m;
            }
        }
        return null;
    }

    private static void filterFeedList(List<?> items) {
        int removed = 0;
        Iterator<?> it = items.iterator();
        while (it.hasNext()) {
            Object item = it.next();
            if (item != null && isAdFeedItem(item)) {
                it.remove();
                removed++;
            }
        }
        if (removed > 0) {
            XposedBridge.log(TAG + ": filtered " + removed + " feedads item(s)");
        }
    }

    private static boolean isAdFeedItem(Object item) {
        Class<?> cls = item.getClass();
        while (cls != null && cls != Object.class) {
            for (Field f : cls.getDeclaredFields()) {
                Class<?> ft = f.getType();
                if (ft == String.class) {
                    try {
                        f.setAccessible(true);
                        String s = (String) f.get(item);
                        if (s != null && s.toLowerCase(Locale.ROOT).contains("feedads")) {
                            return true;
                        }
                    } catch (Throwable ignored) {
                    }
                } else if (ft == byte[].class) {
                    try {
                        f.setAccessible(true);
                        byte[] data = (byte[]) f.get(item);
                        if (data != null && containsFeedAds(data)) {
                            return true;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            cls = cls.getSuperclass();
        }
        return false;
    }

    private static boolean containsFeedAds(byte[] haystack) {
        int len = NEEDLE_LOWER.length;
        int limit = haystack.length - len;
        for (int i = 0; i <= limit; i++) {
            boolean match = true;
            for (int j = 0; j < len; j++) {
                byte b = haystack[i + j];
                if (b != NEEDLE_LOWER[j] && b != NEEDLE_UPPER[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return true;
            }
        }
        return false;
    }

    private static Class<?> findClassSafe(String name, ClassLoader cl) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
