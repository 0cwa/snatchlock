# Default; keep LuaJ model classes from being stripped/minified is unnecessary
# (models are data, not reflection entry points), but keep luaj internals stable.
-keep class org.luaj.** { *; }
