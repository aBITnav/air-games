# Air Games has no reflection; default optimize rules are sufficient.
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void checkParameterIsNotNull(...);
    static void checkNotNullParameter(...);
}

# Preserve WebView @JavascriptInterface bridge methods and AirMesh foreground service
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.airgames.airmesh.AirMeshService { *; }
