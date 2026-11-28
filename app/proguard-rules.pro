# Release builds are shrunk with R8. Libraries (Hilt, Room, Compose, kotlinx.serialization,
# MapLibre, Sentry) ship their own consumer rules; add app-specific rules here only when a
# release build shows they are needed.

# Keep line numbers so Sentry can map release stack traces back to source lines.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
