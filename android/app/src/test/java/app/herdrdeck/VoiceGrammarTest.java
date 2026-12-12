package app.herdrdeck;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class VoiceGrammarTest {
    @Test
    public void parsesSwitch() {
        VoiceGrammar.Command c = VoiceGrammar.parse("Switch to lofty.");
        assertEquals(VoiceGrammar.Kind.SWITCH, c.kind);
        assertEquals("lofty", c.target);
    }

    @Test
    public void parsesTellKeepingMessageCase() {
        VoiceGrammar.Command c = VoiceGrammar.parse("tell taxes to Check the 2024 1099s");
        assertEquals(VoiceGrammar.Kind.TELL, c.kind);
        assertEquals("taxes", c.target);
        assertEquals("Check the 2024 1099s", c.text);
    }

    @Test
    public void parsesKnownKeysAndDictatesUnknownOnes() {
        assertEquals("ctrl-c", VoiceGrammar.parse("press interrupt").text);
        assertEquals("1", VoiceGrammar.parse("press option one").text);
        assertEquals(VoiceGrammar.Kind.DICTATE, VoiceGrammar.parse("press the big red button").kind);
    }

    @Test
    public void parsesNewSessionAndNavigation() {
        VoiceGrammar.Command c = VoiceGrammar.parse("new codex called release notes");
        assertEquals(VoiceGrammar.Kind.NEW_SESSION, c.kind);
        assertEquals("codex", c.target);
        assertEquals("release notes", c.text);
        assertEquals(VoiceGrammar.Kind.NEXT_TAB, VoiceGrammar.parse("next tab").kind);
        assertEquals(VoiceGrammar.Kind.STATUS, VoiceGrammar.parse("What's running?").kind);
    }

    @Test
    public void plainSpeechIsDictation() {
        VoiceGrammar.Command c = VoiceGrammar.parse("run the tests and summarize failures");
        assertEquals(VoiceGrammar.Kind.DICTATE, c.kind);
        assertEquals("run the tests and summarize failures", c.text);
    }

    @Test
    public void parsesHostSwitching() {
        assertEquals(VoiceGrammar.Kind.HOST, VoiceGrammar.parse("switch host to mac mini").kind);
        assertEquals("mac mini", VoiceGrammar.parse("switch to host mac mini").target);
        assertEquals("cyber", VoiceGrammar.parse("connect to cyber").target);
        assertEquals(VoiceGrammar.Kind.SWITCH, VoiceGrammar.parse("switch to lofty").kind);
    }
}
