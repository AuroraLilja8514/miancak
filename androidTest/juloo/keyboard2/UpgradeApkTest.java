package juloo.keyboard2;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Same driver runs against old and new APKs. Only the upgrade fixture seeds
 * a retiring selection; fresh-install tests never seed preferences. */
@RunWith(AndroidJUnit4.class)
public final class UpgradeApkTest
{
  private Instrumentation instrumentation;
  private Context context;
  private UiDevice device;
  private String pkg;
  private SharedPreferences prefs(Context ctx)
  { return ctx.getSharedPreferences(pkg + "_preferences", Context.MODE_PRIVATE); }
  private SharedPreferences canonical()
  { return prefs(Build.VERSION.SDK_INT >= 24 ? context.createDeviceProtectedStorageContext() : context); }
  private Context[] stores()
  { return Build.VERSION.SDK_INT >= 24 ? new Context[] {context, context.createDeviceProtectedStorageContext()} : new Context[] {context}; }
  private File marker() { return new File(context.getFilesDir(), "rime/user/upgrade-marker"); }

  @Test public void migrationAndRealInputAcrossApkReplacement() throws Exception
  {
    instrumentation = InstrumentationRegistry.getInstrumentation();
    context = instrumentation.getTargetContext(); pkg = context.getPackageName();
    device = UiDevice.getInstance(instrumentation); device.wakeUp(); device.setOrientationNatural();
    String phase = InstrumentationRegistry.getArguments().getString("upgradePhase", "verify");
    assertEquals(phase.equals("prepare") ? 3 : BuildConfig.VERSION_CODE, context.getPackageManager().getPackageInfo(pkg, 0).versionCode);
    Throwable primary = null;
    try
    {
      if (phase.equals("prepare"))
      {
        for (Context store : stores())
          prefs(store).edit().putInt("version", 4).putString("layouts", "[\"miancak_qwerty\"]")
            .putBoolean("need_migration", false).putBoolean("miancak_chinese", true)
            .putString("physical_keyboard_behavior", "show").putString("number_row", "no_number_row")
            .putBoolean("lock_double_tap", false).commit();
        assertFalse(canonical().contains("split_layout"));
        // Inflate the real old Settings screen rather than pretending that a
        // saved old default proves the user actively chose it.
        SettingsActivity oldSettings = (SettingsActivity)instrumentation.startActivitySync(
            new Intent().setClassName(pkg, "juloo.keyboard2.SettingsActivity")
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try
        {
          instrumentation.runOnMainSync(() -> assertEquals("wide",
              ((android.preference.ListPreference)oldSettings.findPreference("split_layout")).getValue()));
          assertEquals("wide", canonical().getString("split_layout", ""));
          assertFalse(canonical().getBoolean("extra_key_superscript", true));
          assertFalse(canonical().getBoolean("extra_key_subscript", true));
        }
        finally { instrumentation.runOnMainSync(oldSettings::finish); instrumentation.waitForIdleSync(); }
      }
      else
      {
        assertEquals("baseline-0.3.0", canonical().getString("upgrade_marker", ""));
        assertFalse(canonical().getBoolean("lock_double_tap", true));
        assertEquals("Old automatically saved split policy must survive replacement/reboot",
            "wide", canonical().getString("split_layout", ""));
        assertFalse(canonical().getBoolean("extra_key_superscript", true));
        assertFalse(canonical().getBoolean("extra_key_subscript", true));
        byte[] bytes = new byte[4];
        try (FileInputStream input = new FileInputStream(marker())) { assertEquals(4, input.read(bytes)); }
        assertEquals("kept", new String(bytes, StandardCharsets.UTF_8));
        String learned = readLearnedText();
        assertTrue("Old real learning entry must exist before opening the new IME",
            userDictionaryContains(new File(context.getFilesDir(), "rime/user"), learned.getBytes(StandardCharsets.UTF_8), false));
        learningReport(phase, learned);
        verifyImportedSelection();
      }
      selectThroughShippedLauncher();
      instrumentation.startActivitySync(new Intent().setClassName(pkg, "juloo.keyboard2.ImeTestActivity")
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
      UiObject2 editor = device.wait(Until.findObject(By.desc("first_editor")), 15000);
      assertNotNull(editor); editor.click();
      assertNotNull(device.wait(Until.findObject(By.res(pkg, "keyboard_view")), 15000));
      for (char c : "nihao".toCharArray()) tap(c, false);
      UiObject2 candidate = device.wait(Until.findObject(By.descStartsWith("Candidate 1: ")), 20000);
      assertNotNull(candidate); SystemClock.sleep(400);
      candidate = device.findObject(By.descStartsWith("Candidate 1: "));
      String text = candidate.getText(); assertTrue(text.matches(".*[\\u3400-\\u9fff].*"));
      candidate.click(); tap('c', true);
      assertTrue(device.wait(Until.hasObject(By.desc("first_editor").text(text + "。")), 15000));
      screenshot("upgrade-" + phase + "-input");
      assertTrue(new File(context.getFilesDir(), "rime/user").isDirectory());
      if (phase.equals("prepare"))
      {
        assertTrue("Old APK must actually persist the selected entry",
            userDictionaryContains(new File(context.getFilesDir(), "rime/user"), text.getBytes(StandardCharsets.UTF_8), false));
        try (FileOutputStream out = new FileOutputStream(new File(context.getFilesDir(), "upgrade-learned-text")))
        { out.write(text.getBytes(StandardCharsets.UTF_8)); out.getFD().sync(); }
        learningReport(phase, text);
        prepareImportedSelection();
        try (FileOutputStream out = new FileOutputStream(marker())) { out.write("kept".getBytes(StandardCharsets.UTF_8)); out.getFD().sync(); }
        for (Context store : stores())
          prefs(store).edit().putString("layouts", "[\"latn_dvorak\"]").putString("upgrade_marker", "baseline-0.3.0")
            .putString("upgrade_previous_layouts", prefs(store).getString("miancak_previous_layouts", ""))
            .putInt("current_layout_portrait", 0).putInt("current_layout_landscape", 0).putInt("miancak_layout_version", 0)
            .putInt("pages_version", 1).putString("pages_fn_zh", "pinyin").putString("pages_fn_en", "clipboard")
            .putString("page_customization", "{\"zh\":{\"0:0:1\":\":literal:'保留'\"}}").commit();
        screenshot("upgrade-old-retired-selection");
      }
      else
      {
        assertEquals(canonical().getString("upgrade_previous_layouts", ""), canonical().getString("miancak_previous_layouts", ""));
        assertEquals("[\"miancak_qwerty\"]", canonical().getString("layouts", ""));
        assertEquals(1, canonical().getInt("miancak_layout_version", 0));
        assertFalse(canonical().getBoolean("lock_double_tap", true));
        assertEquals(2, canonical().getInt("pages_version", 0));
        org.json.JSONObject previous = new org.json.JSONObject(canonical().getString("pages_v1_backup", ""));
        assertEquals("pinyin", previous.getString("fn_zh"));
        assertEquals("clipboard", previous.getString("fn_en"));
        assertEquals("zh_fn", PagePreferences.load(canonical()).fn("zh"));
        assertEquals(":literal:'保留'", PageKeyOverrides.load(canonical()).action("zh", 0, 0, 1, false));
      }
    }
    catch (Exception | Error failure) { primary = failure; throw failure; }
    finally
    {
      try { screenshot("upgrade-" + phase + "-final"); }
      catch (Error fatal) { if (primary == null) { primary = fatal; throw fatal; } }
      finally { ProgressEvidence.cleanup(primary, device::unfreezeRotation); }
    }
  }
  private String readLearnedText() throws Exception
  {
    try (FileInputStream input = new FileInputStream(new File(context.getFilesDir(), "upgrade-learned-text")))
    {
      byte[] bytes = new byte[1024]; int count = input.read(bytes); assertTrue(count > 0);
      return new String(bytes, 0, count, StandardCharsets.UTF_8);
    }
  }
  private void prepareImportedSelection() throws Exception
  {
    Context assets = InstrumentationRegistry.getInstrumentation().getContext();
    instrumentation.runOnMainSync(() -> juloo.keyboard2.input.WordTableRuntime.run(context, true, store -> {
      java.util.List<juloo.keyboard2.input.WordTableStore.Source> sources = new java.util.ArrayList<>();
      for (String name : new String[] {"8105.dict.yaml", "miancak_addon.dict.yaml"})
        sources.add(new juloo.keyboard2.input.WordTableStore.Source() {
          public String filename() { return name; }
          public java.io.InputStream open() throws Exception { return assets.getAssets().open("word-tables/" + name); }
        });
      store.importTables(sources); String base = null, addon = null;
      for (juloo.keyboard2.input.WordTableStore.Entry entry : store.view().entries)
      { if (entry.name.equals("8105")) base = entry.id; if (entry.name.equals("miancak_addon")) addon = entry.id; }
      assertNotNull(base); assertNotNull(addon); store.apply(base, java.util.Collections.singletonList(addon));
      org.json.JSONObject expected = new org.json.JSONObject().put("base", base).put("addon", addon)
        .put("slot", store.view().selection.slot).put("packaged", juloo.keyboard2.input.RimeData.bundled(context).shared.getName());
      try (FileOutputStream out = new FileOutputStream(new File(context.getFilesDir(), "upgrade-word-selection.json")))
      { out.write(expected.toString().getBytes(StandardCharsets.UTF_8)); out.getFD().sync(); }
    }));
    final boolean[] busy = {true}; long deadline = SystemClock.uptimeMillis() + 120000;
    do
    {
      instrumentation.runOnMainSync(() -> busy[0] = juloo.keyboard2.input.WordTableRuntime.busy);
      if (!busy[0]) break; SystemClock.sleep(30);
    } while (SystemClock.uptimeMillis() < deadline);
    assertFalse("Old vocabulary maintenance did not finish", busy[0]);
    assertEquals("", juloo.keyboard2.input.WordTableRuntime.error);
    verifyImportedSelection();
  }
  private void verifyImportedSelection() throws Exception
  {
    org.json.JSONObject expected;
    try (FileInputStream in = new FileInputStream(new File(context.getFilesDir(), "upgrade-word-selection.json")))
    { byte[] bytes = new byte[4096]; int count = in.read(bytes); assertTrue(count > 0); expected = new org.json.JSONObject(new String(bytes, 0, count, StandardCharsets.UTF_8)); }
    juloo.keyboard2.input.WordTableStore store = new juloo.keyboard2.input.WordTableStore(context);
    // currentPaths performs an update rebuild against the new packaged hash.
    store.currentPaths(); juloo.keyboard2.input.WordTableStore.Selection selected = store.view().selection;
    assertEquals(expected.getString("base"), selected.base);
    assertEquals(java.util.Collections.singletonList(expected.getString("addon")), selected.extras);
    if (!expected.getString("packaged").equals(juloo.keyboard2.input.RimeData.bundled(context).shared.getName()))
      assertNotEquals("Changed packaged data must rebuild without discarding custom vocabulary", expected.getString("slot"), selected.slot);
  }
  private boolean userDictionaryContains(File file, byte[] needle, boolean database) throws Exception
  {
    database |= file.getName().contains(".userdb");
    if (file.isDirectory())
    { for (File child : file.listFiles()) if (userDictionaryContains(child, needle, database)) return true; return false; }
    if (!database || file.length() > 8 * 1024 * 1024) return false;
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    try (FileInputStream input = new FileInputStream(file))
    { byte[] bytes = new byte[8192]; int count; while ((count = input.read(bytes)) != -1) out.write(bytes, 0, count); }
    byte[] bytes = out.toByteArray();
    outer: for (int i = 0; i <= bytes.length - needle.length; i++)
    { for (int j = 0; j < needle.length; j++) if (bytes[i + j] != needle[j]) continue outer; return true; }
    return false;
  }
  private void learningReport(String phase, String learned) throws Exception
  {
    File directory = TestEvidence.directory(context);
    org.json.JSONObject report = new org.json.JSONObject().put("phase", phase).put("learnedText", learned)
      .put("persistedEntryObserved", true).put("checkedBeforeOpeningUpdatedIme", !phase.equals("prepare"));
    try (FileOutputStream out = new FileOutputStream(new File(directory, "upgrade-learning-" + phase + ".json")))
    { out.write(report.toString(2).getBytes(StandardCharsets.UTF_8)); }
  }
  /** Prepare only the old-APK fixture. Never repair enablement in verify or
   * reboot phases: those phases must prove retained state after replacement. */
  private void ensureBaselineEnabled() throws Exception
  {
    String component = pkg + "/juloo.keyboard2.Keyboard2";
    InputMethodManager manager = (InputMethodManager)context.getSystemService(Context.INPUT_METHOD_SERVICE);
    long deadline = SystemClock.uptimeMillis() + 15000;
    boolean requested = false;
    while (SystemClock.uptimeMillis() < deadline)
    {
      for (InputMethodInfo method : manager.getEnabledInputMethodList())
        if (component.equals(method.getId())) return;
      if (!requested)
        for (InputMethodInfo method : manager.getInputMethodList())
          if (component.equals(method.getId()))
          {
            android.util.Log.i("MIANCAK-Test", "Preparing old-APK enabled-state precondition after instrumentation start");
            device.executeShellCommand("ime enable " + component); requested = true; break;
          }
      SystemClock.sleep(100);
    }
    screenshot("upgrade-baseline-enable-precondition");
    fail("Old-APK fixture did not enter Android's enabled IME list");
  }

  private void selectThroughShippedLauncher() throws Exception
  {
    boolean restored = !InstrumentationRegistry.getArguments().getString("upgradePhase", "verify").equals("prepare");
    if (!restored) ensureBaselineEnabled();
    instrumentation.startActivitySync(new Intent().setClassName(pkg, "juloo.keyboard2.LauncherActivity")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    awaitLauncher();
    if (restored)
    {
      // am instrument force-stops its target. The host has already asserted
      // retained default/enabled IME state before starting this instrumentation.
      String component = pkg + "/juloo.keyboard2.Keyboard2";
      InputMethodManager manager = (InputMethodManager)
          context.getSystemService(Context.INPUT_METHOD_SERVICE);
      String alternate = null;
      for (InputMethodInfo method : manager.getEnabledInputMethodList())
      {
        boolean keyboard = false;
        for (int i = 0; i < method.getSubtypeCount(); i++)
        {
          InputMethodSubtype subtype = method.getSubtypeAt(i);
          if ("keyboard".equals(subtype.getMode()) && !subtype.isAuxiliary()) keyboard = true;
        }
        if (!method.getId().equals(component) && keyboard
            && method.getId().matches("[a-zA-Z0-9_./]+")) { alternate = method.getId(); break; }
      }
      assertNotNull("Upgrade fixture needs an enabled non-auxiliary fallback IME", alternate);
      UiObject2 field = device.wait(Until.findObject(By.res(pkg, "launcher_tryhere_area")), 15000);
      assertNotNull(field); field.click();
      // Await the actual fallback window before switching back. Two shell
      // requests can otherwise race with Android's asynchronous force-stop
      // fallback and leave the old keyboard selected after the assertion.
      device.executeShellCommand("ime set " + alternate);
      assertTrue("Fallback IME did not finish binding",
          device.wait(Until.hasObject(By.pkg(alternate.substring(0, alternate.indexOf('/')))), 15000));
      device.executeShellCommand("ime set " + component);
      assertEquals(component, device.executeShellCommand("settings get secure default_input_method").trim());
    }
    if (restored)
    {
      UiObject2 field = device.wait(Until.findObject(By.res(pkg, "launcher_tryhere_area")), 15000);
      assertNotNull(field); field.click();
      assertNotNull("Rebound IME did not serve the real launcher editor",
          device.wait(Until.findObject(By.res(pkg, "keyboard_view")), 15000));
      device.pressBack(); // reveal the launcher controls above the focused editor
    }
    int label = context.getResources().getIdentifier("launcher_button_imepicker", "string", pkg);
    String name = context.getApplicationInfo().loadLabel(context.getPackageManager()).toString();
    // Use the same selector-backed, ordinary task route as the independent
    // fresh-install/reopen suite, after waiting for the launcher to resume.
    UiObject2 select = device.wait(Until.findObject(By.pkg(pkg).text(context.getString(label))), 15000);
    if (select == null)
    {
      new androidx.test.uiautomator.UiScrollable(new androidx.test.uiautomator.UiSelector().scrollable(true))
          .scrollIntoView(new androidx.test.uiautomator.UiSelector().text(context.getString(label)));
      select = device.findObject(By.pkg(pkg).text(context.getString(label)));
    }
    assertNotNull("Shipped input-method picker action missing", select); select.click();
    assertTrue("Updated IME missing from Android's picker",
        device.wait(Until.hasObject(By.pkg("android").text(name)), 15000));
    screenshot("upgrade-" + InstrumentationRegistry.getArguments().getString("upgradePhase", "verify") + "-picker");
    try
    {
      device.findObject(new androidx.test.uiautomator.UiSelector().packageName("android").text(name)).click();
    }
    catch (androidx.test.uiautomator.UiObjectNotFoundException missing) { throw new AssertionError(missing); }
    assertTrue("Android's picker did not close after selecting the updated IME",
        device.wait(Until.gone(By.pkg("android").text(name)), 15000));
  }

  private void awaitLauncher() throws Exception
  {
    long deadline = SystemClock.uptimeMillis() + 15000;
    boolean closedExternalLauncher = false;
    while (SystemClock.uptimeMillis() < deadline)
    {
      // The API 35 image can show its own launcher's ANR over our activity.
      // Record and close that observed external app once. Never dismiss an
      // application failure or bypass any enablement/upgrade assertion.
      UiObject2 blocked = device.findObject(By.res("android", "alertTitle")
          .text("Pixel Launcher isn't responding"));
      if (!closedExternalLauncher && blocked != null)
      {
        screenshot("environment-pixel-launcher-anr");
        android.util.Log.w("MIANCAK-Test", "Closing observed Pixel Launcher ANR in old-APK upgrade fixture");
        UiObject2 close = device.findObject(By.res("android", "aerr_close"));
        assertNotNull("Observed external launcher ANR has no close action", close);
        close.click(); closedExternalLauncher = true;
      }
      else if (device.hasObject(By.pkg(pkg).clazz("android.widget.ScrollView"))) return;
      SystemClock.sleep(100);
    }
    fail("Shipped launcher is not accessible for actual APK upgrade");
  }

  private void tap(char letter, boolean northwest)
  {
    String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    Rect bounds = device.findObject(By.res(pkg, "keyboard_view")).getVisibleBounds();
    Config config = Config.globalConfig();
    float unit = (bounds.width() - 2 * config.horizontal_margin) / 10f;
    float height = Math.min(config.keyboard_rows_height_pixels, (config.screenHeightPixels - config.keyboard_rows_height_pixels) / 3.95f);
    for (int r = 0; r < rows.length; r++)
    {
      int c = rows[r].indexOf(letter); if (c < 0) continue;
      int x = Math.round(bounds.left + config.horizontal_margin + (c + (r == 0 ? 0.5f : r == 1 ? 1f : 2f)) * unit);
      int y = Math.round(bounds.top + config.marginTop + (r + 0.5f) * height);
      if (northwest) assertTrue(device.swipe(x, y, Math.round(x - unit * 0.85f), Math.round(y - height * 0.65f), 12));
      else assertTrue(device.click(x, y));
      return;
    }
    throw new AssertionError(letter);
  }
  private void screenshot(String name)
  { TestEvidence.optional(() -> captureUiEvidence(name)); }

  private void captureUiEvidence(String name) throws Exception
  {
    instrumentation.waitForIdleSync(); device.waitForIdle();
    File dir = TestEvidence.directory(context);
    assertTrue(device.takeScreenshot(new File(dir, name + ".png")));
    device.dumpWindowHierarchy(new File(dir, name + ".xml"));
    for (String service : new String[] {"window", "input_method"})
      try (FileOutputStream output = new FileOutputStream(new File(dir, name + "-" + service + ".txt")))
      { output.write(device.executeShellCommand("dumpsys " + service).getBytes(StandardCharsets.UTF_8)); }
  }
}
