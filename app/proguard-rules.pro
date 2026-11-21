# Loom Groovebox ProGuard Rules
# Keep JNI native methods and their containing classes

# Keep the NativeLib class and all its members
-keep class com.groovebox.NativeLib { *; }

# Keep all native method declarations
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep Kotlin coroutine support
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}

# Keep Java Serializable project/MIDI models and JNI-reflected StepState
-keep class com.groovebox.GrooveboxState { *; }
-keep class com.groovebox.TrackState { *; }
-keep class com.groovebox.StepState { *; }
-keep class com.groovebox.ArpConfig { *; }
-keep class com.groovebox.LfoState { *; }
-keep class com.groovebox.MacroState { *; }
-keep class com.groovebox.MacroTarget { *; }
-keep class com.groovebox.RoutingConnection { *; }
-keep class com.groovebox.StripRouting { *; }
-keep class com.groovebox.SplitZone { *; }
-keep class com.groovebox.EngineType { *; }
-keep class com.groovebox.ArpMode { *; }
-keep class com.groovebox.GridMode { *; }
-keep class com.groovebox.PadMode { *; }
-keep class com.groovebox.PlayLayout { *; }
-keep class com.groovebox.ScaleType { *; }
-keep class com.groovebox.midi.MidiDeviceInfo { *; }
-keep class com.groovebox.midi.MidiDeviceConfig { *; }
-keep class com.groovebox.midi.MidiHardwarePreset { *; }
-keep class com.groovebox.midi.MidiSettings { *; }
-keep class com.groovebox.persistence.** { *; }
-keep class kotlin.collections.EmptyList { *; }
-keep class kotlin.collections.EmptyMap { *; }
-keep class kotlin.collections.EmptySet { *; }
-keep class kotlin.collections.builders.SerializedCollection { *; }
-keep class kotlin.collections.builders.SerializedMap { *; }
-keep class kotlin.Pair { *; }
-keepnames class * implements java.io.Serializable
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# Prevent obfuscation of classes accessed via reflection
-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses

# Keep kotlinx.serialization generated serializers for portable presets
-keep class com.groovebox.presets.** { *; }
-keepclassmembers class com.groovebox.presets.** { *; }
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
