package app.herdrdeck;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class HudTextTest {
    @Test
    public void hardWrapsAndDropsTrailingBlankLines() {
        List<String> lines = HudText.wrap("abcdefgh\n\nxy  \n\n\n", 3);
        assertEquals(Arrays.asList("abc", "def", "gh", "", "xy"), lines);
    }

    @Test
    public void windowTakesTailAndClampsScrollBack() {
        List<String> lines = Arrays.asList("1", "2", "3", "4", "5");
        assertEquals(Arrays.asList("4", "5"), HudText.window(lines, 2, 0));
        assertEquals(Arrays.asList("2", "3"), HudText.window(lines, 2, 2));
        assertEquals(Arrays.asList("1", "2"), HudText.window(lines, 2, 99));
        assertEquals(3, HudText.maxScrollBack(5, 2));
    }
}
