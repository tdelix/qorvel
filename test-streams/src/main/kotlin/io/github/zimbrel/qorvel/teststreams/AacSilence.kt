package io.github.zimbrel.qorvel.teststreams

/** One ADTS frame of silence, AAC-LC mono at 48 kHz: 1024 samples per frame. */
internal object AacSilence {
    const val SAMPLE_RATE = 48_000
    const val SAMPLES_PER_FRAME = 1024

    // A single channel element with global gain only and no spectral data, then END: the raw data
    // block encoders emit for digital silence.
    private val SILENT_MONO_RAW = byteArrayOf(0x00, 0xC8.toByte(), 0x00, 0x80.toByte(), 0x23, 0x80.toByte())

    private const val HEADER_SIZE = 7

    val frame: ByteArray = BitWriter()
        .bits(0xFFF, 12) // syncword
        .bits(0, 1) // MPEG-4
        .bits(0, 2) // layer
        .bits(1, 1) // protection_absent: no CRC
        .bits(1, 2) // profile: AAC LC (object type 2, minus 1)
        .bits(3, 4) // sampling_frequency_index: 48 kHz
        .bits(0, 1) // private bit
        .bits(1, 3) // channel_configuration: mono
        .bits(0, 4) // original, home, copyright bits
        .bits(HEADER_SIZE + SILENT_MONO_RAW.size, 13) // frame length, header included
        .bits(0x7FF, 11) // buffer fullness: variable bit rate
        .bits(0, 2) // one raw data block
        .bytes(SILENT_MONO_RAW)
        .toByteArray()
}
