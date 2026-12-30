package com.dt.streamz.ui.webplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationGatePolicyTest {
    @Test
    fun recognizesYouTubeBotVerificationLanguage() {
        assertTrue(
            VerificationGatePolicy.matches(
                "www.youtube.com",
                "Sign in to confirm you're not a bot",
            ),
        )
        assertTrue(
            VerificationGatePolicy.matches(
                "youtube-nocookie.com",
                "Please complete the CAPTCHA to continue",
            ),
        )
    }

    @Test
    fun doesNotTreatNormalYouTubeSignInCopyAsBotWall() {
        assertFalse(
            VerificationGatePolicy.matches(
                "www.youtube.com",
                "Sign in to save videos and subscribe to channels",
            ),
        )
    }

    @Test
    fun doesNotTreatCaptchaTextOnAnUnrelatedHostAsYouTubeVerification() {
        assertFalse(
            VerificationGatePolicy.matches(
                "example.com",
                "This article explains how CAPTCHA systems work",
            ),
        )
    }

    @Test
    fun keepsExistingGenericAdGateDetection() {
        assertTrue(
            VerificationGatePolicy.matches(
                "video.example.com",
                "Disable your ad blocker to continue",
            ),
        )
    }
}
