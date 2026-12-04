# Metodi chiamati dalle pagine web (ponte JavaScript): non vanno rinominati né tolti
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
