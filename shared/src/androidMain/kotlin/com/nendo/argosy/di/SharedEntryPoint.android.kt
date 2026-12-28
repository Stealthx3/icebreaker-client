package com.nendo.argosy.di

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SharedHiltEntryPoint : SharedEntryPoint

actual fun sharedEntryPoint(context: Context): SharedEntryPoint =
    EntryPointAccessors.fromApplication(context.applicationContext, SharedHiltEntryPoint::class.java)
