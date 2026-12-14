# R8 rules for the profile build (release speed test). The release build is not minified.

# Tag editor: jaudiotagger builds its tag and codec classes by name and reads its own resources; it also names
# desktop-only classes (java.awt, javax.imageio, javax.swing) that Android does not have and the app never reaches.
-keep class org.jaudiotagger.** { *; }
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.swing.**
-dontwarn java.beans.**

# Stack traces from a profile build stay readable.
-keepattributes SourceFile,LineNumberTable
