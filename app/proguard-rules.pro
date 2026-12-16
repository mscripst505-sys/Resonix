# Receptores, servicios y mosaico que Android crea por nombre
-keep class com.felipe.resonix.Receptor* { *; }
-keep class com.felipe.resonix.*Service { *; }
-keep class com.felipe.resonix.Mosaico* { *; }
# LiteRT / TensorFlow Lite usa JNI
-keep class org.tensorflow.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn org.tensorflow.**
-dontwarn com.google.ai.edge.litert.**
