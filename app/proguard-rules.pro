# AndMX proguard rules
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# AppStrings loads str_* entries via reflection on R.string
-keepclassmembers class com.andmx.R$string {
    public static int str_*;
}

-keep class com.jcraft.jsch.** { *; }
-dontwarn com.kohlschutter.junixsocket.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.slf4j.**
-dontwarn com.sun.jna.**
-dontwarn com.jcraft.jsch.jzlib.**
-dontwarn com.jcraft.jzlib.**
-dontwarn org.ietf.jgss.**
