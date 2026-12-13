package com.nendo.argosy.data.music.analysis

import com.nendo.argosy.domain.model.MusicTrackSource

interface TrackPcmSink {
    fun onFormat(sampleRate: Int, channels: Int): Boolean

    fun onFrames(samples: FloatArray, frameCount: Int)
}

interface TrackPcmDecoder {
    /**
     * Decodes [source] into [sink] until the audio ends. False when no codec on this device reads
     * it or the source cannot be opened. Throws CancellationException when the caller is cancelled.
     */
    suspend fun decode(source: MusicTrackSource, sink: TrackPcmSink): Boolean
}
