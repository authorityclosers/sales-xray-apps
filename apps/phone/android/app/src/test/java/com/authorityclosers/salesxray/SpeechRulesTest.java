package com.authorityclosers.salesxray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Ask Dipak's microphone in the app (owner, 15 Dec 2026). */
public class SpeechRulesTest {

    @Test
    public void languagesAreTagsTheRecogniserTakes() {
        assertEquals("hi-IN", SpeechRules.language("hi-IN"));
        assertEquals("en-IN", SpeechRules.language(" en_in "));
        assertEquals("mr-IN", SpeechRules.language("MR-in"));
        assertEquals("hi-IN", SpeechRules.language(""));
        assertEquals("hi-IN", SpeechRules.language(null));
        assertEquals("hi-IN", SpeechRules.language("hi-IN\";alert(1)"));
    }

    @Test
    public void androidErrorsUseTheWebSpeechNames() {
        assertEquals("no-speech", SpeechRules.error(7)); // ERROR_NO_MATCH
        assertEquals("no-speech", SpeechRules.error(6)); // ERROR_SPEECH_TIMEOUT
        assertEquals("not-allowed", SpeechRules.error(9)); // ERROR_INSUFFICIENT_PERMISSIONS
        assertEquals("network", SpeechRules.error(2)); // ERROR_NETWORK
        assertEquals("audio-capture", SpeechRules.error(3)); // ERROR_AUDIO
        assertEquals("language-not-supported", SpeechRules.error(12));
        assertEquals("service-not-allowed", SpeechRules.error(999));
        // Silence just turns the mic off; a refusal or a broken service is said.
        assertNull(SpeechRules.shown("no-speech"));
        assertNull(SpeechRules.shown("aborted"));
        assertEquals("not-allowed", SpeechRules.shown("not-allowed"));
        assertEquals("network", SpeechRules.shown("network"));
    }

    @Test
    public void thePageGetsSpeechRecognitionOnItsOwnChannel() {
        String script = SpeechRules.script();
        assertTrue(script.contains("window.SpeechRecognition=Rec"));
        assertTrue(script.contains("window.webkitSpeechRecognition=Rec"));
        assertTrue(script.contains("window.SXSpeech"));
        // Never the SXPhone channel: sx-phone.js owns its replies.
        assertFalse(script.contains("SXPhone"));
        // It installs once; the channel is looked up when used, as it may arrive after the script.
        assertTrue(script.startsWith("(function(){if(window.__sxSpeech)return;"));
        assertTrue(script.contains("c.onmessage=onmsg"));
    }

    @Test
    public void theDisclosureSaysWhatHappensToTheVoice() {
        assertTrue(SpeechRules.EXPLAINER.contains("only while the mic in Ask Dipak is on"));
        assertTrue(SpeechRules.EXPLAINER.contains("does not record or keep the audio"));
        assertTrue(SpeechRules.EXPLAINER.contains("nothing is sent until you tap Send"));
    }
}
