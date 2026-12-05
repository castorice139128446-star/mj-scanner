# ML Kit discovers these manifest registrars by invoking their no-arg constructors.
-keepclassmembers class com.google.mlkit.common.internal.CommonComponentRegistrar {
    public <init>();
}
-keepclassmembers class com.google.mlkit.vision.common.internal.VisionCommonRegistrar {
    public <init>();
}
-keepclassmembers class com.google.mlkit.vision.barcode.internal.BarcodeRegistrar {
    public <init>();
}
