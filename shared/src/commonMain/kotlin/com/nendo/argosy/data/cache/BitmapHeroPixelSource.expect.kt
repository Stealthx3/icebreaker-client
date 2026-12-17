package com.nendo.argosy.data.cache

import java.io.File

expect object BitmapHeroPixelSource : HeroPixelSource {
    override fun aspect(file: File): Float?

    override fun pixels(file: File, longSide: Int): HeroPixels?
}
