# Add narrowly scoped keep rules when runtime-reflection requirements exist.
-keep class org.opencv.** { *; }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text.** { *; }
-dontwarn org.opencv.**
-dontwarn com.google.mlkit.**
