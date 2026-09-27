# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

-keep class com.nexbox.core.** {*; }
-keep class com.nexbox.core.jnihook.** {*; }
-keep class mirror.** {*; }
-keep class android.** {*; }
-keep class com.android.** {*; }

# Public Binder ABI shared with independently built module APKs.
-keep class io.github.libxposed.service.** { *; }

-keep class com.nexbox.reflection.** {*; }
-keep @com.nexbox.reflection.annotation.BClass class * {*;}
-keep @com.nexbox.reflection.annotation.BClassName class * {*;}
-keep @com.nexbox.reflection.annotation.BClassNameNotProcess class * {*;}
-keepclasseswithmembernames class * {
    @com.nexbox.reflection.annotation.BField.* <methods>;
    @com.nexbox.reflection.annotation.BFieldNotProcess.* <methods>;
    @com.nexbox.reflection.annotation.BFieldSetNotProcess.* <methods>;
    @com.nexbox.reflection.annotation.BFieldCheckNotProcess.* <methods>;
    @com.nexbox.reflection.annotation.BMethod.* <methods>;
    @com.nexbox.reflection.annotation.BStaticField.* <methods>;
    @com.nexbox.reflection.annotation.BStaticMethod.* <methods>;
    @com.nexbox.reflection.annotation.BMethodCheckNotProcess.* <methods>;
    @com.nexbox.reflection.annotation.BConstructor.* <methods>;
    @com.nexbox.reflection.annotation.BConstructorNotProcess.* <methods>;
}
