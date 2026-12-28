package com.nendo.argosy.res

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource as androidVectorResource

@Composable
actual fun stringResource(id: Int): String = androidx.compose.ui.res.stringResource(id)

@Composable
actual fun stringResource(id: Int, vararg formatArgs: Any): String =
    androidx.compose.ui.res.stringResource(id, *formatArgs)

@Composable
actual fun pluralStringResource(id: Int, count: Int): String =
    androidx.compose.ui.res.pluralStringResource(id, count)

@Composable
actual fun pluralStringResource(id: Int, count: Int, vararg formatArgs: Any): String =
    androidx.compose.ui.res.pluralStringResource(id, count, *formatArgs)

@Composable
actual fun painterResource(id: Int): Painter = androidx.compose.ui.res.painterResource(id)

@Composable
actual fun ImageVector.Companion.vectorResource(id: Int): ImageVector = ImageVector.androidVectorResource(id)
