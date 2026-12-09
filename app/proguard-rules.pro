# The page calls these through the PartnersNative JavaScript interface; keep their names.
-keepclassmembers class online.partners.app.MainActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# Google sign-in (Credential Manager) reads these by name at run time.
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn androidx.credentials.**
