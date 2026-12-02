package juloo.keyboard2.input;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.io.FileOutputStream;
import android.os.SystemClock;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class RimeNativeTest
{
  @Test public void englishHandoffKeepsRawInputAndExplicitPartialSelectionWithoutGuessing() throws Exception
  {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    RimeData.Paths bundle = RimeData.bundled(context);
    File user = new File(context.getCacheDir(), "rime-english-" + java.util.UUID.randomUUID()); assertTrue(user.mkdir());
    try (RimeEngine engine = new RimeEngine(new RimeData.Paths(bundle.shared, user)))
    {
      engine.setLearning(false); engine.processText("nihao");
      assertEquals("nihao", engine.releaseToEnglish().committed);
      assertFalse(engine.processText("").composing); assertEquals("", engine.releaseToEnglish().committed);
      engine.processText("nihaoshijie"); EngineResult choices = engine.candidates(100);
      int selected = choices.candidates.indexOf("你好"); assertTrue("Explicit partial candidate must be available", selected >= 0);
      EngineResult partial = engine.select(selected); assertTrue(partial.composing); assertEquals("", partial.committed);
      assertEquals("你好shijie", engine.releaseToEnglish().committed);
      assertFalse(engine.processText("").composing);
      engine.processText("ni'hao"); assertEquals("ni'hao", engine.releaseToEnglish().committed);
      engine.processText("nihao"); assertEquals("你好", engine.select(0).committed);
      assertEquals("", engine.releaseToEnglish().committed);
    }
    assertTrue("No-learning English handoff cannot write a user dictionary", learningHashes(user, user).isEmpty());
  }
  @Test public void realOfflinePinyinSessionAndReinitialization() throws Exception
  {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    RimeData.Paths paths = RimeData.deploy(context);
    for (int attempt = 0; attempt < 2; attempt++)
      try (RimeEngine engine = new RimeEngine(paths))
      {
        engine.setLearning(false);
        EngineResult result = engine.processText("nihao");
        assertTrue(result.composing);
        assertFalse(result.candidates.isEmpty());
        assertTrue("Expected a real Chinese candidate", result.candidates.get(0).matches(".*[\\u3400-\\u9fff].*"));
        String first = result.candidates.get(0);
        result = engine.confirm();
        assertEquals(first, result.committed);
        assertFalse(result.composing);
        result = engine.processText("zhongguo");
        assertTrue(result.composing);
        first = result.candidates.get(0);
        result = engine.select(0);
        if (result.composing)
          result = engine.confirm();
        assertEquals(first, result.committed);
        result = engine.processText("q");
        assertTrue(result.composing);
        assertFalse(engine.backspace().composing);
        engine.processText("ni");
        assertFalse(engine.clear().composing);
      }
  }

  @Test public void candidateIteratorAndLaterSelectionMatchDisplayedRanks() throws Exception
  {
    Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    try(RimeEngine engine=new RimeEngine(RimeData.deploy(context)))
    {
      engine.setLearning(false);EngineResult first=engine.processText("shi"),more=engine.candidates(50);
      assertEquals(first.preedit,more.preedit);assertTrue(more.committed.isEmpty());assertTrue(more.candidates.size()>28);
      assertEquals(first.candidates,more.candidates.subList(0,first.candidates.size()));
      assertTrue("The same native selections must remain valid after appending", more.extendsCandidatePrefix(first));
      String chosen=more.candidates.get(27);assertEquals(chosen,engine.select(27).committed);
      engine.processText("shi");EngineResult page=engine.page(false);chosen=page.candidates.get(0);assertEquals(chosen,engine.select(0).committed);
      engine.processText("nihao");more=engine.candidates(10000);assertTrue(more.lastPage);
      assertEquals(more.candidates.size(),engine.candidates(10000).candidates.size());engine.clear();
    }
  }

  @Test public void deploymentKeepsUnchangedAssetsAndUserData() throws Exception
  {
    Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    File root = new File(app.getCacheDir(), "rime-corrupt-" + java.util.UUID.randomUUID());
    assertTrue(root.mkdir());
    Context isolated = IsolatedRimeFixture.contextAt(app, root);
    try
    {
      RimeData.Paths splitSource = IsolatedRimeFixture.seedIfSplit(app, isolated);
      RimeData.Paths first = RimeData.deploy(isolated);
      assertTrue("Working deployment must retain exact manifest", RimeData.validDeployment(first.shared));
      String name = "dicts/jichu.dict.yaml";
      File dictionary = new File(first.shared, name);
      assertTrue(dictionary.isFile());
      long modified = dictionary.lastModified(), length = dictionary.length();
      assertTrue(length > 1000000);
      File marker = new File(first.user, "miancak-test-preserve");
      byte[] expected = "preserve exact synthetic user bytes".getBytes(StandardCharsets.UTF_8);
      java.nio.file.Files.write(marker.toPath(), expected);
      RimeData.Paths second = RimeData.deploy(isolated);
      assertEquals(first.shared, second.shared);
      assertEquals(modified, dictionary.lastModified());
      if (splitSource != null)
        assertFalse("Never truncate the source pack inode",
            java.nio.file.Files.isSameFile(dictionary.toPath(), new File(splitSource.shared, name).toPath()));
      try (FileOutputStream out = new FileOutputStream(dictionary)) { out.write(0); }
      if (splitSource != null)
      {
        try { RimeData.bundled(isolated); fail("Damaged split pack accepted"); }
        catch (WanxiangInstall.SetupRequired rejected) { /* Not recoverable from slim APK. */ }
        assertArrayEquals(expected, java.nio.file.Files.readAllBytes(marker.toPath()));
        assertTrue("The source deployment must remain intact", RimeData.validDeployment(splitSource.shared));
        IsolatedRimeFixture.restoreAsset(splitSource, first.shared, name);
      }
      RimeData.Paths repaired = RimeData.deploy(isolated);
      assertEquals(first.shared, repaired.shared); assertEquals(length, dictionary.length());
      assertTrue(RimeData.validDeployment(repaired.shared));
      assertArrayEquals(expected, java.nio.file.Files.readAllBytes(marker.toPath()));
      try (RimeEngine engine = new RimeEngine(repaired))
      {
        engine.setLearning(false);
        int nihao = engine.processText("nihao").candidates.indexOf("你好");
        assertTrue(nihao >= 0);
        assertEquals("你好", engine.select(nihao).committed);
      }
    }
    finally { IsolatedRimeFixture.remove(root); }
  }

  @Test public void privateSchemaDoesNotCreateALearningDatabase() throws Exception
  {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    RimeData.Paths packaged = RimeData.deploy(context);
    File privateUser = new File(context.getCacheDir(), "rime-private-test");
    assertTrue(privateUser.isDirectory() || privateUser.mkdirs());
    try (RimeEngine engine = new RimeEngine(new RimeData.Paths(packaged.shared, privateUser)))
    {
      engine.setLearning(false);
      assertTrue(engine.processText("nihao").composing);
      assertFalse(engine.confirm().committed.isEmpty());
    }
    for (File file : privateUser.listFiles())
      assertFalse("Private input must not create a user dictionary", file.getName().contains("userdb"));
  }

  @Test public void rememberedNormalBaseDoesNotInitializeWritersInPrivateSession() throws Exception
  {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    RimeData.Paths packaged = RimeData.deploy(context);
    File user = new File(context.getCacheDir(), "rime-base-private-" + java.util.UUID.randomUUID());
    assertTrue(user.mkdir());
    try (RimeEngine engine = new RimeEngine(new RimeData.Paths(packaged.shared, user)))
    { engine.setLearning(true); assertTrue(engine.processText("nihao").composing); assertFalse(engine.confirm().committed.isEmpty()); }
    java.util.Map<String, String> before = learningHashes(user, user);
    assertFalse("Normal Base must exercise real learning", before.isEmpty());
    try (RimeEngine engine = new RimeEngine(new RimeData.Paths(packaged.shared, user)))
    { engine.setLearning(false); assertTrue(engine.processText("zhongguo").composing); assertFalse(engine.confirm().committed.isEmpty()); }
    assertEquals("No private-session Lua/user-dictionary initialization writes", before, learningHashes(user, user));
  }

  static java.util.Map<String, String> learningHashes(File root, File file) throws Exception
  {
    java.util.Map<String, String> result = new java.util.TreeMap<>();
    if (file.isDirectory())
    { for (File child : file.listFiles()) result.putAll(learningHashes(root, child)); }
    else if (file.getPath().contains(".userdb" + File.separator))
    {
      java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
      try (java.io.InputStream input = new java.io.FileInputStream(file))
      { byte[] buffer = new byte[16384]; int n; while ((n = input.read(buffer)) != -1) digest.update(buffer, 0, n); }
      result.put(root.toURI().relativize(file.toURI()).toString(), java.util.Arrays.toString(digest.digest()));
    }
    return result;
  }

  @Test public void emptyTextAndSpacePreserveEngineStateAndPartialCommits() throws Exception
  {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    try (RimeEngine engine = new RimeEngine(RimeData.deploy(context)))
    {
      engine.setLearning(false);
      EngineResult composing = engine.processText("nihao");
      String first = composing.candidates.get(0);
      EngineResult empty = engine.processText("");
      assertTrue(empty.composing);
      assertEquals(composing.preedit, empty.preedit);
      assertTrue(empty.committed.isEmpty());
      assertEquals(first, engine.space().committed);
      EngineResult rejected = engine.processText("nihao #");
      assertFalse(rejected.handled);
      assertEquals(first, rejected.committed);
      assertTrue(engine.processText("").committed.isEmpty());
      engine.clear();
    }
  }

  @Test public void reportWarmNativeLatencyWithoutGuessingADeviceTarget() throws Exception
  {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    long deploymentStarted = SystemClock.elapsedRealtimeNanos();
    RimeData.Paths paths = RimeData.deploy(context);
    long deploymentMicros = (SystemClock.elapsedRealtimeNanos() - deploymentStarted) / 1000;
    long opened = SystemClock.elapsedRealtimeNanos();
    long openMicros;
    long[] samples = new long[50];
    try (RimeEngine engine = new RimeEngine(paths))
    {
      openMicros = (SystemClock.elapsedRealtimeNanos() - opened) / 1000;
      engine.setLearning(false);
      for (int i = 0; i < samples.length; i++)
      {
        long began = SystemClock.elapsedRealtimeNanos();
        assertTrue(engine.processText("nihao").composing);
        assertFalse(engine.confirm().committed.isEmpty());
        samples[i] = (SystemClock.elapsedRealtimeNanos() - began) / 1000;
      }
    }
    Arrays.sort(samples);
    org.json.JSONObject report = new org.json.JSONObject();
    report.put("api", android.os.Build.VERSION.SDK_INT);
    report.put("abi", android.os.Build.SUPPORTED_ABIS[0]);
    report.put("deploymentVerificationMicros", deploymentMicros);
    report.put("runtimeOpenMicros", openMicros);
    report.put("warmComposeAndConfirmP50Micros", samples[25]);
    report.put("warmComposeAndConfirmP95Micros", samples[47]);
    report.put("testProcessPssKiB", android.os.Debug.getPss());
    report.put("scope", "Debug APK on emulator; JNI operation latency, not physical touch-to-editor latency");
    File directory = context.getExternalFilesDir("test-results");
    assertTrue(directory.isDirectory() || directory.mkdirs());
    try (FileOutputStream out = new FileOutputStream(new File(directory, "native-metrics.json")))
    {
      out.write(report.toString(2).getBytes(StandardCharsets.UTF_8));
    }
  }
}
