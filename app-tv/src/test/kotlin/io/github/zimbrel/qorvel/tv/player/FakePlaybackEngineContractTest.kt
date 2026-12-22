package io.github.zimbrel.qorvel.tv.player

/**
 * The fake engine passes the contract suite too, which keeps the suite honest: an assertion only
 * a real engine could meet would show here. The harness plays the stream's part.
 */
class FakePlaybackEngineContractTest : PlaybackEngineContract<String>() {
    override fun harness(): PlaybackEngineHarness<String> = FakeHarness()

    private class FakeHarness : PlaybackEngineHarness<String> {
        private lateinit var engine: FakePlaybackEngine<String>

        override val playable = PlaybackItem("http://127.0.0.1/streams/a.ts")
        override val otherPlayable = PlaybackItem("http://127.0.0.1/streams/b/index.m3u8")
        override val subtitled = PlaybackItem("http://127.0.0.1/streams/subtitled.ts")
        override val lostMidway = PlaybackItem("http://127.0.0.1/streams/lost.ts")
        override val unreachable = PlaybackItem("http://127.0.0.1/streams/none.ts")

        override fun newEngine(): PlaybackEngine<String> = FakePlaybackEngine<String>().also { engine = it }

        override fun surface(): String = "surface"

        override fun <T> onEngine(action: () -> T): T = action()

        override fun awaitUntil(what: String, condition: () -> Boolean) {
            serve()
            check(condition()) { "not reached: $what" }
        }

        override fun lastRequested(): PlaybackItem? = engine.item

        override fun timesRequested(item: PlaybackItem): Int = if (engine.item == item) engine.preparations else 0

        override fun close() = Unit

        /** What the local server and the decoder would bring for the prepared item. */
        private fun serve() {
            val item = engine.item ?: return
            when {
                engine.state.value !in listOf(PlaybackState.Preparing, PlaybackState.Playing) -> Unit
                item == unreachable -> engine.fail(PlaybackError.NETWORK)
                engine.tracks.value.isEmpty() -> {
                    engine.offerTracks(
                        listOfNotNull(
                            PlaybackTrack(id = "s:fr", kind = TrackKind.SUBTITLE, language = "fr", label = null).takeIf { item == subtitled },
                            PlaybackTrack(id = "a:fr", kind = TrackKind.AUDIO, language = "fr", label = null),
                            PlaybackTrack(id = "a:en", kind = TrackKind.AUDIO, language = "en", label = null),
                        ),
                    )
                    engine.describe(StreamInfo(hasPicture = true, audioChannels = 1))
                    engine.offerVideoSize(VideoSize(64, 64))
                }
                item == lostMidway -> engine.fail(PlaybackError.NETWORK)
            }
        }
    }
}
