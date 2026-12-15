package com.droidshield.core

import com.droidshield.core.security.CommandSigning
import org.junit.Assert.assertEquals
import org.junit.Test

class CommandSigningTest {
    @Test
    fun sha256MatchesBackendVector() {
        // Same vector computed with Node crypto for the backend.
        assertEquals(
            "1e1883287aa08eabdbe84bb50a69502974f4f909d46f23f74393f943e862369b",
            CommandSigning.sha256Hex("Alarm started."),
        )
    }

    @Test
    fun claimMessageLayoutIsStable() {
        assertEquals(
            "DROIDSHIELD-CLAIM-V1\ncmd-1\ndevice-1\nnonce-1\n1800000000000",
            CommandSigning.claimMessage("cmd-1", "device-1", "nonce-1", 1_800_000_000_000L),
        )
    }

    @Test
    fun completeMessageHashesTheResultText() {
        val msg = CommandSigning.completeMessage("c", "d", "n", "EXECUTED", "Alarm started.", 5L)
        assertEquals(
            "DROIDSHIELD-COMPLETE-V1\nc\nd\nn\nEXECUTED\n1e1883287aa08eabdbe84bb50a69502974f4f909d46f23f74393f943e862369b\n5",
            msg,
        )
    }

    @Test
    fun enrollMessageLayoutIsStable() {
        assertEquals(
            "DROIDSHIELD-ENROLL-V1\nd\nu\nreg\n7",
            CommandSigning.enrollMessage("d", "u", "reg", 7L),
        )
    }
}
