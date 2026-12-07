# The page calls these through the PartnersNative JavaScript interface; keep their names.
-keepclassmembers class online.partners.app.MainActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
