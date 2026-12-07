// 对齐 compose-miuix-ui/miuix @ v0.9.4 的 example/android：
// AGP 9.4.1 内置 Kotlin 编译，不再应用 org.jetbrains.kotlin.android；
// 只保留 Compose Compiler 插件（org.jetbrains.kotlin.plugin.compose 2.4.20）。
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
