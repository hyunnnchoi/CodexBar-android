# The libraries bring their own rules. These are the gaps.

# Glance creates the action by its class name but keeps only the class, not the constructor.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }

# Tink, used by security-crypto, refers to annotations that exist only at compile time.
-dontwarn com.google.errorprone.annotations.**

# Readable stack traces.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
