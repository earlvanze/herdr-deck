package app.herdrdeck;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.List;

import org.json.JSONObject;
import org.junit.Test;

public class DeckTabTest {
    private static final String STATE = "{\"tabs\":["
            + "{\"tab_id\":\"w1:t1\",\"label\":\"taxes\",\"status\":\"working\",\"pane_id\":\"w1:p1\",\"agent\":\"codex\",\"name\":null,\"title\":\"Gather docs\"},"
            + "{\"tab_id\":\"w1:t2\",\"label\":\"lofty\",\"status\":\"idle\",\"pane_id\":\"w1:p2\",\"agent\":\"claude\",\"name\":\"lofty-bot\",\"title\":\"cost basis\"},"
            + "{\"tab_id\":\"w1:t3\",\"label\":\"shell\",\"status\":\"shell\",\"pane_id\":\"w1:p3\",\"agent\":null,\"title\":\"\"}]}";

    @Test
    public void parsesStateWithNulls() throws Exception {
        List<DeckTab> tabs = DeckTab.parseState(new JSONObject(STATE));
        assertEquals(3, tabs.size());
        assertNull(tabs.get(0).name);
        assertEquals(false, tabs.get(2).hasAgent());
    }

    @Test
    public void findsTabsBySpokenName() throws Exception {
        List<DeckTab> tabs = DeckTab.parseState(new JSONObject(STATE));
        assertEquals("w1:t1", DeckTab.find(tabs, "Taxes").tabId);
        assertEquals("w1:t2", DeckTab.find(tabs, "lofty bot").tabId);
        assertEquals("w1:t2", DeckTab.find(tabs, "lof").tabId);
        assertEquals("w1:t2", DeckTab.find(tabs, "cost basis").tabId);
        assertNull(DeckTab.find(tabs, "nothing here"));
    }
}
