package juloo.keyboard2;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import juloo.keyboard2.prefs.LayoutsPreference;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static juloo.keyboard2.ProgressEvidence.Stage.*;

@RunWith(AndroidJUnit4.class)
public class ImeInteractionTest
{
  private Instrumentation instrumentation;
  private UiDevice device;
  private Context context;
  private ImeTestActivity activity;
  private String pkg;
  private float keyWidth, rowHeight, left, top;

  @Test public void touchMixedInputAndEditorLifecycles() throws Exception
  {
    ProgressEvidence progress = AndroidProgressEvidence.start(
        InstrumentationRegistry.getInstrumentation().getTargetContext(),
        InstrumentationRegistry.getArguments().getString("restartOnly", "false").equals("true")
          ? ProgressEvidence.Run.RESTART : ProgressEvidence.Run.INTERACTIONS);
    try { runWithProgress(progress); }
    finally { progress.close(); }
  }

  private void runWithProgress(ProgressEvidence progress) throws Exception
  {
    progress.mark(START);
    // Keep the Fn probe and subsequent lifecycle scenario in one target
    // process. Ending a separate instrumentation force-stops the active IME
    // and races Android's asynchronous fallback/rebind before this fixture.
    if (!InstrumentationRegistry.getArguments().getString("restartOnly", "false").equals("true"))
    {
      progress.scope(ProgressEvidence.Scope.FN); progress.mark(FN_ENTER);
      new FnInteractionTest().pairedVariantsDeliverFunctionEventsAndKeepSharedControls();
      progress.mark(FN_RETURN);
      progress.scope(ProgressEvidence.Scope.SYMBOL); progress.mark(SYMBOL_ENTER);
      new SymbolInteractionTest(progress).categoriesPagesWidthsAndControlsDeliverActualText();
      progress.mark(SYMBOL_RETURN);
    }
    progress.scope(ProgressEvidence.Scope.PAGE_EDITOR); progress.mark(PAGE_EDITOR_ENTER);
    new PageEditorInteractionTest().editAndVerify(InstrumentationRegistry.getArguments().getString("restartOnly", "false").equals("true"));
    progress.mark(PAGE_EDITOR_RETURN);
    progress.scope(ProgressEvidence.Scope.LIFECYCLE); progress.mark(LIFECYCLE_ENTER);
    instrumentation = InstrumentationRegistry.getInstrumentation();
    context = instrumentation.getTargetContext();
    pkg = context.getPackageName();
    device = UiDevice.getInstance(instrumentation);
    device.wakeUp();
    device.setOrientationNatural();
    instrumentation.runOnMainSync(() -> {
      SharedPreferences settings = DirectBootAwarePreferences.get_shared_preferences(context);
      MiancakPreferences.initialize(settings);
      SharedPreferences.Editor prefs = settings.edit();
      prefs.putString("physical_keyboard_behavior", "show").putBoolean("miancak_chinese", true)
        .putString("number_row", "no_number_row").putString("number_entry_layout", "number").putString("pages_last_text", "zh");
      LayoutsPreference.save_to_preferences(prefs,
          Collections.singletonList(new LayoutsPreference.NamedLayout("miancak_qwerty")));
      prefs.commit();
    });
    device.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1");
    device.executeShellCommand("ime enable " + pkg + "/juloo.keyboard2.Keyboard2");
    device.executeShellCommand("ime set " + pkg + "/juloo.keyboard2.Keyboard2");
    activity = (ImeTestActivity)instrumentation.startActivitySync(new Intent(context, ImeTestActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    String output = "";
    Throwable primary = null;
    try
    {
      focus(activity.first);
      ensureChinese();
      Rect chineseGeometry = keyboard().getVisibleBounds();
      long began = SystemClock.elapsedRealtime();
      type("nihao");
      String first = candidate();
      assertTrue(first.matches(".*[\\u3400-\\u9fff].*"));
      screenshot("chinese-candidates");
      if (InstrumentationRegistry.getArguments().getString("restartOnly", "false").equals("true"))
      {
        gesture('c', -1, -1);
        awaitText(activity.first, first + "。");
        gesture('q', -1, -1); awaitText(activity.first, first + "。测试");
        screenshot("process-restart");
        return;
      }
      gesture('c', -1, -1); // Explicit full-width full stop, NW of c.
      output += first + "。";
      awaitText(activity.first, output);
      type("nihao"); first = candidate();
      gesture('c', -1, 1); // ASCII period, SW of the same key.
      output += first + ".";
      awaitText(activity.first, output);
      type("di"); first = candidate();
      gesture('e', 1, -1); // Literal 3, never candidate number 3.
      output += first + "3";
      awaitText(activity.first, output);
      // Default Chinese NW punctuation and sequential, one-finger Shift pairs.
      gesture('z', -1, -1); gesture('x', -1, -1); gesture('b', -1, -1);
      gesture('n', -1, -1); tap(0.75f, 2); gesture('n', -1, -1);
      gesture(0.75f, 2, -1, -1); gesture(9.25f, 2, -1, -1);
      output += "、！？；：（）"; awaitText(activity.first, output);
      tap(0.75f, 2); gesture(0.75f, 2, -1, -1);
      tap(0.75f, 2); gesture(9.25f, 2, -1, -1);
      tap(0.75f, 2); gesture('x', -1, -1);
      tap(0.75f, 2); gesture('b', -1, -1);
      output += "()!?"; awaitText(activity.first, output);
      for(int variant=0;variant<2;variant++)
      {
        if(variant==1){tap(2.25f,3);assertTrue(device.wait(Until.hasObject(By.res(pkg,"keyboard_view").descStartsWith("Page: zh_fn;")),15000));}
        gesture('k',-1,-1);gesture('k',1,-1);tap(.75f,2);gesture('k',-1,-1);tap(.75f,2);gesture('k',1,-1);
        output+="（）()";awaitText(activity.first,output);
      }
      tap(2.25f,3);assertTrue(device.wait(Until.hasObject(By.res(pkg,"keyboard_view").descStartsWith("Page: zh;")),15000));
      gesture('m', -1, -1);
      tap(0.75f, 2); gesture('m', -1, -1);
      tap(0.75f, 2); gesture('m', -1, 1);
      tap(0.75f, 2); gesture('m', 1, -1);
      gesture('m', 1, 1);
      output += "’'‘“”"; awaitText(activity.first, output);
      // The visible Chinese quote separates xi'an without committing xi.
      type("xi"); candidate(); gesture('m', -1, -1); type("an");
      first = candidate();
      assertEquals("西安", first);
      assertEquals(output, text(activity.first));
      gesture(0.75f, 2, 1, -1);
      output += "xi'an"; awaitText(activity.first, output); awaitMode("EN");
      type("ok"); output += "ok"; awaitText(activity.first, output);
      gesture(0.75f, 2, 1, -1); awaitMode("中文");
      screenshot("chinese-punctuation-and-separator");
      // The Chinese shortcut is separate from Fn and confirms the old
      // composition before entering literal phonetic text.
      type("nihao"); String phoneticCandidate = candidate();
      gesture(5f, 3, -1, -1);
      awaitPage("pinyin"); output += phoneticCandidate; awaitText(activity.first, output); awaitIdlePreedit();
      tap('n'); gesture('i', -1, 1); output += "nǐ"; awaitText(activity.first, output);
      gesture(0.75f, 2, 1, -1); awaitPage("zh");
      device.pressBack();
      instrumentation.startActivitySync(new Intent(context, PageSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      device.wait(Until.findObject(By.desc("Choose phonetic entry")), 15000).click();
      device.wait(Until.findObject(By.text(context.getString(R.string.page_zhuyin))), 15000).click();
      assertTrue(device.wait(Until.hasObject(By.desc("Choose phonetic entry").textContains(context.getString(R.string.page_zhuyin))), 15000));
      assertEquals("zhuyin", PagePreferences.load(DirectBootAwarePreferences.get_shared_preferences(context)).phoneticEntry);
      resumeEditor(); ensureChinese(); gesture(5f, 3, -1, -1); awaitPage("zhuyin");
      phoneticGesture("zhuyin", 0, 6, 0, 0); phoneticGesture("zhuyin", 2, 0, -1, 1);
      output += "ㄋㄧˇ"; awaitText(activity.first, output);
      phoneticGesture("zhuyin", 3, 0, 1, -1); awaitPage("zh");
      instrumentation.runOnMainSync(() -> PagePreferences.save(DirectBootAwarePreferences.get_shared_preferences(context),
          PagePreferences.load(DirectBootAwarePreferences.get_shared_preferences(context)).withPhoneticEntry("pinyin")));
      screenshot("phonetic-entry-and-return");
      // The chooser preserves preedit. Its explicit Chinese Fn variant has
      // the same policy as the main layout and preserves it too.
      type("nihao"); String beforePages = candidate();
      gesture(9.15f, 3, 1, 1);
      assertNotNull(find("miancak_page_chooser"));
      assertEquals(output, text(activity.first));
      screenshot("page-chooser");
      choosePage("zh_fn");
      assertTrue(keyboard().getContentDescription().contains("Fn: true"));
      assertEquals(beforePages, candidate());
      tap(2.25f, 3);
      assertTrue(keyboard().getContentDescription().startsWith("Page: zh;"));
      assertEquals(beforePages, candidate());
      tap(2.25f, 3);
      assertTrue(keyboard().getContentDescription().startsWith("Page: zh_fn;"));
      screenshot("fn-variant-active");
      device.pressBack();
      assertTrue(keyboard().getContentDescription().startsWith("Page: zh;"));
      assertEquals(beforePages, candidate());
      // Symbols has a fixed literal-input policy, independent of the route
      // used to enter it. Entry confirms the old Chinese composition once.
      gesture(9.15f, 3, 1, 1); choosePage("symbols");
      output += beforePages; awaitText(activity.first, output); awaitIdlePreedit();
      assertTrue(keyboard().getContentDescription().contains("Fn: false"));
      tap(2.25f, 3);
      assertTrue(keyboard().getContentDescription().startsWith("Page: symbols;"));
      device.pressBack();
      gesture(9.15f, 3, 1, 1); choosePage("greek");
      assertTrue(keyboard().getContentDescription().startsWith("Page: greek;"));
      tap(0.5f, 0); output += "θ"; awaitText(activity.first, output);
      screenshot("greek-page");
      device.pressBack();
      type("nihao"); String emojiCandidate = candidate();
      gesture(9.15f, 3, 1, 1); choosePage("emoji");
      assertNull(device.findObject(By.desc("Open layout chooser")));
      assertNotNull(device.wait(Until.findObject(By.desc("Controls: emoji")), 15000)); screenshot("emoji-page");
      UiObject2 grid = find("emoji_grid"); assertNotNull(grid);
      assertFalse(grid.getChildren().isEmpty());
      UiObject2 emoji = grid.getChildren().get(0); String emojiText = emoji.getText();
      assertNotNull(emojiText); emoji.click();
      output += emojiCandidate + emojiText; awaitText(activity.first, output); awaitIdlePreedit();
      paneChooser("emoji"); choosePage("clipboard");
      assertNull(device.findObject(By.desc("Open layout chooser")));
      assertNotNull(device.wait(Until.findObject(By.desc("Controls: clipboard")), 15000)); screenshot("clipboard-page");
      paneChooser("clipboard"); choosePage("zh");
      assertTrue(keyboard().getContentDescription().startsWith("Page: zh;"));
      type("nihao"); String clipboardCandidate = candidate();
      find("miancak_pages").click(); choosePage("clipboard");
      UiObject2 history = find("miancak_clipboard_history"); assertNotNull(history);
      if (!history.isChecked()) history.click();
      String clipboardText = "剪贴板α🙂";
      instrumentation.runOnMainSync(() -> ((android.content.ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE))
          .setPrimaryClip(android.content.ClipData.newPlainText("APK test", clipboardText)));
      UiObject2 paste = null;
      for (int attempt = 0; attempt < 8; attempt++)
      {
        paste = device.findObject(By.res(pkg, "clipboard_entry_paste"));
        if (paste != null && paste.getVisibleBounds().height() > 16) break;
        UiObject2 clips = find("miancak_clipboard_scroll"); assertNotNull(clips);
        clips.setGestureMargin(4); clips.scroll(androidx.test.uiautomator.Direction.DOWN, 0.8f);
      }
      assertNotNull(device.wait(Until.findObject(By.res(pkg, "clipboard_entry_text").text(clipboardText)), 15000));
      assertNotNull(paste); paste.click();
      output += clipboardCandidate + clipboardText; awaitText(activity.first, output); awaitIdlePreedit();
      screenshot("clipboard-composition-paste");
      pinOlderClipboardKeepsCurrent(clipboardText);
      UiObject2 clips = find("miancak_clipboard_scroll"); clips.setGestureMargin(4);
      clips.scroll(androidx.test.uiautomator.Direction.UP, 1f);
      history = find("miancak_clipboard_history"); if (history.isChecked()) history.click();
      device.pressBack();
      assertTrue(device.wait(Until.hasObject(By.res(pkg, "keyboard_view").descStartsWith("Page: zh;")), 15000));
      // Edit through the shipped settings and visual editor, then use the
      // resulting actual key on the IME. The restart phase reuses this edit.
      device.pressBack();
      instrumentation.startActivitySync(new Intent(context, PageSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      UiObject2 editLayout = device.wait(Until.findObject(By.desc("Edit layout: zh")), 15000);
      assertNotNull(editLayout); editLayout.click();
      assertNotNull(device.wait(Until.findObject(By.desc("Layout preview: zh")), 15000));
      // The compact preview replaced the former per-key buttons. Exercise its
      // accessible list here; the preceding editor scenario tests gestures.
      new androidx.test.uiautomator.UiScrollable(new androidx.test.uiautomator.UiSelector()
          .resourceId(pkg + ":id/miancak_editor_vertical"))
        .scrollIntoView(new androidx.test.uiautomator.UiSelector().description("Choose key and position"));
      device.wait(Until.findObject(By.desc("Choose key and position")), 15000).click();
      new androidx.test.uiautomator.UiScrollable(new androidx.test.uiautomator.UiSelector().className("android.widget.ListView"))
        .scrollIntoView(new androidx.test.uiautomator.UiSelector().textStartsWith("1:1 · "));
      UiObject2 firstKey = device.wait(Until.findObject(By.textStartsWith("1:1 · ")), 15000);
      assertNotNull(firstKey); firstKey.click();
      screenshot("visual-key-editor");
      device.wait(Until.findObject(By.res(context.getPackageName(), "miancak_position_nw")), 15000).click();
      device.wait(Until.findObject(By.text(context.getString(R.string.page_literal))), 15000).click();
      UiObject2 value = device.wait(Until.findObject(By.desc("Key output text")), 15000);
      assertNotNull(value); value.setText("测试");
      device.findObject(By.res("android", "button1")).click();
      device.wait(Until.findObject(By.desc("Save layout")), 15000).click();
      resumeEditor(); ensureChinese();
      gesture('q', -1, -1); output += "测试"; awaitText(activity.first, output);
      screenshot("edited-key-output");
      find("miancak_pages").click(); choosePage("pinyin");
      tap('n'); gesture('i', -1, 1); tap(5f, 3);
      tap('h'); gesture('a', -1, 1); tap('o');
      tap(7.75f, 3); output += "nǐ hǎo。"; awaitText(activity.first, output);
      for (int[] direction : new int[][] {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}}) gesture('a', direction[0], direction[1]);
      for (int[] direction : new int[][] {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}}) gesture('v', direction[0], direction[1]);
      output += "āáǎàǖǘǚǜ"; awaitText(activity.first, output); screenshot("pinyin-tones");
      find("miancak_pages").click(); choosePage("pinyin_finals");
      phoneticGesture("pinyin_finals", 3, 1, 1, 1); output += "uì"; awaitText(activity.first, output);
      screenshot("pinyin-finals");
      find("miancak_pages").click(); choosePage("zhuyin");
      phoneticGesture("zhuyin", 0, 6, 0, 0);
      phoneticGesture("zhuyin", 2, 0, -1, 1);
      output += "ㄋㄧˇ"; awaitText(activity.first, output); screenshot("zhuyin-text");
      device.pressBack();
      assertTrue(keyboard().getContentDescription().startsWith("Page: zh;"));
      device.pressBack();
      instrumentation.startActivitySync(new Intent(context, PageSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      new androidx.test.uiautomator.UiScrollable(new androidx.test.uiautomator.UiSelector().scrollable(true))
        .scrollIntoView(new androidx.test.uiautomator.UiSelector().description("Edit Fn variant: zh"));
      device.findObject(By.desc("Edit Fn variant: zh")).click();
      assertNotNull(device.wait(Until.findObject(By.desc("Layout preview: zh_fn")), 15000));
      device.wait(Until.findObject(By.desc("Cancel layout edit")), 15000).click();
      resumeEditor(); ensureChinese();
      tap(2.25f, 3);
      assertTrue(keyboard().getContentDescription().equals("Page: zh_fn; Fn: true"));
      screenshot("paired-fn-editor-return");
      tap(2.25f, 3); assertTrue(keyboard().getContentDescription().startsWith("Page: zh;"));
      // Candidate strip scrolls; expansion starts at rank one and loads later ranks.
      type("shi"); String pageOne = candidate();
      UiObject2 compact = find("miancak_compact_candidates");
      assertTrue("Compact row must contain a fitting prefix", compact.getChildren().size() > 0);
      assertNull(device.findObject(By.res(pkg,"miancak_previous_candidates")));assertNull(device.findObject(By.res(pkg,"miancak_next_candidates")));
      assertTrue("Reduced spacing should show more than three short items",compact.getChildren().size()>=4);
      UiObject2 strip=find("miancak_candidate_scroll");assertNotNull(strip);
      strip.setGestureMargin(8);strip.scroll(androidx.test.uiautomator.Direction.RIGHT,.8f);device.waitForIdle();
      screenshot("candidate-strip-scrolled");
      Rect inputBounds = find("miancak_input_surface").getVisibleBounds();
      find("miancak_expand_candidates").click();
      assertNotNull(find("miancak_expanded_candidates"));
      assertEquals("Expansion must keep the allocated keyboard height", inputBounds, find("miancak_input_surface").getVisibleBounds());
      screenshot("expanded-candidates");
      assertEquals(pageOne, candidate());
      output = commitExpandedCandidate(activity.first, output, scrollToExpandedRank(80));
      type("shi"); candidate();
      find("miancak_expand_candidates").click();
      assertNotNull(find("miancak_expanded_candidates"));
      device.pressBack();
      assertTrue(device.wait(Until.gone(By.res(pkg, "miancak_expanded_candidates")), 15000));
      assertNotNull(keyboard());
      assertEquals(output, text(activity.first));
      find("miancak_expand_candidates").click();
      output = selectVisibleExpandedCandidate(activity.first, output);
      output = verifyExpandedPartialSelection(activity.first, output);
      type("shi"); candidate();
      find("miancak_cancel").click(); awaitIdlePreedit();
      assertEquals(output, text(activity.first));
      // Space confirms once, while Backspace edits preedit before editor text.
      type("nihao"); first = candidate(); tap(5f, 3);
      output += first; awaitText(activity.first, output); awaitIdlePreedit();
      type("q"); candidate(); tap(9.25f, 2); awaitIdlePreedit();
      assertEquals(output, text(activity.first));
      // Multiline Enter commits the candidate before the editor newline.
      type("nihao"); first = candidate(); tap(9.15f, 3);
      output += first + "\n"; awaitText(activity.first, output); awaitIdlePreedit();
      tap(0.75f, 2); tap('q'); // One-finger Shift latch, then q.
      output += "Q"; awaitText(activity.first, output);
      assertEquals("中文", language().getText());
      type("nihao"); candidate();
      find("miancak_cancel").click();
      awaitIdlePreedit();
      assertEquals(output, text(activity.first));
      // One-finger long-press locks Shift; a later tap unlocks it.
      pointGeometry();
      int sx = Math.round(left + keyWidth * 0.75f), sy = Math.round(top + rowHeight * 2.5f);
      device.swipe(sx, sy, sx, sy, 170);
      tap('q'); tap('q'); output += "QQ"; awaitText(activity.first, output);
      tap(0.75f, 2);
      type("nihao"); first = candidate();
      language().click(); // Unselected input becomes raw English, not the first candidate.
      output += "nihao"; awaitText(activity.first, output);
      awaitMode("EN");
      Rect englishGeometry = keyboard().getVisibleBounds();
      assertEquals(chineseGeometry, englishGeometry);
      type("hello"); tap(5f, 3); output += "hello "; awaitText(activity.first, output);
      tap(9.25f, 2); output = output.substring(0, output.length() - 1); awaitText(activity.first, output);
      screenshot("mixed-input");
      language().click(); awaitMode("中文");
      type("nihao"); candidate();
      tap(0.75f, 2); // Completed center Shift hands off raw letters, preserving its capital latch.
      output += "nihao"; awaitText(activity.first, output); awaitMode("EN");
      tap('q'); output += "Q"; awaitText(activity.first, output);
      assertEquals("EN", language().getText());
      language().click(); awaitMode("中文");
      // An existing composition survives keyboard-view recreation for a theme change.
      type("nihao"); first = candidate();
      instrumentation.runOnMainSync(() -> DirectBootAwarePreferences.get_shared_preferences(context).edit().putString("theme", "light").commit());
      assertEquals(first, candidate());
      find("miancak_cancel").click(); awaitIdlePreedit();
      // A field switch cancels uncommitted text rather than leaking it into either editor.
      type("nihao"); candidate();
      find("miancak_expand_candidates").click();
      assertNotNull(find("miancak_expanded_candidates"));
      focus(activity.second);
      assertTrue(device.wait(Until.gone(By.res(pkg, "miancak_expanded_candidates")), 15000));
      awaitText(activity.first, output);
      awaitText(activity.second, "");
      type("di"); first = candidate();
      device.findObject(By.descStartsWith("Candidate 1: ")).click();
      awaitText(activity.second, first);
      type("nihao"); candidate();
      instrumentation.runOnMainSync(() -> activity.second.setSelection(0));
      awaitIdlePreedit();
      assertEquals(first, text(activity.second));
      // Password/numeric editors disable the engine, including explicit language toggles.
      focus(activity.password); awaitMode("EN");
      assertFalse(language().isEnabled());
      type("secret"); awaitText(activity.password, "secret");
      focus(activity.number); awaitMode("EN");
      assertFalse(language().isEnabled());
      // Numeric layout has six width units and four rows: 1/2/3 are row three.
      Rect numberBounds = keyboard().getVisibleBounds();
      Config numericConfig = Config.globalConfig();
      float numericWidth = (numberBounds.width() - 2 * numericConfig.horizontal_margin) / 6f;
      float numericRow = Math.min(numericConfig.keyboard_rows_height_pixels,
          (numericConfig.screenHeightPixels - numericConfig.keyboard_rows_height_pixels) / 3.95f);
      for (float column : new float[] { 2f, 3f, 4f })
        device.click(Math.round(numberBounds.left + numericConfig.horizontal_margin + column * numericWidth),
            Math.round(numberBounds.top + numericConfig.marginTop + 2.5f * numericRow));
      awaitText(activity.number, "123");
      // A no-learning text field still supports Chinese composition.
      focus(activity.privateField); ensureChinese();
      android.view.inputmethod.EditorInfo privateEditor =
          ((ImeTestActivity.RecordingEditText)activity.privateField).lastConnectionInfo;
      assertNotNull("The no-learning editor must open a real IME connection", privateEditor);
      assertEquals("NO_SUGGESTIONS would mask a regression in the explicit privacy flag", 0,
          privateEditor.inputType & android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
      assertTrue((privateEditor.imeOptions &
          android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0);
      type("nihao"); first = candidate(); gesture('c', -1, -1);
      awaitText(activity.privateField, first + "。");
      screenshot("private-field");
      // Rotation creates a fresh editor generation and cancels uncommitted preedit.
      type("nihao"); candidate();
      find("miancak_expand_candidates").click();
      assertNotNull(find("miancak_expanded_candidates"));
      device.setOrientationLeft();
      awaitOrientation(android.content.res.Configuration.ORIENTATION_LANDSCAPE);
      assertTrue(device.wait(Until.hasObject(By.res(pkg, "keyboard_view")), 15000));
      assertTrue(device.wait(Until.gone(By.res(pkg, "miancak_expanded_candidates")), 15000));
      awaitIdlePreedit();
      Rect landscapeChinese = keyboard().getVisibleBounds();
      screenshot("rotation-landscape");
      language().click(); awaitMode("EN");
      assertEquals(landscapeChinese, keyboard().getVisibleBounds());
      screenshot("rotation-landscape-english");
      language().click(); awaitMode("中文");
      activity = (ImeTestActivity)instrumentation.startActivitySync(new Intent(context, ImeTestActivity.class)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
      focus(activity.first); ensureChinese();
      String landscapeOutput = "";
      for (int repeat = 0; repeat < 2; repeat++)
      {
        type("shi"); candidate();
        find("miancak_expand_candidates").click();
        landscapeOutput = repeat == 0 ? commitExpandedCandidate(activity.first, landscapeOutput, scrollToExpandedRank(80))
            : selectVisibleExpandedCandidate(activity.first, landscapeOutput);
      }
      device.setOrientationNatural();
      awaitOrientation(android.content.res.Configuration.ORIENTATION_PORTRAIT);
      assertTrue(device.wait(Until.hasObject(By.res(pkg, "keyboard_view")), 15000));
      screenshot("rotation");
      // Exercise a real WebView InputConnection as well as standard EditText.
      // The original Activity reference may be obsolete after rotation: reopen a fresh fixture.
      activity = (ImeTestActivity)instrumentation.startActivitySync(new Intent(context, ImeTestActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
      instrumentation.runOnMainSync(() -> activity.openWebEditor());
      long loadDeadline = SystemClock.uptimeMillis() + 15000;
      while (!activity.webReady && SystemClock.uptimeMillis() < loadDeadline) SystemClock.sleep(30);
      assertTrue(activity.webReady);
      UiObject2 web = device.wait(Until.findObject(By.clazz("android.webkit.WebView")), 15000);
      assertNotNull(web);
      Rect webBounds = web.getVisibleBounds();
      float density = context.getResources().getDisplayMetrics().density;
      device.click(webBounds.left + Math.round(40 * density), webBounds.top + Math.round(80 * density));
      assertTrue(device.wait(Until.hasObject(By.res(pkg, "keyboard_view")), 15000));
      ensureChinese();
      type("nihao"); first = candidate(); gesture('c', -1, -1);
      awaitWeb(first + "。");
      screenshot("web-editor");
      File metrics = new File(TestEvidence.directory(context), "interaction-metrics.txt");
      try (FileOutputStream stream = new FileOutputStream(metrics))
      {
        stream.write(("Complete touch/lifecycle scenario ms=" + (SystemClock.elapsedRealtime() - began) + "\nEmulator API=" + android.os.Build.VERSION.SDK_INT + "\n").getBytes(StandardCharsets.UTF_8));
      }
    }
    catch (Exception | Error failure) { primary = failure; throw failure; }
    finally
    {
      progress.mark(FINALLY_ENTER);
      try
      {
        progress.mark(EVIDENCE_ENTER);
        try { screenshot("final-state"); progress.mark(EVIDENCE_RETURN); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        catch (Exception | AssertionError unavailable)
        { android.util.Log.w("MiancakInteractions", "optional-final-ui-evidence-unavailable"); }
        catch (Error fatal) { if (primary == null) { primary = fatal; throw fatal; } }
      }
      finally
      {
        ProgressEvidence.cleanup(primary, () -> {
          progress.mark(TEARDOWN_ENTER);
          device.unfreezeRotation();
          progress.mark(TEARDOWN_RETURN);
        });
        progress.mark(FINALLY_RETURN);
      }
    }
    progress.mark(LIFECYCLE_RETURN);
  }

  private UiObject2 find(String id) { return device.wait(Until.findObject(By.res(pkg, id)), 10000); }
  private void awaitPage(String page)
  { assertTrue(device.wait(Until.hasObject(By.res(pkg, "keyboard_view").descStartsWith("Page: " + page + ";")), 15000)); }
  private void paneChooser(String page)
  {
    UiObject2 controls = device.wait(Until.findObject(By.desc("Controls: " + page)), 15000);
    assertNotNull(controls);
    Rect bounds = controls.getVisibleBounds(); Config config = Config.globalConfig();
    KeyboardData data = PageLayouts.base(context.getResources(), page);
    float unit = (bounds.width() - 2 * config.horizontal_margin) / data.keysWidth;
    KeyboardData.KeyPos position = data.getKeys().get(KeyValue.getKeyByName("layout_picker"));
    KeyboardData.Key key = data.rows.get(0).keys.get(position.col);
    float x = bounds.left + config.horizontal_margin;
    for (int c = 0; c < position.col; c++) x += data.rows.get(0).keys.get(c).width * unit;
    x += key.width * unit / 2;
    float row = (bounds.height() - config.marginTop) / data.keysHeight;
    float y = bounds.top + config.marginTop + data.rows.get(0).height * row / 2;
    assertTrue(device.swipe(Math.round(x), Math.round(y), Math.round(x + key.width * unit * .55f), Math.round(y + row * .65f), 12));
    assertNotNull(find("miancak_page_chooser"));
  }
  private void phoneticGesture(String page, int row, int col, int dx, int dy)
  {
    KeyboardData data = PageLayouts.base(context.getResources(), page);
    Config config = Config.globalConfig(); Rect bounds = keyboard().getVisibleBounds();
    float unit = (bounds.width() - 2 * config.horizontal_margin) / data.keysWidth;
    float rowSize = Math.min(config.keyboard_rows_height_pixels, (config.screenHeightPixels - config.keyboard_rows_height_pixels) / data.keysHeight);
    float x = bounds.left + config.horizontal_margin, y = bounds.top + config.marginTop;
    for (int r = 0; r < row; r++) y += (data.rows.get(r).height + data.rows.get(r).shift) * rowSize;
    KeyboardData.Row line = data.rows.get(row); y += (line.shift + line.height / 2) * rowSize;
    for (int c = 0; c < col; c++) x += (line.keys.get(c).width + line.keys.get(c).shift) * unit;
    KeyboardData.Key key = line.keys.get(col); x += (key.shift + key.width / 2) * unit;
    if (dx == 0 && dy == 0) assertTrue(device.click(Math.round(x), Math.round(y)));
    else assertTrue(device.swipe(Math.round(x), Math.round(y), Math.round(x + dx * key.width * unit * 0.85f), Math.round(y + dy * rowSize * 0.65f), 12));
  }
  private void choosePage(String id) throws Exception
  {
    // Scroll the same IME window node used by the visible-page assertions.
    UiObject2 choice = null;
    for (int attempt = 0; attempt < 28; attempt++)
    {
      choice = device.wait(Until.findObject(By.desc("Choose page: " + id)), 400);
      if (choice != null && choice.getVisibleBounds().height() > 16) break;
      UiObject2 chooser = find("miancak_page_chooser"); assertNotNull(chooser);
      chooser.setGestureMargin(Math.round(32 * context.getResources().getDisplayMetrics().density));
      chooser.scroll(attempt < 14 ? androidx.test.uiautomator.Direction.DOWN : androidx.test.uiautomator.Direction.UP,
          0.5f, Math.round(120 * context.getResources().getDisplayMetrics().density));
      device.waitForIdle();
    }
    assertNotNull("Enabled page is unreachable: " + id, choice); choice.click();
    assertTrue(device.wait(Until.gone(By.res(pkg, "miancak_page_chooser")), 15000));
  }
  private UiObject2 language() { return find("miancak_language"); }
  private UiObject2 keyboard() { return find("keyboard_view"); }
  private void awaitMode(String mode) { assertTrue(device.wait(Until.hasObject(By.res(pkg, "miancak_language").text(mode)), 15000)); }
  private void ensureChinese() { if (!language().getText().equals("中文")) language().click(); awaitMode("中文"); }
  private String candidate()
  {
    long end = SystemClock.uptimeMillis() + 20000;
    long stableSince = 0;
    String previous = "", status = "";
    while (SystemClock.uptimeMillis() < end)
    {
      try
      {
        UiObject2 node = device.findObject(By.descStartsWith("Candidate 1: "));
        UiObject2 preedit = device.findObject(By.res(pkg, "miancak_preedit"));
        status = preedit == null ? "keyboard is absent" : preedit.getText();
        String value = node == null ? "" : node.getText();
        if (!value.equals(previous)) { previous = value; stableSince = SystemClock.uptimeMillis(); }
        if (!value.isEmpty() && SystemClock.uptimeMillis() - stableSince >= 250) return value;
      }
      catch (androidx.test.uiautomator.StaleObjectException ex)
      {
        stableSince = SystemClock.uptimeMillis();
      }
      SystemClock.sleep(30);
    }
    fail("No stable Chinese candidate; preedit=" + status);
    return "";
  }
  private void awaitCandidate(String text, boolean equal)
  {
    long end = SystemClock.uptimeMillis() + 15000;
    String value = candidate();
    while (value.equals(text) != equal && SystemClock.uptimeMillis() < end)
    {
      SystemClock.sleep(30);
      value = candidate();
    }
    assertEquals("Unexpected candidate page", equal, value.equals(text));
  }
  private void awaitIdlePreedit() { assertTrue(device.wait(Until.gone(By.descStartsWith("Pinyin: ")), 15000)); }

  private String selectVisibleExpandedCandidate(EditText editor, String output)
  {
    UiObject2 panel = find("miancak_expanded_candidates");
    assertNotNull(panel);
    UiObject2 choice = panel.wait(Until.findObject(By.descStartsWith("Candidate ")), 15000);
    assertNotNull("The reopened candidate pane must offer a visible choice", choice);
    return commitExpandedCandidate(editor, output, choice);
  }

  private UiObject2 scrollToExpandedRank(int rank)
  {
    for (int attempt = 0; attempt <= 16; attempt++)
    {
      UiObject2 panel = find("miancak_expanded_candidates");
      assertNotNull(panel);
      UiObject2 choice = panel.findObject(By.descStartsWith("Candidate " + rank + ": "));
      if (choice != null && choice.getVisibleBounds().height() > 16) return choice;
      if (attempt == 16) break;
      panel.setGestureMargin(20);
      panel.scroll(androidx.test.uiautomator.Direction.DOWN, .6f);
    }
    throw new AssertionError("Expanded candidate rank " + rank + " was not reachable");
  }

  private String commitExpandedCandidate(EditText editor, String output, UiObject2 choice)
  {
    String expected = output + choice.getText();
    tapInsideExpandedPanel(choice);
    try
    {
      awaitText(editor, expected);
      assertTrue("The panel must close after confirmed receiver commit",
          device.wait(Until.gone(By.res(pkg, "miancak_expanded_candidates")), 15000));
      assertEquals("The expanded tap must commit once", expected, text(editor));
    }
    catch (AssertionError failure)
    {
      try
      {
        boolean open = device.hasObject(By.res(pkg, "miancak_expanded_candidates"));
        boolean preedit = device.hasObject(By.descStartsWith("Pinyin: "));
        failure.addSuppressed(new AssertionError("Expanded tap state: panel=" + open +
            ", preedit=" + preedit + ", unchanged receiver=" + output.equals(text(editor))));
      }
      catch (RuntimeException | AssertionError diagnosticFailed) { failure.addSuppressed(diagnosticFailed); }
      throw failure;
    }
    return expected;
  }

  private void tapInsideExpandedPanel(UiObject2 choice)
  {
    UiObject2 panel = find("miancak_expanded_candidates");
    assertNotNull("Tap must be in the expanded panel", panel);
    Rect bounds = choice.getVisibleBounds();
    assertTrue("Choice center is outside the expanded panel",
        panel.getVisibleBounds().contains(bounds.centerX(), bounds.centerY()));
    assertTrue(device.click(bounds.centerX(), bounds.centerY()));
  }

  private String verifyExpandedPartialSelection(EditText editor, String output)
  {
    type("nihaoshijie");
    assertTrue(device.wait(Until.hasObject(By.res(pkg, "miancak_preedit").desc("Pinyin: ni hao shi jie")), 20000));
    find("miancak_expand_candidates").click();
    UiObject2 panel = find("miancak_expanded_candidates");
    assertNotNull(panel);
    // The compact prefix and lower-panel rows are disjoint. The fitted count
    // varies with width and font size; rank-80 coverage stays lower-panel-only.
    UiObject2 prefix = null, surface = null;
    String scope = "";
    long end = SystemClock.uptimeMillis() + 15000;
    do
    {
      panel = device.findObject(By.res(pkg, "miancak_expanded_candidates"));
      assertNotNull("Expanded panel closed before prefix selection", panel);
      prefix = panel.findObject(By.descStartsWith("Candidate ").text("你好"));
      surface = panel; scope = "expanded";
      if (prefix == null)
      {
        surface = device.findObject(By.res(pkg, "miancak_compact_candidates"));
        if (surface != null) prefix = surface.findObject(By.descStartsWith("Candidate ").text("你好"));
        scope = "compact";
      }
      if (prefix == null) SystemClock.sleep(50);
    }
    while (prefix == null && SystemClock.uptimeMillis() < end);
    assertNotNull("The prefix must be present in a known candidate surface", prefix);
    android.util.Log.i("MiancakInteractions", "partial-prefix-surface=" + scope);
    if (scope.equals("expanded")) tapInsideExpandedPanel(prefix);
    else
    {
      Rect bounds = prefix.getVisibleBounds();
      assertTrue("Compact prefix center must be inside the compact strip",
          surface.getVisibleBounds().contains(bounds.centerX(), bounds.centerY()));
      assertFalse("Compact prefix center must not overlap the expanded panel",
          panel.getVisibleBounds().contains(bounds.centerX(), bounds.centerY()));
      assertTrue(device.click(bounds.centerX(), bounds.centerY()));
    }
    assertTrue(device.wait(Until.hasObject(By.res(pkg, "miancak_preedit").descStartsWith("Pinyin: 你好")), 15000));
    assertNotNull("Selecting a partial phrase keeps the remaining choices open", find("miancak_expanded_candidates"));
    awaitText(editor, output);
    device.pressBack();
    assertTrue(device.wait(Until.gone(By.res(pkg, "miancak_expanded_candidates")), 15000));
    assertEquals(output, text(editor));
    tap(0.75f, 2);
    String expected = output + "你好shijie";
    awaitText(editor, expected);
    awaitMode("EN");
    ensureChinese();
    return expected;
  }
  private void awaitOrientation(int expected)
  {
    long end = SystemClock.uptimeMillis() + 15000;
    while (context.getResources().getConfiguration().orientation != expected && SystemClock.uptimeMillis() < end) SystemClock.sleep(30);
    assertEquals(expected, context.getResources().getConfiguration().orientation);
  }
  private void resumeEditor()
  {
    instrumentation.runOnMainSync(() -> activity.startActivity(new Intent(activity, ImeTestActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)));
    assertTrue("Editor activity did not resume after settings", device.wait(Until.hasObject(By.desc("first_editor")), 15000));
    device.waitForIdle();
    instrumentation.runOnMainSync(() -> {
      for (android.app.Activity resumed : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
          .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED))
        if (resumed instanceof ImeTestActivity) activity = (ImeTestActivity)resumed;
    });
    focus(activity.first);
  }
  private void focus(EditText edit)
  {
    UiObject2 field = device.wait(Until.findObject(By.desc(edit.getContentDescription().toString())), 15000);
    assertNotNull("Editor field is not visible", field); field.click();
    instrumentation.runOnMainSync(() -> {
      edit.requestFocus(); edit.setSelection(edit.getText().length());
    });
    ImeTestFocus.show(instrumentation,context,edit);
    instrumentation.waitForIdleSync();
    assertNotNull("Selected IME did not appear for the visible editor", keyboard());
    device.waitForIdle();
  }
  private String text(EditText edit)
  {
    String[] result = { "" };
    instrumentation.runOnMainSync(() -> result[0] = edit.getText().toString());
    return result[0];
  }

  /** Actual pin button and system clipboard; runs only in the prepared full
   * interaction guest, after the existing composition-paste assertions. */
  private void pinOlderClipboardKeepsCurrent(String older) throws Exception
  {
    String newer = "MIANCAK newer clipboard β🙂";
    android.content.ClipboardManager clipboard =
      (android.content.ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE);
    SharedPreferences pins = context.getSharedPreferences("pinned_clipboards", Context.MODE_PRIVATE);
    String savedPins = pins.getString("pinned", null);
    Throwable primaryFailure = null;
    try
    {
      instrumentation.runOnMainSync(() -> clipboard.setPrimaryClip(
          android.content.ClipData.newPlainText("Synthetic pin regression", newer)));
      assertNotNull(device.wait(Until.findObject(By.res(pkg, "clipboard_entry_text").text(newer)), 15000));
      assertPrimaryClipboard(clipboard, newer);
      UiObject2 entry = clipboardEntry("clipboard_entry_text", older);
      UiObject2 pin = entry.getParent().findObject(By.res(pkg, "clipboard_entry_addpin"));
      assertNotNull(pin); pin.click();
      UiObject2 pinned = clipboardEntry("clipboard_pin_text", older);
      assertPrimaryClipboard(clipboard, newer);
      org.json.JSONArray saved = new org.json.JSONArray(pins.getString("pinned", "[]"));
      boolean contains = false;
      for (int i = 0; i < saved.length(); i++) contains |= older.equals(saved.getString(i));
      assertTrue("Pin button must persist the selected older text", contains);
      UiObject2 remove = pinned.getParent().findObject(By.res(pkg, "clipboard_pin_remove"));
      assertNotNull(remove); remove.click();
      UiObject2 confirm = device.wait(Until.findObject(By.res("android", "button1")), 15000);
      assertNotNull(confirm); confirm.click();
      assertTrue(device.wait(Until.gone(By.res(pkg, "clipboard_pin_text").text(older)), 15000));
      assertPrimaryClipboard(clipboard, newer);
    }
    catch (Exception | Error failure)
    {
      primaryFailure = failure;
      throw failure;
    }
    finally
    {
      try
      {
        SharedPreferences.Editor restore = pins.edit();
        if (savedPins == null) restore.remove("pinned"); else restore.putString("pinned", savedPins);
        assertTrue("Restore synthetic pinned-clipboard fixture", restore.commit());
        instrumentation.runOnMainSync(() -> clipboard.setPrimaryClip(
            android.content.ClipData.newPlainText("APK test", older)));
      }
      catch (Exception | Error cleanup)
      {
        if (primaryFailure != null) primaryFailure.addSuppressed(cleanup); else throw cleanup;
      }
    }
  }

  private UiObject2 clipboardEntry(String resource, String text) throws Exception
  {
    new androidx.test.uiautomator.UiScrollable(new androidx.test.uiautomator.UiSelector()
        .resourceId(pkg + ":id/miancak_clipboard_scroll")).scrollIntoView(
          new androidx.test.uiautomator.UiSelector().resourceId(pkg + ":id/" + resource).text(text));
    UiObject2 entry = device.wait(Until.findObject(By.res(pkg, resource).text(text)), 15000);
    assertNotNull(entry); assertTrue("Clipboard entry must be visible", entry.getVisibleBounds().height() > 16);
    return entry;
  }

  private void assertPrimaryClipboard(android.content.ClipboardManager clipboard, String expected)
  {
    instrumentation.runOnMainSync(() -> {
      android.content.ClipData current = clipboard.getPrimaryClip();
      assertNotNull("Focused test app must read the actual primary clipboard", current);
      assertEquals(1, current.getItemCount());
      assertEquals(expected, String.valueOf(current.getItemAt(0).getText()));
    });
  }
  private void awaitText(EditText edit, String expected)
  {
    long end = SystemClock.uptimeMillis() + 15000;
    while (SystemClock.uptimeMillis() < end && !text(edit).equals(expected)) SystemClock.sleep(30);
    assertEquals(expected, text(edit));
  }
  private void pointGeometry()
  {
    Rect bounds = keyboard().getVisibleBounds();
    Config config = Config.globalConfig();
    keyWidth = (bounds.width() - 2 * config.horizontal_margin) / 10f;
    left = bounds.left + config.horizontal_margin;
    top = bounds.top + config.marginTop;
    rowHeight = Math.min(config.keyboard_rows_height_pixels,
        (config.screenHeightPixels - config.keyboard_rows_height_pixels) / 3.95f);
  }
  private float[] position(char c)
  {
    String[] rows = { "qwertyuiop", "asdfghjkl", "zxcvbnm" };
    for (int row = 0; row < rows.length; row++)
    {
      int index = rows[row].indexOf(c);
      if (index >= 0) return new float[] { index + (row == 0 ? 0.5f : row == 1 ? 1f : 2f), row };
    }
    throw new AssertionError(c);
  }
  private void tap(char c) { float[] p = position(c); tap(p[0], (int)p[1]); }
  private void tap(float column, int row)
  {
    pointGeometry();
    assertTrue(device.click(Math.round(left + column * keyWidth), Math.round(top + (row + 0.5f) * rowHeight)));
  }
  private void type(String text) { for (char c : text.toCharArray()) tap(c); }
  private void gesture(char c, int dx, int dy)
  {
    float[] p = position(c);
    gesture(p[0], (int)p[1], dx, dy);
  }
  private void gesture(float column, int row, int dx, int dy)
  {
    pointGeometry();
    int x = Math.round(left + column * keyWidth), y = Math.round(top + (row + 0.5f) * rowHeight);
    assertTrue(device.swipe(x, y, Math.round(x + dx * keyWidth * 0.85f), Math.round(y + dy * rowHeight * 0.65f), 12));
  }
  private void awaitWeb(String expected) throws Exception
  {
    long end = SystemClock.uptimeMillis() + 15000;
    String value = "";
    while (SystemClock.uptimeMillis() < end)
    {
      CountDownLatch latch = new CountDownLatch(1);
      String[] result = { "" };
      instrumentation.runOnMainSync(() -> activity.web.evaluateJavascript("document.getElementById('t').value", text -> { result[0] = text; latch.countDown(); }));
      assertTrue(latch.await(5, TimeUnit.SECONDS));
      value = result[0];
      if (value.equals(org.json.JSONObject.quote(expected))) return;
      SystemClock.sleep(30);
    }
    assertEquals(org.json.JSONObject.quote(expected), value);
  }
  private void screenshot(String name) throws Exception
  {
    // Editor/DOM assertions can finish before their next frame is presented.
    // Use Choreographer rather than the cached Activity, which rotation replaces.
    instrumentation.waitForIdleSync();
    device.waitForIdle();
    CountDownLatch rendered = new CountDownLatch(1);
    instrumentation.runOnMainSync(() -> {
      android.view.Choreographer frames = android.view.Choreographer.getInstance();
      frames.postFrameCallback(first -> frames.postFrameCallback(second -> rendered.countDown()));
    });
    assertTrue("UI frames did not advance before screenshot", rendered.await(5, TimeUnit.SECONDS));
    instrumentation.waitForIdleSync();
    device.waitForIdle();
    File directory = TestEvidence.directory(context);
    assertTrue(directory.isDirectory() || directory.mkdirs());
    assertTrue("Screenshot capture failed: " + name, device.takeScreenshot(new File(directory, name + ".png")));
    device.dumpWindowHierarchy(new File(directory, name + ".xml"));
  }
}
