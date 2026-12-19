# Keep JavaScript bridge methods exposed to the trusted CifraLink origin
-keepclassmembers class com.cifralink.app.MainActivity$CifraLinkBridge {
    @android.webkit.JavascriptInterface <methods>;
}
