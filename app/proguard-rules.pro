# kotlinx.serialization keeps generated serializers through its own consumer rules.
-keepattributes *Annotation*, InnerClasses
-dontwarn org.webrtc.**
-keep class org.webrtc.** { *; }
