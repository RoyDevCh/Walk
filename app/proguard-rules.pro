# 高德地图SDK混淆规则
-keep class com.amap.api.** {*;}
-keep class com.autonavi.** {*;}
-keep class com.locn.** {*;}
-keep class com.amap.api.location.** {*;}
-keep class com.amap.api.maps.** {*;}
-keep class com.amap.api.services.** {*;}

# 基本Android规则
-keepattributes *Annotation*
-keepattributes SourceFile,LineNumberTable
-keep public class * extends java.lang.Exception