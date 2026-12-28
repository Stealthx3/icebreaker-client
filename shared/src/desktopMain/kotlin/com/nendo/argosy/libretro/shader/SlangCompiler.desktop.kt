package com.nendo.argosy.libretro.shader

actual object SlangCompiler {
    actual val version: String = "desktop"

    actual fun targetGlslVersion(): Int = 0

    actual fun compilePass(
        vertex: String,
        fragment: String,
        passNumber: Int,
        aliases: List<String>,
        textureNames: List<String>,
        parameterNames: List<String>,
        glslVersion: Int
    ): ByteArray? = null
}
