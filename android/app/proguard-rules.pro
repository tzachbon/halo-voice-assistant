# The WebRTC AAR ships without consumer rules. Its native library looks up
# these callbacks, their declaring classes and their parameter types by name.
-keepclasseswithmembers,includedescriptorclasses class org.webrtc.** {
    @org.webrtc.CalledByNative *;
}
-keepclasseswithmembers,includedescriptorclasses class org.jni_zero.** {
    @org.jni_zero.CalledByNative *;
}
# The same for the voice on the phone: its native library reads these classes by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Firebase's login library writes the email address and the user's ID to Android's log. Halo itself uses Log.println and Log.w.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
