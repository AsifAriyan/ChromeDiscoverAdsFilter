# Chrome Discover Ads Filter

An LSPosed module for Google Chrome (`com.android.chrome`) on Android that filters sponsored/ad cards (`feedads`) from Chrome's New Tab Page Discover feed.

## What It Does

Chrome's New Tab Page Discover feed injects sponsored/ad cards (`feedads`) alongside regular news articles. This module intercepts the Discover stream update list before rendering and removes ad cards cleanly, leaving normal Discover articles untouched.

## How It Works

1. Hooks `Activity.onCreate` in `com.android.chrome` to obtain the `split_chrome.apk` classloader (since Chrome uses `isolatedSplits="true"`).
2. Hooks `org.chromium.chrome.browser.feed.FeedSurfaceRendererBridge.onStreamUpdated(byte[])` — an unobfuscated `@CalledByNative` Chromium bridge method.
3. Dynamically resolves the underlying `FeedStream` update-list method and filters out any feed item whose `String` key or `byte[]` payload contains `feedads` (case-insensitive), making it resilient to obfuscation changes across Chrome updates.

## Installation & Usage

1. Download and install `ChromeDiscoverAdsFilter-v1.0.apk` from [Releases](https://github.com/AsifAriyan/ChromeDiscoverAdsFilter/releases).
2. Open **LSPosed Manager** → **Modules** → enable **Chrome Discover Ads Filter**.
3. Ensure **Chrome** (`com.android.chrome`) is selected in the module scope.
4. Force-stop **Chrome** and reopen it.

## Scope

- `com.android.chrome`
