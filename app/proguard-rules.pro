# Play's edge-to-edge check looks for a call to androidx.activity.EdgeToEdge.enable; unkept, R8 renames
# and inlines it and Play warns that the app doesn't handle edge-to-edge (MainActivity does).
-keep class androidx.activity.EdgeToEdge { public static void enable(...); }
-keepnames class androidx.activity.ComponentActivity
-keepnames class androidx.activity.SystemBarStyle
