# Default; keep LuaJ model classes from being stripped/minified is unnecessary
# (models are data, not reflection entry points), but keep luaj internals stable.
-keep class org.luaj.** { *; }
# LuaJ optional packages we never use: JSR-223 script engine + luajc bytecode compiler
-dontwarn javax.script.**
-dontwarn org.apache.bcel.**
-dontwarn org.luaj.vm2.luajc.**
-keep class org.luaj.vm2.script.** { *; }
