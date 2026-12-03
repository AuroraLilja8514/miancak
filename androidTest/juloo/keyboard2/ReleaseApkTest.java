package juloo.keyboard2;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.SystemClock;
import android.widget.EditText;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.StaleObjectException;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.UiScrollable;
import androidx.test.uiautomator.UiSelector;
import androidx.test.uiautomator.Until;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** An independently debug-signed driver touches the real, non-debuggable APK.
 * Never uses the formal key, internal release objects, or release preference writes. */
@RunWith(AndroidJUnit4.class)
public final class ReleaseApkTest
{
  private static final String APP = "org.miancak.keyboard";
  private Context driver;
  private UiDevice device;
  private Config geometry;

  @Test public void actualSignedRelease() throws Exception
  {
    driver = InstrumentationRegistry.getInstrumentation().getTargetContext();
    assertEquals(APP + ".debug", driver.getPackageName());
    device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
    device.wakeUp(); device.setOrientationNatural();
    // Coordinate oracle uses identical compiled resource defaults in the driver.
    // It does not initialize or modify any preferences in the release package.
    geometry = Config.forPreview(driver, driver.getSharedPreferences("release-geometry", 0));
    String phase = InstrumentationRegistry.getArguments().getString("releasePhase", "verify");
    Throwable primary = null;
    try
    {
      switch (phase)
      {
        case "public-setup":
          assertTrue("Fresh pinned download is mandatory",
              InstrumentationRegistry.getArguments().getString("releaseFreshDownload", "false").equals("true"));
          WanxiangSetupTest.installSignedAppFromNetwork(driver, device, APP, true);
          android.util.Log.i("MiancakReleaseTest", "public-pack-downloaded");
          attestPhase(phase);
          return;
        case "input-ui": verifySignedInputUi(); attestPhase(phase); return;
        case "private-input": checkLearningEditor(true); attestPhase(phase); return;
        case "ordinary-input": checkLearningEditor(false); attestPhase(phase); return;
        case "yaml-import":
          String yaml = InstrumentationRegistry.getArguments().getString("releaseYamlSha", "");
          assertTrue("A pinned YAML fixture is required", yaml.matches("[0-9a-f]{64}"));
          probeConversion("中国");
          android.util.Log.i("MiancakReleaseTest", "yaml-simplified-baseline");
          importTraditionalYaml(yaml);
          android.util.Log.i("MiancakReleaseTest", "yaml-activated");
          probeConversion("中國");
          android.util.Log.i("MiancakReleaseTest", "yaml-traditional-committed");
          attestPhase(phase);
          return;
        case "yaml-rebooted":
          probeConversion("中國");
          android.util.Log.i("MiancakReleaseTest", "yaml-traditional-committed");
          attestPhase(phase);
          return;
        case "prepare": case "verify": case "rebooted": break;
        default: fail("Unknown signed release test phase"); return;
      }
      launch();
      android.util.Log.i("MiancakReleaseTest", "launcher-ready");
      if (phase.equals("prepare")) setPreferenceMarkers();
      else assertPreferenceMarkers();
      android.util.Log.i("MiancakReleaseTest", "preferences-verified");
      boolean setup = InstrumentationRegistry.getArguments().getString("releaseSetup", "false").equals("true");
      if (setup)
      {
        boolean fresh = InstrumentationRegistry.getArguments().getString("releaseFreshDownload", "false").equals("true");
        WanxiangSetupTest.installSignedAppFromNetwork(driver, device, APP, fresh);
        android.util.Log.i("MiancakReleaseTest", fresh ? "public-pack-downloaded" : "online-setup-ready");
      }
      android.net.ConnectivityManager network = driver.getSystemService(android.net.ConnectivityManager.class);
      assertNotNull(network);
      assertNull("Signed receiver check must run offline", network.getActiveNetwork());
      launch();
      focusEditor();
      boolean code8Verify = phase.equals("verify")
          && InstrumentationRegistry.getArguments().getString("releaseCode8", "false").equals("true");
      if ((setup || code8Verify) && "EN".equals(node("miancak_language").getText())) node("miancak_language").click();
      assertTrue(device.wait(Until.hasObject(By.res(APP, "miancak_language").text("中文")), 15000));
      assertEquals("中文", node("miancak_language").getText());
      type("nihao");
      UiObject2 candidate = device.wait(Until.findObject(By.descStartsWith("Candidate 1: ").text("你好")), 180000);
      assertNotNull("Real release did not deploy offline Rime or produce 你好", candidate);
      candidate.click();
      awaitEditor("你好");
      android.util.Log.i("MiancakReleaseTest", "offline-chinese-committed");
      node("miancak_language").click();
      assertTrue(device.wait(Until.hasObject(By.res(APP, "miancak_language").text("EN")), 15000));
      type("hello");
      awaitEditor("你好hello");
      android.util.Log.i("MiancakReleaseTest", "offline-english-committed");
      node("miancak_language").click();
      assertTrue(device.wait(Until.hasObject(By.res(APP, "miancak_language").text("中文")), 15000));
      screenshot(phase + "-actual-release-input");
      device.pressBack();
      assertPreferenceMarkers();
      attestPhase(phase);
    }
    catch (Exception | Error failure)
    {
      primary = failure;
      throw failure;
    }
    finally
    {
      try { screenshot(phase + "-final"); }
      finally { ProgressEvidence.cleanup(primary, device::unfreezeRotation); }
    }
  }

  private static void attestPhase(String phase)
  {
    android.os.Bundle evidence = new android.os.Bundle();
    evidence.putString("miancakSignedPhase", phase);
    InstrumentationRegistry.getInstrumentation().sendStatus(2, evidence);
  }

  private void probeConversion(String expected) throws Exception
  {
    android.net.ConnectivityManager network = driver.getSystemService(android.net.ConnectivityManager.class);
    assertNotNull(network);
    assertNull("Custom YAML must change actual offline input", network.getActiveNetwork());
    launch();
    focusEditor();
    assertTrue(device.wait(Until.hasObject(By.res(APP, "miancak_language").text("中文")), 15000));
    type("zhongguo");
    UiObject2 candidate = device.wait(Until.findObject(By.pkg(APP).descStartsWith("Candidate 1: ").text(expected)), 45000);
    assertNotNull("Expected real candidate after YAML probe: " + expected, candidate);
    candidate.click();
    awaitEditor(expected);
    device.pressBack();
  }

  private void importTraditionalYaml(String hash) throws Exception
  {
    settings();
    String title = driver.getString(R.string.words_title);
    scrollTo(title);
    device.findObject(new UiSelector().packageName(APP).text(title)).click();
    UiObject2 select = device.wait(Until.findObject(By.res(APP, "rime_config_import").enabled(true)), 15000);
    assertNotNull("Shipped Rime YAML import action is missing", select);
    select.click();
    assertTrue("Android file picker is missing", device.wait(Until.hasObject(By.pkg(
        java.util.regex.Pattern.compile(".*documentsui"))), 15000));
    WanxiangSetupTest.choose(device, "wanxiang.custom.yaml");
    android.util.Log.i("MiancakReleaseTest", "yaml-picker-returned");
    String row = "wanxiang.custom.yaml · " + hash.substring(0, 8);
    UiObject2 patch = device.wait(Until.findObject(By.pkg(APP).text(row)), 15000);
    if (patch == null)
    {
      new UiScrollable(new UiSelector().resourceId(APP + ":id/word_tables_list"))
          .scrollIntoView(new UiSelector().packageName(APP).text(row));
      patch = device.findObject(By.pkg(APP).text(row));
    }
    assertNotNull("Imported original has the wrong fingerprint or is missing", patch);
    assertFalse("Import should preserve the active selection", patch.isChecked());
    patch.click();
    android.util.Log.i("MiancakReleaseTest", "yaml-selected");
    UiObject2 apply = device.wait(Until.findObject(By.res(APP, "word_tables_apply").enabled(true)), 15000);
    assertNotNull(apply);
    apply.click();
    assertTrue("Custom YAML activation did not finish",
        device.wait(Until.hasObject(By.res(APP, "word_tables_status").text(driver.getString(R.string.words_ready))), 120000));
  }

  private void verifySignedInputUi() throws Exception
  {
    android.net.ConnectivityManager network = driver.getSystemService(android.net.ConnectivityManager.class);
    assertNotNull(network);
    assertNull("Signed input UI checks must run offline", network.getActiveNetwork());
    android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    ImeTestActivity activity = (ImeTestActivity) instrumentation.startActivitySync(
        new Intent(driver, ImeTestActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    Throwable primary = null;
    try
    {
      assertEquals(APP + "/juloo.keyboard2.Keyboard2",
          android.provider.Settings.Secure.getString(driver.getContentResolver(),
              android.provider.Settings.Secure.DEFAULT_INPUT_METHOD));

      focusReleaseFixture(instrumentation, activity.first);
      type("nihao");
      assertCandidateVisible();
      shiftAndTypeQ(instrumentation, activity.first, "nihao");
      android.util.Log.i("MiancakReleaseTest", "shift-unselected-raw");

      focusReleaseFixture(instrumentation, activity.second);
      type("nihaoshijie");
      assertTrue(device.wait(Until.hasObject(By.res(APP, "miancak_preedit")
          .desc("Pinyin: ni hao shi jie")), 20000));
      openExpandedCandidates();
      tapPartialPrefix();
      assertTrue(device.wait(Until.hasObject(By.res(APP, "miancak_preedit")
          .descStartsWith("Pinyin: 你好")), 15000));
      assertNotNull("Selecting only a prefix must keep the remaining choices open", node("miancak_expanded_candidates"));
      awaitFixtureText(instrumentation, activity.second, "");
      device.pressBack();
      assertTrue(device.wait(Until.gone(By.res(APP, "miancak_expanded_candidates")), 15000));
      awaitFixtureText(instrumentation, activity.second, "");
      shiftAndTypeQ(instrumentation, activity.second, "你好shijie");
      android.util.Log.i("MiancakReleaseTest", "shift-partial-raw");

      // A true lower-panel tap, independent of where the fitter placed 你好.
      instrumentation.runOnMainSync(() -> activity.first.setText(""));
      focusReleaseFixture(instrumentation, activity.first);
      type("shi");
      assertCandidateVisible();
      openExpandedCandidates();
      UiObject2 panel = node("miancak_expanded_candidates");
      UiObject2 choice = null;
      for (int attempt = 0; attempt <= 16; attempt++)
      {
        assertNotNull("Expanded candidate panel went away before the tap", panel);
        choice = panel.findObject(By.descStartsWith("Candidate 80: "));
        if (choice != null && choice.getVisibleBounds().height() > 16) break;
        choice = null;
        if (attempt != 16)
        {
          panel.setGestureMargin(20);
          panel.scroll(androidx.test.uiautomator.Direction.DOWN, .6f);
          panel = node("miancak_expanded_candidates");
        }
      }
      assertNotNull("Expected a physically reachable lower-panel candidate", choice);
      String expected = choice.getText();
      assertNotNull(expected);
      assertFalse(expected.isEmpty());
      tapInSurface(panel, choice);
      awaitFixtureText(instrumentation, activity.first, expected);
      assertTrue("Expanded panel must close after the selected candidate commits",
          device.wait(Until.gone(By.res(APP, "miancak_expanded_candidates")), 15000));
      awaitFixtureText(instrumentation, activity.first, expected);
      android.util.Log.i("MiancakReleaseTest", "expanded-candidate-committed");
    }
    catch (Exception | Error failure) { primary = failure; throw failure; }
    finally { ProgressEvidence.cleanup(primary, () -> instrumentation.runOnMainSync(activity::finish)); }
  }

  private void focusReleaseFixture(android.app.Instrumentation instrumentation, EditText edit)
  {
    UiObject2 field = device.wait(Until.findObject(By.pkg(driver.getPackageName())
        .desc(edit.getContentDescription().toString())), 15000);
    assertNotNull("Synthetic editor was not visible", field);
    field.click();
    instrumentation.runOnMainSync(() -> {
      edit.requestFocus();
      edit.setSelection(edit.getText().length());
    });
    ImeTestFocus.show(instrumentation, driver, edit);
    instrumentation.waitForIdleSync();
    assertNotNull("Production keyboard must be active", node("keyboard_view"));
    UiObject2 language = node("miancak_language");
    assertNotNull(language);
    if ("EN".equals(language.getText())) language.click();
    assertTrue(device.wait(Until.hasObject(By.res(APP, "miancak_language").text("中文")), 15000));
    awaitFixtureText(instrumentation, edit, "");
  }

  private void assertCandidateVisible()
  {
    assertTrue("Input must have a candidate available before acting",
        device.wait(Until.hasObject(By.pkg(APP).descStartsWith("Candidate 1: ")), 45000));
  }

  private void shiftAndTypeQ(android.app.Instrumentation instrumentation, EditText field, String handoff)
  {
    tapGrid(.75f, 2);
    awaitFixtureText(instrumentation, field, handoff);
    assertTrue(device.wait(Until.hasObject(By.res(APP, "miancak_language").text("EN")), 15000));
    type("q");
    awaitFixtureText(instrumentation, field, handoff + "Q");
  }

  private void openExpandedCandidates()
  {
    UiObject2 expand = node("miancak_expand_candidates");
    assertNotNull("Expand candidates control is missing", expand);
    expand.click();
    assertNotNull("Expanded candidate panel did not open", node("miancak_expanded_candidates"));
  }

  private void tapPartialPrefix()
  {
    long end = SystemClock.uptimeMillis() + 15000;
    do
    {
      UiObject2 panel = device.findObject(By.res(APP, "miancak_expanded_candidates"));
      assertNotNull("Panel disappeared before selecting a partial phrase", panel);
      UiObject2 match = panel.findObject(By.descStartsWith("Candidate ").text("你好"));
      if (match != null)
      {
        tapInSurface(panel, match);
        android.util.Log.i("MiancakReleaseTest", "partial-prefix-expanded");
        return;
      }
      UiObject2 compact = device.findObject(By.res(APP, "miancak_compact_candidates"));
      if (compact != null)
      {
        match = compact.findObject(By.descStartsWith("Candidate ").text("你好"));
        if (match != null)
        {
          Rect child = match.getVisibleBounds();
          assertFalse(panel.getVisibleBounds().contains(child.centerX(), child.centerY()));
          tapInSurface(compact, match);
          android.util.Log.i("MiancakReleaseTest", "partial-prefix-compact");
          return;
        }
      }
      SystemClock.sleep(50);
    } while (SystemClock.uptimeMillis() < end);
    fail("Partial phrase was absent from both known candidate surfaces");
  }

  private void tapInSurface(UiObject2 surface, UiObject2 child)
  {
    Rect bounds = child.getVisibleBounds();
    assertFalse("Candidate tap target is not visible", bounds.isEmpty());
    assertTrue("Candidate tap must land inside its surface",
        surface.getVisibleBounds().contains(bounds.centerX(), bounds.centerY()));
    assertTrue(device.click(bounds.centerX(), bounds.centerY()));
  }

  private void awaitFixtureText(android.app.Instrumentation instrumentation, EditText field, String expected)
  {
    String[] actual = {null};
    boolean[] composing = {true};
    long end = SystemClock.uptimeMillis() + 15000;
    do
    {
      instrumentation.runOnMainSync(() -> {
        actual[0] = field.getText().toString();
        composing[0] = android.view.inputmethod.BaseInputConnection.getComposingSpanStart(field.getText()) >= 0;
      });
      if (expected.equals(actual[0]) && !composing[0]) return;
      SystemClock.sleep(50);
    } while (SystemClock.uptimeMillis() < end);
    assertEquals("Synthetic receiver text", expected, actual[0]);
    assertFalse("Expected committed text, not a composing span", composing[0]);
  }

  private void checkLearningEditor(boolean privateInput) throws Exception
  {
    android.net.ConnectivityManager network = driver.getSystemService(android.net.ConnectivityManager.class);
    assertNotNull(network);
    assertNull("Private/ordinary comparison must run offline", network.getActiveNetwork());
    android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    ImeTestActivity activity = (ImeTestActivity) instrumentation.startActivitySync(
        new Intent(driver, ImeTestActivity.class)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    Throwable primary = null;
    try
    {
      // The second field matches the private field's input type without its IME flag.
      ImeTestActivity.RecordingEditText editor = (ImeTestActivity.RecordingEditText)
          (privateInput ? activity.privateField : activity.second);
      instrumentation.runOnMainSync(() -> {
        editor.requestFocus();
        editor.getContext().getSystemService(android.view.inputmethod.InputMethodManager.class)
            .showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
      });
      String editorDescription = privateInput ? "private_editor" : "second_editor";
      UiObject2 editorNode = device.wait(Until.findObject(By.pkg(driver.getPackageName())
          .desc(editorDescription)), 15000);
      assertNotNull("Synthetic receiving editor missing", editorNode);
      editorNode.click();
      assertNotNull("Production IME was not visible on the synthetic editor", node("keyboard_view"));
      long deadline = SystemClock.uptimeMillis() + 15000;
      while (editor.lastConnectionInfo == null && SystemClock.uptimeMillis() < deadline)
        SystemClock.sleep(50);
      android.view.inputmethod.EditorInfo info = editor.lastConnectionInfo;
      assertNotNull("The synthetic editor did not open a real input connection", info);
      assertEquals(android.text.InputType.TYPE_CLASS_TEXT, info.inputType & android.text.InputType.TYPE_MASK_CLASS);
      assertEquals(0, info.inputType & android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
      assertEquals(privateInput, (info.imeOptions
          & android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0);
      String ime = android.provider.Settings.Secure.getString(driver.getContentResolver(),
          android.provider.Settings.Secure.DEFAULT_INPUT_METHOD);
      assertEquals(APP + "/juloo.keyboard2.Keyboard2", ime);
      android.util.Log.i("MiancakReleaseTest", privateInput ? "private-editor-ready" : "ordinary-editor-ready");
      UiObject2 language = node("miancak_language");
      assertNotNull(language);
      if ("EN".equals(language.getText())) language.click();
      assertTrue(device.wait(Until.hasObject(By.res(APP, "miancak_language").text("中文")), 15000));
      type("zhongguo");
      UiObject2 candidate = device.wait(Until.findObject(By.pkg(APP)
          .descStartsWith("Candidate 1: ").text("中国")), 45000);
      assertNotNull("Production Wanxiang did not compose in the synthetic editor", candidate);
      candidate.click();
      assertTrue("The candidate must be committed, not left composing", device.wait(Until.hasObject(
          By.pkg(driver.getPackageName()).desc(editorDescription).text("中国")), 20000));
      assertTrue(device.wait(Until.gone(By.pkg(APP).descStartsWith("Candidate 1: ")), 15000));
      android.util.Log.i("MiancakReleaseTest", privateInput ? "private-committed" : "ordinary-committed");
    }
    catch (Exception | Error failure) { primary = failure; throw failure; }
    finally { ProgressEvidence.cleanup(primary, () -> instrumentation.runOnMainSync(activity::finish)); }
  }

  private void launch()
  {
    driver.startActivity(new Intent().setComponent(new ComponentName(APP, "juloo.keyboard2.LauncherActivity"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    assertNotNull(node("launcher_enable"));
    device.waitForIdle();
  }

  private void settings() throws Exception
  {
    launch();
    assertNotNull(node("btnLaunchSettingsActivity"));
    // Re-resolve at click time: APK replacement can recreate the toolbar
    // after the first accessibility snapshot.
    device.findObject(new UiSelector().packageName(APP)
        .resourceId(APP + ":id/btnLaunchSettingsActivity")).click();
    assertTrue(device.wait(Until.hasObject(By.res("android", "list").pkg(APP)), 15000));
  }

  private void scrollTo(String text) throws Exception
  {
    if (!device.hasObject(By.pkg(APP).text(text)))
      new UiScrollable(new UiSelector().packageName(APP).resourceId("android:id/list").scrollable(true))
          .scrollIntoView(new UiSelector().packageName(APP).text(text));
    assertNotNull("Release preference missing: " + text, device.findObject(By.pkg(APP).text(text)));
  }

  private void setPreferenceMarkers() throws Exception
  {
    settings();
    String theme = driver.getString(R.string.pref_theme);
    scrollTo(theme); device.findObject(By.pkg(APP).text(theme)).click();
    UiObject2 light = device.wait(Until.findObject(By.text(driver.getString(R.string.pref_theme_e_light))), 15000);
    assertNotNull(light); light.click();
    // Explicitly disable Sup even when it is the old version's default. This
    // writes a real user choice, which the later default change must preserve.
    openExtraKeys();
    String title = superscriptTitle();
    scrollTo(title);
    setCheckbox(title, true);
    assertTrue(checkboxChecked(title));
    setCheckbox(title, false);
    assertFalse(checkboxChecked(title));
    device.pressBack(); device.pressBack();
  }

  private UiObject2 findCheckbox(String title)
  {
    UiObject2 row = device.findObject(By.pkg(APP).text(title));
    for (int i=0; i<5 && row!=null; i++)
    {
      UiObject2 box = row.findObject(By.checkable(true));
      if (box != null) return box;
      row = row.getParent();
    }
    return null;
  }

  /** Preference rows can be rebound after a click; never keep their old nodes. */
  private boolean checkboxChecked(String title)
  {
    long until = SystemClock.uptimeMillis() + 5000;
    do
    {
      try
      {
        UiObject2 box = findCheckbox(title);
        if (box != null) return box.isChecked();
      }
      catch (StaleObjectException changed) { /* Resolve the current row again. */ }
      SystemClock.sleep(100);
    } while (SystemClock.uptimeMillis() < until);
    throw new AssertionError("Release checkbox missing or unstable: " + title);
  }

  private void setCheckbox(String title, boolean expected)
  {
    long until = SystemClock.uptimeMillis() + 5000;
    boolean clicked = false;
    do
    {
      try
      {
        UiObject2 box = findCheckbox(title);
        if (box != null)
        {
          if (box.isChecked() == expected) return;
          // A successful click is issued at most once. Re-read the state while
          // the row settles instead of accidentally toggling it a second time.
          if (!clicked) { box.click(); clicked = true; }
        }
      }
      catch (StaleObjectException changed) { /* Resolve the current row again. */ }
      SystemClock.sleep(100);
    } while (SystemClock.uptimeMillis() < until);
    throw new AssertionError("Release checkbox did not become " + expected + ": " + title);
  }

  private void assertPreferenceMarkers() throws Exception
  {
    settings();
    String theme = driver.getString(R.string.pref_theme);
    scrollTo(theme);
    // A preference title can be visible while its summary is below the
    // viewport (notably Android 6). Inspect the actual selected list value.
    device.findObject(By.pkg(APP).text(theme)).click();
    assertTrue("Explicit theme lost across release installation/reboot",
        device.wait(Until.hasObject(By.text(driver.getString(R.string.pref_theme_e_light))
            .checked(true)), 15000));
    device.pressBack();
    openExtraKeys();
    String title = superscriptTitle();
    scrollTo(title);
    assertFalse("Explicitly disabled Sup was reset by a later default", checkboxChecked(title));
    device.pressBack(); device.pressBack();
  }

  private void openExtraKeys() throws Exception
  {
    String entry=driver.getString(R.string.pref_extra_keys_title);
    scrollTo(entry);device.findObject(By.pkg(APP).text(entry)).click();
    // Both the parent settings screen and the child PreferenceScreen use
    // android:id/list. Wait for content unique to the child, not the parent
    // list that can still be visible while the dialog is opening.
    String childMarker=driver.getString(R.string.pref_extra_keys_custom);
    assertTrue("Extra-key settings did not open",
        device.wait(Until.hasObject(By.pkg(APP).text(childMarker)),15000));
  }

  private String superscriptTitle()
  {
    return KeyValue.getKeyByName("superscript").getString()+" ("+
        driver.getString(R.string.key_descr_superscript)+")";
  }

  private UiObject2 node(String id)
  { return device.wait(Until.findObject(By.res(APP,id)),15000); }

  private void focusEditor() throws Exception
  {
    if (device.findObject(By.res(APP,"launcher_tryhere_area"))==null)
      new UiScrollable(new UiSelector().scrollable(true)).scrollIntoView(
          new UiSelector().resourceId(APP + ":id/launcher_tryhere_area"));
    UiObject2 editor=node("launcher_tryhere_area"); assertNotNull(editor); editor.click();
    assertNotNull("Actual release keyboard absent",node("keyboard_view"));
  }

  private void type(String text)
  {
    String[] rows={"qwertyuiop","asdfghjkl","zxcvbnm"};
    for(char character:text.toCharArray())
    {
      boolean found=false;
      for(int row=0;row<rows.length;row++)
      {
        int column=rows[row].indexOf(character);if(column<0)continue;
        tapGrid(column+(row==0?.5f:row==1?1f:2f), row);found=true;break;
      }
      assertTrue("Unsupported synthetic key",found);
    }
  }

  private void tapGrid(float column, int row)
  {
    UiObject2 keyboard = node("keyboard_view");
    assertNotNull("Production keyboard missing before a physical tap", keyboard);
    Rect bounds = keyboard.getVisibleBounds();
    float width = (bounds.width() - 2 * geometry.horizontal_margin) / 10f;
    float height = Math.min(geometry.keyboard_rows_height_pixels,
        (geometry.screenHeightPixels - geometry.keyboard_rows_height_pixels) / 3.95f);
    int x = Math.round(bounds.left + geometry.horizontal_margin + column * width);
    int y = Math.round(bounds.top + geometry.marginTop + (row + .5f) * height);
    assertTrue("Touch target must be inside the production keyboard", bounds.contains(x, y));
    assertTrue(device.click(x, y));
  }

  private void awaitEditor(String expected)
  {
    assertTrue("Actual signed APK did not commit expected text: "+expected,
        device.wait(Until.hasObject(By.res(APP,"launcher_tryhere_area").text(expected)),20000));
  }

  /** Optional private failure evidence must never replace a receiver assertion. */
  private void screenshot(String name)
  {
    try
    {
      File directory = driver.getExternalFilesDir("release-results");
      if (directory == null) directory = new File(driver.getCacheDir(), "release-results");
      if (!directory.isDirectory() && !directory.mkdirs()) throw new java.io.IOException("result directory");
      if (!device.takeScreenshot(new File(directory, name + ".png")))
        android.util.Log.w("MiancakReleaseTest", "optional-screenshot-unavailable");
      device.dumpWindowHierarchy(new File(directory, name + ".xml"));
    }
    catch (Exception optionalEvidenceFailure)
    {
      android.util.Log.w("MiancakReleaseTest", "optional-ui-evidence-unavailable: "
          + optionalEvidenceFailure.getClass().getSimpleName());
    }
  }
}
