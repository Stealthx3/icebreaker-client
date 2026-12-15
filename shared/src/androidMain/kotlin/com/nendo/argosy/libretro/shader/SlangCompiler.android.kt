package com.nendo.argosy.libretro.shader

import com.swordfish.libretrodroid.SlangCompilerNative

actual object SlangCompiler {
    actual val version: String get() = SlangCompilerNative.version

    actual fun targetGlslVersion(): Int = SlangCompilerNative.targetGlslVersion()

    actual fun compilePass(
        vertex: String,
        fragment: String,
        passNumber: Int,
        aliases: List<String>,
        textureNames: List<String>,
        parameterNames: List<String>,
        glslVersion: Int
    ): ByteArray? = SlangCompilerNative.compilePass(vertex, fragment, passNumber, aliases, textureNames, parameterNames, glslVersion)
}
