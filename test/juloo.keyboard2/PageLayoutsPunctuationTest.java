package juloo.keyboard2;

import java.util.Arrays;
import juloo.keyboard2.input.PageConfig;
import org.junit.Test;
import static org.junit.Assert.*;

public class PageLayoutsPunctuationTest
{
  private static KeyboardData.Key key(String center, String nw, String ne, String sw, String se, int flags)
  {
    KeyValue[] values = new KeyValue[9];
    String[] names = {center, nw, ne, sw, se};
    for (int slot = 0; slot < names.length; slot++)
      if (names[slot] != null) values[slot] = KeyValue.getKeyByName(names[slot]);
    return new KeyboardData.Key(values, null, flags, 1, 0, null, KeyboardData.Key.Role.Normal);
  }

  private static KeyboardData layout(KeyboardData.Key... keys)
  {
    return new KeyboardData(Arrays.asList(new KeyboardData.Row(Arrays.asList(keys), 1, 0)), keys.length,
        null, "latin", null, "test", false, false, false);
  }

  @Test public void chineseMainPutsBothFormsOnTheOriginalKeys()
  {
    KeyboardData data = layout(key("c", "。", "<", ".", null, 0), key("v", "，", ">", ",", null, 0),
        key("n", "；", ":", ";", null, 0));
    KeyboardData chinese = PageLayouts.links(data, "zh", new PageConfig(null, null), true);
    char[] expected = {'《', '》', '：'};
    for (int col = 0; col < expected.length; col++)
    {
      KeyboardData.Key original = data.rows.get(0).keys.get(col), actual = chinese.rows.get(0).keys.get(col);
      assertEquals(KeyValue.makeCharKey(expected[col]), actual.keys[2]);
      assertSame(original.keys[2], actual.keys[4]);
      assertNull(original.keys[4]); // Shared definition has not been mutated.
      for (int slot : new int[]{0, 1, 3, 5, 6, 7, 8}) assertSame(original.keys[slot], actual.keys[slot]);
    }
  }

  @Test public void englishFnAndPhoneticPagesKeepTheirExistingCorners()
  {
    KeyboardData.Key original = key("c", "。", "<", ".", null, 0);
    KeyboardData data = layout(original);
    for (String page : new String[]{"en", "en_fn", "zh_fn", "pinyin", "pinyin_finals", "zhuyin", "symbols"})
      assertSame(original, PageLayouts.links(data, page, new PageConfig(null, null), true).rows.get(0).keys.get(0));
  }

  @Test public void chineseMainDoesNotReplaceAnOccupiedOrLocalizedCustomCorner()
  {
    KeyboardData.Key occupied = key("c", null, "<", null, "°", 0);
    KeyboardData.Key localized = key("n", null, ":", null, null, KeyboardData.Key.F_LOC << 2);
    KeyboardData data = PageLayouts.links(layout(occupied, localized), "zh", new PageConfig(null, null), true);
    assertSame(occupied, data.rows.get(0).keys.get(0));
    assertSame(localized, data.rows.get(0).keys.get(1));
  }

  @Test public void customTextLayoutKeepsExplicitAsciiOnChineseMain()
  {
    // Represents c="d", ne="&lt;" with no se in a complete custom XML layout.
    KeyboardData.Key literal = key("d", null, "<", null, null, 0);
    KeyboardData.Key onStockLetter = key("c", null, "<", null, null, 0);
    KeyboardData data = layout(literal, onStockLetter);
    KeyboardData chinese = PageLayouts.links(data, "zh", new PageConfig(null, null), false);
    assertSame(literal, chinese.rows.get(0).keys.get(0));
    assertSame(onStockLetter, chinese.rows.get(0).keys.get(1));
    assertEquals(KeyValue.makeCharKey('<'), chinese.rows.get(0).keys.get(0).keys[2]);
    assertNull(chinese.rows.get(0).keys.get(0).keys[4]);
  }
}
