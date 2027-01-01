-keep class dev.codesurgen.ruta.RutaApp { *; }
-keep class dev.codesurgen.ruta.MainActivity { *; }
-keep class dev.codesurgen.ruta.RideService { *; }
-keep class dev.codesurgen.ruta.MapsNavigationListener { *; }
-keep class dev.codesurgen.ruta.Ui { *; }
-keep class dev.codesurgen.ruta.Demo { *; }
-keep class dev.codesurgen.ruta.DemoData { *; }
-keep class kotlin.Unit { *; }
-keep interface kotlinx.coroutines.CoroutineScope { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn android.os.**
-dontwarn java.lang.invoke.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
