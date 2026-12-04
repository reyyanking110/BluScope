# BluScope release rules.
-keep class dev.bluscope.diagnostics.core.model.** { *; }
-keep class dev.bluscope.diagnostics.data.db.** { *; }

# Room / Hilt generated code is handled by their consumer rules.
-dontwarn org.jetbrains.annotations.**
