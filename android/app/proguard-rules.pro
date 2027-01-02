# Keep serialization models
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}

# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# API models are only looked up by reflection (Retrofit). Without this, R8 removes a
# response class whose fields are never read, and every call that returns it fails.
-keep class online.codyuhi.copypastetool.data.model.** { *; }

# Glance creates widget actions by class name. Without this, R8 removes the constructor
# and a tap on the widget does nothing.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }
