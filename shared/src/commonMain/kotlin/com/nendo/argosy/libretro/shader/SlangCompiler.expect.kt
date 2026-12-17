package com.nendo.argosy.libretro.shader

expect object SlangCompiler {
    val version: String

    fun targetGlslVersion(): Int

    fun compilePass(
        vertex: String,
        fragment: String,
        passNumber: Int,
        aliases: List<String>,
        textureNames: List<String>,
        parameterNames: List<String>,
        glslVersion: Int
    ): ByteArray?
}
