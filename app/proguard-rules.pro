# Project-specific R8 rules. Add keep rules here when a library needs them.

# Trust Wallet Core ships no consumer rules. Its native library looks up the JNI wrapper
# classes, fields (nativeHandle) and methods by name, so none of them may be renamed or removed.
-keep class wallet.core.jni.** { *; }
-keep class wallet.core.java.** { *; }

# Wallet Core's signing inputs/outputs are protobuf-lite messages: the runtime reads their
# fields reflectively.
-keep class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
-dontwarn com.google.protobuf.**

# Glance creates a widget's tap handler by reflection from the class name stored in the tap, so R8 sees no caller of its
# constructor and would drop it: the button would then do nothing in release builds only.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }

# kotlinx.serialization, Hilt, CameraX and ZXing bundle their own consumer rules.
