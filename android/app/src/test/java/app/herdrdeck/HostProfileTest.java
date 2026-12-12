package app.herdrdeck;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class HostProfileTest {
    private static final String TOKEN = "abcdefghijklmnopqrstuvwxyz0123456789";

    @Test
    public void normalizesUrlsAndDerivesNames() {
        HostProfile h = new HostProfile(null, "", "box.tail1234.ts.net:28742/", TOKEN);
        assertEquals("https://box.tail1234.ts.net:28742", h.url);
        assertEquals("box", h.name);
        assertTrue(h.valid());
        assertEquals("10.0.0.5", HostProfile.defaultName("https://10.0.0.5:8443"));
        assertFalse(new HostProfile(null, "x", "https://a.b", "short").valid());
    }

    @Test
    public void upsertReplacesBySameUrlAndKeepsId() {
        List<HostProfile> hosts = new ArrayList<>();
        HostProfile first = HostProfile.upsert(hosts, "work", "https://w.example.ts.net:28742", TOKEN);
        HostProfile again = HostProfile.upsert(hosts, "", "https://W.example.ts.net:28742/", TOKEN + "x");
        assertEquals(1, hosts.size());
        assertEquals(first.id, again.id);
        assertEquals("work", again.name);
        assertEquals(TOKEN + "x", again.token);
        HostProfile.upsert(hosts, "home", "https://h.example.ts.net:28742", TOKEN);
        assertEquals(2, hosts.size());
    }

    @Test
    public void roundTripsJsonAndFindsBySpokenName() {
        List<HostProfile> hosts = new ArrayList<>();
        HostProfile.upsert(hosts, "cyber", "https://cyber.example.ts.net:28742", TOKEN);
        HostProfile.upsert(hosts, "mac mini", "https://mini.example.ts.net:28742", TOKEN);
        List<HostProfile> loaded = HostProfile.fromJson(HostProfile.toJson(hosts));
        assertEquals(2, loaded.size());
        assertEquals(hosts.get(1).id, loaded.get(1).id);
        assertEquals("mac mini", HostProfile.find(loaded, "Mac Mini").name);
        assertEquals("mac mini", HostProfile.find(loaded, "mac").name);
        assertEquals("cyber", HostProfile.find(loaded, "cyber").name);
        assertNull(HostProfile.find(loaded, "nowhere"));
        assertEquals(0, HostProfile.fromJson("not json").size());
    }
}
