# TensorFlow Lite's native code calls back into its Java classes; keep them whole rather than rely
# on the library's own rules, which cover only the classes it annotates.
-keep class org.tensorflow.lite.** { *; }
