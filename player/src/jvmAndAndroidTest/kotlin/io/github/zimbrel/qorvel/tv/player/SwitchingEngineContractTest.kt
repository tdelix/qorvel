package io.github.zimbrel.qorvel.tv.player

import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngineContractTest.FakeHarness

/** Two engines as one pass the contract suite as one of them does, whichever reads. */
class SwitchingEngineOnMedia3ContractTest : PlaybackEngineContract<String>() {
    override fun harness(): PlaybackEngineHarness<String> = FakeHarness { SwitchingEngine(it) { error("not asked for") } }
}

class SwitchingEngineOnLibVlcContractTest : PlaybackEngineContract<String>() {
    override fun harness(): PlaybackEngineHarness<String> = FakeHarness(EngineChoice.LIBVLC) { SwitchingEngine(FakePlaybackEngine()) { it } }
}
