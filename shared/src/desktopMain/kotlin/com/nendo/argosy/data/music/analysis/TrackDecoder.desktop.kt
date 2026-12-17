package com.nendo.argosy.data.music.analysis

import com.nendo.argosy.domain.model.MusicTrackSource
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
actual class TrackDecoder @Inject constructor() : TrackPcmDecoder {
    actual override suspend fun decode(source: MusicTrackSource, sink: TrackPcmSink): Boolean = false
}
