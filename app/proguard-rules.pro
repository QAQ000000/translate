-keep class ai.onnxruntime.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Components instantiated by Android from the manifest.
-keep public class app.lingualive.caption.MainActivity { public <init>(); }
-keep public class app.lingualive.caption.SubtitleOverlayService { public <init>(); }
-keep public class app.lingualive.caption.SettingsProvider { public <init>(); }
-keep public class app.lingualive.caption.BootReceiver { public <init>(); }

# Native methods are resolved by their Java package/class/method names.
-keepclasseswithmembernames,includedescriptorclasses class app.lingualive.caption.** {
    native <methods>;
}
