package com.nendo.argosy.data.music.analysis

import com.nendo.argosy.domain.model.MusicTrackSource

expect class TrackDecoder : TrackPcmDecoder {
    override suspend fun decode(source: MusicTrackSource, sink: TrackPcmSink): Boolean
}
